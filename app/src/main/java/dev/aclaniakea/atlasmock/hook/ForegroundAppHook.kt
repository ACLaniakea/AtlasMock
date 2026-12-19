package dev.aclaniakea.atlasmock.hook

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.SystemClock
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

/**
 * Watches top resumed activities inside system_server and notifies AtlasMock only for
 * packages listed in debug.atlasmock.popup.*.
 */
internal object ForegroundAppHook {
    const val ACTION_FOREGROUND_APP = "dev.aclaniakea.atlasmock.action.FOREGROUND_APP_CHANGED"
    const val EXTRA_PACKAGE_NAME = "package_name"
    private const val ATLAS_PACKAGE = "dev.aclaniakea.atlasmock"
    private const val RECEIVER_CLASS = "dev.aclaniakea.atlasmock.service.ForegroundAppReceiver"

    @Volatile private var lastPackage: String? = null
    @Volatile private var lastDispatchElapsedMs: Long = 0L

    fun install(classLoader: ClassLoader) {
        val targets = listOf(
            "com.android.server.wm.ActivityTaskManagerService" to "setResumedActivityUncheckLocked",
            "com.android.server.am.ActivityStack" to "setResumedActivityLocked",
        )
        targets.forEach { (className, methodName) ->
            XposedHelpers.findClassIfExists(className, classLoader)?.let { clazz ->
                HookSupport.hookConcreteMethods(clazz, methodName, resumedHook)
            }
        }
    }

    private val resumedHook = object : XC_MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            if (param.hasThrowable()) return
            val record = param.args.firstOrNull { arg ->
                arg != null && arg.javaClass.name.endsWith("ActivityRecord")
            } ?: return
            val pkg = extractPackageName(record) ?: return
            if (pkg == ATLAS_PACKAGE) {
                lastPackage = pkg
                return
            }
            val now = SystemClock.elapsedRealtime()
            if (pkg == lastPackage && now - lastDispatchElapsedMs < 1_000L) return
            lastPackage = pkg
            if (!MockStateReader.shouldPopupOnOpen(pkg)) return
            lastDispatchElapsedMs = now
            val context = obtainSystemContext(param.thisObject) ?: return
            val token = Binder.clearCallingIdentity()
            try {
                val intent = Intent(ACTION_FOREGROUND_APP).apply {
                    component = ComponentName(ATLAS_PACKAGE, RECEIVER_CLASS)
                    putExtra(EXTRA_PACKAGE_NAME, pkg)
                }
                context.sendBroadcast(intent)
            } catch (error: Throwable) {
                if (MockStateReader.loggingEnabled()) {
                    XposedBridge.log("AtlasMock: foreground notify failed: $error")
                }
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }
    }

    private fun extractPackageName(record: Any): String? {
        runCatching { XposedHelpers.getObjectField(record, "packageName") as? String }
            .getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        runCatching {
            val info = XposedHelpers.getObjectField(record, "info")
            XposedHelpers.getObjectField(info, "packageName") as? String
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        return null
    }

    private fun obtainSystemContext(service: Any?): Context? {
        runCatching {
            val activityThread = Class.forName("android.app.ActivityThread")
            val current = activityThread.getDeclaredMethod("currentApplication").invoke(null) as? Context
            if (current != null) return current
        }
        service ?: return null
        return runCatching { XposedHelpers.getObjectField(service, "mContext") as? Context }.getOrNull()
    }
}

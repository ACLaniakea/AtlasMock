package dev.aclaniakea.atlasmock.hook

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.UserHandle
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.util.concurrent.Executors

/**
 * Watches top resumed activities inside system_server and notifies AtlasMock only for
 * packages listed in debug.atlasmock.popup.*.
 */
internal object ForegroundAppHook {
    const val ACTION_FOREGROUND_APP = "dev.aclaniakea.atlasmock.action.FOREGROUND_APP_CHANGED"
    const val ACTION_APP_FOREGROUND = "dev.aclaniakea.atlasmock.APP_FOREGROUND"
    const val EXTRA_PACKAGE_NAME = "package_name"
    private const val ATLAS_PACKAGE = "dev.aclaniakea.atlasmock"
    private const val SERVICE_CLASS = "dev.aclaniakea.atlasmock.service.LocationSimulationService"
    private const val RECEIVER_CLASS = "dev.aclaniakea.atlasmock.service.ForegroundAppReceiver"

    private val notifier by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "AtlasMock-FgNotify").apply { isDaemon = true }
        }
    }

    @Volatile private var lastPackage: String? = null
    @Volatile private var lastDispatchedPackage: String? = null
    @Volatile private var lastDispatchElapsedMs: Long = 0L
    @Volatile private var cachedSystemContext: Context? = null

    fun install(classLoader: ClassLoader) {
        val atmTargets = listOf(
            "com.android.server.wm.ActivityTaskManagerService" to "setLastResumedActivityUncheckLocked",
            "com.android.server.wm.ActivityTaskManagerService" to "setResumedActivityUncheckLocked",
            "com.android.server.am.ActivityStack" to "setResumedActivityLocked",
        )
        atmTargets.forEach { (className, methodName) ->
            XposedHelpers.findClassIfExists(className, classLoader)?.let { clazz ->
                HookSupport.hookConcreteMethods(clazz, methodName, resumedFromArgsHook)
            }
        }

        XposedHelpers.findClassIfExists("com.android.server.wm.ActivityRecord", classLoader)?.let { recordClass ->
            HookSupport.hookConcreteMethods(recordClass, "onTopResumedActivityChanged", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (param.hasThrowable()) return
                    if (param.args.firstOrNull() != true) return
                    val record = param.thisObject ?: return
                    onForegroundRecord(record, null)
                }
            })
            HookSupport.hookConcreteMethods(recordClass, "setState", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (param.hasThrowable()) return
                    if (param.args.firstOrNull()?.toString() != "RESUMED") return
                    val record = param.thisObject ?: return
                    onForegroundRecord(record, null)
                }
            })
        }
    }

    private val resumedFromArgsHook = object : XC_MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            if (param.hasThrowable()) return
            val record = param.args.firstOrNull { arg ->
                arg != null && arg.javaClass.name.endsWith("ActivityRecord")
            } ?: return
            onForegroundRecord(record, param.thisObject)
        }
    }

    private fun onForegroundRecord(record: Any, service: Any?) {
        val pkg = extractPackageName(record) ?: return
        if (pkg == ATLAS_PACKAGE) {
            lastPackage = pkg
            return
        }
        if (pkg == lastPackage) return
        lastPackage = pkg
        if (!MockStateReader.shouldPopupOnOpen(pkg)) return
        val now = SystemClock.elapsedRealtime()
        if (pkg == lastDispatchedPackage && now - lastDispatchElapsedMs < 500L) return
        lastDispatchedPackage = pkg
        lastDispatchElapsedMs = now
        val context = obtainSystemContext(service, record) ?: return
        notifier.execute {
            val token = Binder.clearCallingIdentity()
            try {
                if (startForegroundServiceFromSystem(context, pkg)) return@execute
                sendForegroundBroadcastFallback(context, pkg)
            } catch (error: Throwable) {
                if (MockStateReader.loggingEnabled()) {
                    XposedBridge.log("AtlasMock: foreground notify failed: $error")
                }
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }
    }

    private fun startForegroundServiceFromSystem(context: Context, pkg: String): Boolean {
        val serviceIntent = Intent(ACTION_APP_FOREGROUND).apply {
            component = ComponentName(ATLAS_PACKAGE, SERVICE_CLASS)
            putExtra(EXTRA_PACKAGE_NAME, pkg)
        }
        val userCurrent = runCatching {
            UserHandle::class.java.getField("CURRENT").get(null) as? UserHandle
        }.getOrNull()
        val started = runCatching {
            if (userCurrent != null) {
                XposedHelpers.callMethod(context, "startForegroundServiceAsUser", serviceIntent, userCurrent)
            } else {
                context.startForegroundService(serviceIntent)
            }
        }.onFailure { error ->
            if (MockStateReader.loggingEnabled()) {
                XposedBridge.log("AtlasMock: startForegroundServiceAsUser failed for $pkg: $error")
            }
        }.getOrNull()
        return started != null
    }

    private fun sendForegroundBroadcastFallback(context: Context, pkg: String) {
        val broadcastIntent = Intent(ACTION_FOREGROUND_APP).apply {
            component = ComponentName(ATLAS_PACKAGE, RECEIVER_CLASS)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND or Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            putExtra(EXTRA_PACKAGE_NAME, pkg)
        }
        val userAll = runCatching {
            UserHandle::class.java.getField("ALL").get(null) as? UserHandle
        }.getOrNull()
        val optionsBundle = buildBroadcastOptionsBundle()
        if (userAll != null && optionsBundle != null) {
            val sentWithOptions = runCatching {
                XposedHelpers.callMethod(
                    context,
                    "sendBroadcastAsUser",
                    broadcastIntent,
                    userAll,
                    null,
                    optionsBundle,
                )
            }.isSuccess
            if (sentWithOptions) return
        }
        val sentAsAll = userAll != null && runCatching {
            XposedHelpers.callMethod(context, "sendBroadcastAsUser", broadcastIntent, userAll)
        }.isSuccess
        if (!sentAsAll) {
            context.sendBroadcast(broadcastIntent)
        }
    }

    private fun buildBroadcastOptionsBundle(): Bundle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return runCatching {
            val optionsClass = Class.forName("android.app.BroadcastOptions")
            val options = optionsClass.getMethod("makeBasic").invoke(null) ?: return null
            runCatching {
                optionsClass.getMethod("setDeferralPolicy", Int::class.javaPrimitiveType)
                    .invoke(options, 1) // DEFERRAL_POLICY_NONE
            }
            runCatching {
                optionsClass.getMethod(
                    "setTemporaryAppAllowlist",
                    Long::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    String::class.java,
                ).invoke(options, 10_000L, 0, 300, "atlasmock")
            }
            optionsClass.getMethod("toBundle").invoke(options) as? Bundle
        }.getOrNull()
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

    private fun obtainSystemContext(service: Any?, record: Any): Context? {
        cachedSystemContext?.let { return it }
        val resolved = runCatching {
            val activityThread = Class.forName("android.app.ActivityThread")
            val currentThread = activityThread.getDeclaredMethod("currentActivityThread").invoke(null)
            activityThread.getDeclaredMethod("getSystemContext").invoke(currentThread) as? Context
        }.getOrNull()
            ?: runCatching {
                val activityThread = Class.forName("android.app.ActivityThread")
                activityThread.getDeclaredMethod("currentApplication").invoke(null) as? Context
            }.getOrNull()
            ?: service?.let { runCatching { XposedHelpers.getObjectField(it, "mContext") as? Context }.getOrNull() }
            ?: runCatching {
                val atm = XposedHelpers.getObjectField(record, "mAtmService")
                XposedHelpers.getObjectField(atm, "mContext") as? Context
            }.getOrNull()
        if (resolved != null) cachedSystemContext = resolved
        return resolved
    }
}

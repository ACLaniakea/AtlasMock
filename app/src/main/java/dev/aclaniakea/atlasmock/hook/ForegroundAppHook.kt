package dev.aclaniakea.atlasmock.hook

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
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
    const val ACTION_BACKGROUND_APP = "dev.aclaniakea.atlasmock.action.FOREGROUND_APP_LEFT"
    const val ACTION_APP_DIED = "dev.aclaniakea.atlasmock.action.FOREGROUND_APP_DIED"
    const val ACTION_APP_FOREGROUND = "dev.aclaniakea.atlasmock.APP_FOREGROUND"
    const val EXTRA_PACKAGE_NAME = "package_name"
    private const val ATLAS_PACKAGE = "dev.aclaniakea.atlasmock"
    private const val SERVICE_CLASS = "dev.aclaniakea.atlasmock.service.LocationSimulationService"
    private const val RECEIVER_CLASS = "dev.aclaniakea.atlasmock.service.ForegroundAppReceiver"
    private const val METHOD_APP_FOREGROUND = "app_foreground"
    private const val METHOD_APP_BACKGROUND = "app_background"
    private const val METHOD_APP_DIED = "app_died"
    private const val KEY_NEED_SERVICE = "need_service"
    private val CONTROL_URI: Uri = Uri.parse("content://dev.aclaniakea.atlasmock.control")

    private val IGNORED_TRANSIENT_PACKAGES = setOf(
        "com.android.systemui",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.oplus.securitypermission",
        "android",
    )

    private val notifier by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "AtlasMock-FgNotify").apply { isDaemon = true }
        }
    }

    @Volatile private var lastObservedPackage: String? = null
    @Volatile private var activePopupPackage: String? = null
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
        }

        XposedHelpers.findClassIfExists("com.android.server.am.ActivityManagerService", classLoader)?.let { amsClass ->
            HookSupport.hookConcreteMethods(amsClass, "cleanUpApplicationRecordLocked", processDiedHook)
        }
    }

    private val processDiedHook = object : XC_MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            if (param.hasThrowable()) return
            val app = param.args.firstOrNull { arg ->
                arg != null && arg.javaClass.name.endsWith("ProcessRecord")
            } ?: return
            val restarting = when {
                param.args.size >= 3 && param.args[1] is Int && param.args[2] is Boolean -> param.args[2] as Boolean
                param.args.size >= 2 && param.args[1] is Boolean -> param.args[1] as Boolean
                else -> false
            }
            if (restarting) return
            val processName = runCatching {
                XposedHelpers.getObjectField(app, "processName") as? String
            }.getOrNull().orEmpty()
            val pkg = runCatching {
                val info = XposedHelpers.getObjectField(app, "info")
                XposedHelpers.getObjectField(info, "packageName") as? String
            }.getOrNull().orEmpty()
            if (processName.isEmpty() || ':' in processName || processName != pkg) return
            onMainProcessDied(pkg, param.thisObject)
        }
    }

    private fun onMainProcessDied(pkg: String, service: Any?) {
        if (pkg == ATLAS_PACKAGE || !MockStateReader.shouldPopupOnOpen(pkg)) return
        if (lastObservedPackage == pkg) lastObservedPackage = null
        if (activePopupPackage == pkg) activePopupPackage = null
        val context = obtainSystemContext(service, null) ?: return
        notifier.execute {
            val token = Binder.clearCallingIdentity()
            try {
                val reply = callControlProvider(context, METHOD_APP_DIED, pkg)
                if (reply == null) {
                    sendBroadcastFallback(context, ACTION_APP_DIED, pkg)
                }
            } catch (error: Throwable) {
                if (MockStateReader.loggingEnabled()) {
                    XposedBridge.log("AtlasMock: app died notify failed: $error")
                }
            } finally {
                Binder.restoreCallingIdentity(token)
            }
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
        if (pkg in IGNORED_TRANSIENT_PACKAGES) return
        if (pkg == lastObservedPackage) return
        lastObservedPackage = pkg

        if (pkg != ATLAS_PACKAGE && MockStateReader.shouldPopupOnOpen(pkg)) {
            activePopupPackage = pkg
            val context = obtainSystemContext(service, record) ?: return
            notifier.execute {
                val token = Binder.clearCallingIdentity()
                try {
                    val reply = callControlProvider(context, METHOD_APP_FOREGROUND, pkg)
                    if (reply == null || reply.getBoolean(KEY_NEED_SERVICE, false)) {
                        if (!startForegroundServiceFromSystem(context, pkg)) {
                            sendBroadcastFallback(context, ACTION_FOREGROUND_APP, pkg)
                        }
                    }
                } catch (error: Throwable) {
                    if (MockStateReader.loggingEnabled()) {
                        XposedBridge.log("AtlasMock: foreground notify failed: $error")
                    }
                } finally {
                    Binder.restoreCallingIdentity(token)
                }
            }
        } else {
            val previous = activePopupPackage ?: return
            activePopupPackage = null
            val context = obtainSystemContext(service, record) ?: return
            notifier.execute {
                val token = Binder.clearCallingIdentity()
                try {
                    val reply = callControlProvider(context, METHOD_APP_BACKGROUND, previous)
                    if (reply == null) {
                        sendBroadcastFallback(context, ACTION_BACKGROUND_APP, previous)
                    }
                } catch (error: Throwable) {
                    if (MockStateReader.loggingEnabled()) {
                        XposedBridge.log("AtlasMock: background notify failed: $error")
                    }
                } finally {
                    Binder.restoreCallingIdentity(token)
                }
            }
        }
    }

    private fun callControlProvider(context: Context, method: String, pkg: String): Bundle? =
        runCatching {
            context.contentResolver.call(CONTROL_URI, method, pkg, null)
        }.onFailure { error ->
            if (MockStateReader.loggingEnabled()) {
                XposedBridge.log("AtlasMock: control provider call($method, $pkg) failed: $error")
            }
        }.getOrNull()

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

    private fun sendBroadcastFallback(context: Context, action: String, pkg: String) {
        val broadcastIntent = Intent(action).apply {
            if (action == ACTION_FOREGROUND_APP) {
                component = ComponentName(ATLAS_PACKAGE, RECEIVER_CLASS)
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND or Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            } else {
                setPackage(ATLAS_PACKAGE)
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            }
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

    private fun obtainSystemContext(service: Any?, record: Any?): Context? {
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
            ?: record?.let {
                runCatching {
                    val atm = XposedHelpers.getObjectField(it, "mAtmService")
                    XposedHelpers.getObjectField(atm, "mContext") as? Context
                }.getOrNull()
            }
        if (resolved != null) cachedSystemContext = resolved
        return resolved
    }
}

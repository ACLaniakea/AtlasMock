package dev.aclaniakea.atlasmock.hook

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import dev.aclaniakea.atlasmock.hook.gnss.GnssHookInstaller
import dev.aclaniakea.atlasmock.hook.motion.StepSensorHook

class AtlasXposedEntry : IXposedHookLoadPackage {
    override fun handleLoadPackage(param: XC_LoadPackage.LoadPackageParam) {
        if (param.packageName == "dev.aclaniakea.atlasmock") return
        if (MockStateReader.loggingEnabled()) {
            XposedBridge.log("AtlasMock: installing hooks in ${param.packageName}")
        }
        installClientHooks(param.classLoader)
        SyntheticLocationDeliveryHook.install(param.classLoader)
        if (param.packageName != "android") RadioEnvironmentHook.install(param.classLoader)
        SystemLocationDeliveryHook.installFusedClient(param.classLoader)
        GnssHookInstaller.installClient(param.classLoader)
        StepSensorHook.install(param.classLoader)
        if (param.packageName == "android") {
            installSystemServerHooks(param.classLoader)
            SystemLocationDeliveryHook.install(param.classLoader)
            GnssHookInstaller.installSystemServer(param.classLoader)
        }
    }

    private fun installClientHooks(classLoader: ClassLoader) {
        val manager = XposedHelpers.findClassIfExists("android.location.LocationManager", classLoader)
        manager?.declaredMethods
            ?.filter { it.name == "getLastKnownLocation" || it.name == "getLastLocation" }
            ?.forEach { method ->
                val resultRewriter = object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!param.hasThrowable()) param.result = LocationRewriter.rewrite(param.result as? android.location.Location)
                    }
                }
                XposedBridge.hookMethod(method, resultRewriter)
            }

        listOf(
            "android.location.LocationManager\$LocationListenerTransport" to "onLocationChanged",
            "android.location.LocationManager\$GetCurrentLocationTransport" to "onLocation",
            "android.location.LocationManager\$BatchedLocationCallbackWrapper" to "onLocationChanged",
        ).forEach { (className, methodName) ->
            XposedHelpers.findClassIfExists(className, classLoader)?.let { clazz ->
                XposedBridge.hookAllMethods(clazz, methodName, firstArgumentHook)
            }
        }
    }

    private fun installSystemServerHooks(classLoader: ClassLoader) {
        listOf(
            "com.android.server.location.LocationManagerService",
            "com.android.server.location.LocationManagerService\$LocalService",
        ).forEach { className ->
            XposedHelpers.findClassIfExists(className, classLoader)?.let { clazz ->
                XposedBridge.hookAllMethods(clazz, "getLastLocation", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!param.hasThrowable()) param.result = LocationRewriter.rewrite(param.result as? android.location.Location)
                    }
                })
            }
        }
    }

    private val firstArgumentHook = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            if (param.args.isNotEmpty()) param.args[0] = LocationRewriter.rewriteArgument(param.args[0])
        }
    }
}

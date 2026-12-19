package dev.aclaniakea.atlasmock.hook

import android.location.Location
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import dev.aclaniakea.atlasmock.hook.gnss.GnssHookInstaller
import dev.aclaniakea.atlasmock.hook.motion.StepSensorHook

class AtlasXposedEntry : IXposedHookLoadPackage {
    override fun handleLoadPackage(param: XC_LoadPackage.LoadPackageParam) {
        val packageName = param.packageName
        if (packageName == "dev.aclaniakea.atlasmock") return
        if (MockStateReader.loggingEnabled()) {
            XposedBridge.log("AtlasMock: installing hooks in $packageName")
        }
        if (packageName == "android") {
            // Only install system_server hooks inside android to keep system_server minimal and stable.
            safeInstall("systemServer", packageName) { installSystemServerHooks(param.classLoader) }
            safeInstall("systemDelivery", packageName) { SystemLocationDeliveryHook.install(param.classLoader) }
            safeInstall("systemWifi", packageName) { RadioEnvironmentHook.installSystemWifiServer(param.classLoader) }
            safeInstall("systemGnss", packageName) { GnssHookInstaller.installSystemServer(param.classLoader) }
            safeInstall("foregroundApp", packageName) { ForegroundAppHook.install(param.classLoader) }
            return
        }
        if (packageName == "com.android.phone") {
            safeInstall("phoneCell", packageName) { RadioEnvironmentHook.installPhoneService(param.classLoader) }
            return
        }
        // Packages like com.android.location.fused share the system_server process; avoid
        // duplicating client hooks or spawning an extra AtlasMock-Location thread inside system_server.
        if (param.processName == "system") return
        safeInstall("clientLocation", packageName) { installClientHooks(param.classLoader, packageName) }
        safeInstall("syntheticDelivery", packageName) { SyntheticLocationDeliveryHook.install(param.classLoader, packageName) }
        safeInstall("radioEnvironment", packageName) { RadioEnvironmentHook.install(param.classLoader, packageName) }
        safeInstall("fusedClient", packageName) { SystemLocationDeliveryHook.installFusedClient(param.classLoader, packageName) }
        safeInstall("clientGnss", packageName) { GnssHookInstaller.installClient(param.classLoader, packageName) }
        safeInstall("stepSensor", packageName) { StepSensorHook.install(param.classLoader, packageName) }
    }

    private fun safeInstall(tag: String, packageName: String, block: () -> Unit) {
        runCatching(block).onFailure { error ->
            if (MockStateReader.loggingEnabled()) {
                XposedBridge.log("AtlasMock: [$tag] failed in $packageName: $error")
            }
        }
    }

    private fun installClientHooks(classLoader: ClassLoader, packageName: String) {
        val manager = XposedHelpers.findClassIfExists("android.location.LocationManager", classLoader)
        manager?.declaredMethods
            ?.filter { it.name == "getLastKnownLocation" || it.name == "getLastLocation" }
            ?.forEach { method ->
                val resultRewriter = object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!param.hasThrowable()) {
                            runCatching {
                                param.result = LocationRewriter.rewrite(param.result as? Location, packageName)
                            }
                        }
                    }
                }
                runCatching { XposedBridge.hookMethod(method, resultRewriter) }
            }

        val firstArgumentHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (param.args.isNotEmpty()) {
                    runCatching {
                        param.args[0] = LocationRewriter.rewriteArgument(param.args[0], packageName)
                    }
                }
            }
        }
        listOf(
            "android.location.LocationManager\$LocationListenerTransport" to "onLocationChanged",
            "android.location.LocationManager\$GetCurrentLocationTransport" to "onLocation",
            "android.location.LocationManager\$BatchedLocationCallbackWrapper" to "onLocationChanged",
        ).forEach { (className, methodName) ->
            XposedHelpers.findClassIfExists(className, classLoader)?.let { clazz ->
                HookSupport.hookConcreteMethods(clazz, methodName, firstArgumentHook)
            }
        }

        // Intercept Location objects crossing Binder IPC so fused/obfuscated SDK callbacks stay consistent.
        HookSupport.hookConcreteMethods(Location.CREATOR.javaClass, "createFromParcel", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (param.hasThrowable()) return
                if (MockStateReader.readForPackage(packageName) == null) return
                val location = param.result as? Location ?: return
                if (LocationRewriter.isAlreadyRewritten(location)) return
                runCatching {
                    param.result = LocationRewriter.rewrite(location, packageName)
                }
            }
        })
    }

    private fun installSystemServerHooks(classLoader: ClassLoader) {
        listOf(
            "com.android.server.location.LocationManagerService",
            "com.android.server.location.LocationManagerService\$LocalService",
        ).forEach { className ->
            XposedHelpers.findClassIfExists(className, classLoader)?.let { clazz ->
                HookSupport.hookConcreteMethods(clazz, "getLastLocation", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!param.hasThrowable()) {
                            runCatching {
                                val callerPkg = CallerIdentityResolver.fromMethodArgs(param.args)
                                param.result = LocationRewriter.rewrite(param.result as? Location, callerPkg)
                            }
                        }
                    }
                })
            }
        }
    }
}

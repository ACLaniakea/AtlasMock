package dev.aclaniakea.atlasmock.hook.gnss

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import dev.aclaniakea.atlasmock.hook.MockStateReader

internal object GnssHookInstaller {
    fun installClient(classLoader: ClassLoader) {
        listOf(
            "android.location.LocationManager\$GnssStatusTransport",
            "android.location.LocationManager\$GpsStatusTransport",
        ).forEach { name -> hookStatusClass(name, classLoader) }
    }

    fun installSystemServer(classLoader: ClassLoader) {
        hookStatusClass("android.location.IGnssStatusListener\$Stub\$Proxy", classLoader)
    }

    private fun hookStatusClass(name: String, classLoader: ClassLoader) {
        XposedHelpers.findClassIfExists(name, classLoader)?.let { statusClass ->
            XposedBridge.hookAllMethods(statusClass, "onSvStatusChanged", statusHook)
            XposedBridge.hookAllMethods(statusClass, "onFirstFix", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val state = MockStateReader.read() ?: return
                    if (state.forgeGnssStatus && param.args.isNotEmpty()) param.args[0] = 800
                }
            })
        }
    }

    private val statusHook = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            SyntheticGnss.replaceCallbackArguments(param.args)
        }
    }
}

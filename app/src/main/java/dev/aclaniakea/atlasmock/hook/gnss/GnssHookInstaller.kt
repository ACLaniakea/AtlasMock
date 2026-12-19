package dev.aclaniakea.atlasmock.hook.gnss

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import dev.aclaniakea.atlasmock.hook.HookSupport
import dev.aclaniakea.atlasmock.hook.MockStateReader

internal object GnssHookInstaller {
    fun installClient(classLoader: ClassLoader, packageName: String) {
        listOf(
            "android.location.LocationManager\$GnssStatusTransport",
            "android.location.LocationManager\$GpsStatusTransport",
        ).forEach { name -> hookStatusClass(name, classLoader, packageName) }
    }

    fun installSystemServer(classLoader: ClassLoader) {
        hookStatusClass("android.location.IGnssStatusListener\$Stub\$Proxy", classLoader, null)
    }

    private fun hookStatusClass(name: String, classLoader: ClassLoader, packageName: String?) {
        val statusHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                SyntheticGnss.replaceCallbackArguments(param.args, packageName)
            }
        }
        XposedHelpers.findClassIfExists(name, classLoader)?.let { statusClass ->
            HookSupport.hookConcreteMethods(statusClass, "onSvStatusChanged", statusHook)
            HookSupport.hookConcreteMethods(statusClass, "onFirstFix", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val state = MockStateReader.readForPackage(packageName) ?: return
                    if (state.forgeGnssStatus && param.args.isNotEmpty()) param.args[0] = 800
                }
            })
        }
    }
}

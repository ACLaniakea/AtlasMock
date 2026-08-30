package dev.aclaniakea.atlasmock.hook

import android.location.Location
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers

internal object SystemLocationDeliveryHook {
    fun install(classLoader: ClassLoader) {
        val transports = listOf(
            "com.android.server.location.provider.LocationProviderManager\$LocationListenerTransport",
            "com.android.server.location.provider.LocationProviderManager\$LocationPendingIntentTransport",
            "com.android.server.location.provider.LocationProviderManager\$GetCurrentLocationTransport",
            "com.android.server.location.LocationProviderManager\$LocationListenerTransport",
            "com.android.server.location.LocationProviderManager\$LocationPendingIntentTransport",
            "com.android.server.location.LocationProviderManager\$GetCurrentLocationTransport",
        )
        transports.forEach { name ->
            XposedHelpers.findClassIfExists(name, classLoader)?.let { transport ->
                XposedBridge.hookAllMethods(transport, "deliverOnLocationChanged", deliveryRewriter)
            }
        }
    }

    fun installFusedClient(classLoader: ClassLoader) {
        XposedHelpers.findClassIfExists("com.google.android.gms.location.LocationResult", classLoader)
            ?.let { resultClass ->
                listOf("getLastLocation", "getLocations").forEach { methodName ->
                    XposedBridge.hookAllMethods(resultClass, methodName, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            if (!param.hasThrowable()) param.result = LocationRewriter.rewriteArgument(param.result)
                        }
                    })
                }
            }
    }

    private val deliveryRewriter = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            if (param.args.isNotEmpty()) {
                param.args[0] = LocationRewriter.rewriteArgument(param.args[0])
            }
        }
    }
}

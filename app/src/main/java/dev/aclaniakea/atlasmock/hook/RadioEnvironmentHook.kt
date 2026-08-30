package dev.aclaniakea.atlasmock.hook

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.util.Locale

/**
 * Replaces exposed radio identifiers with a deterministic virtual environment.
 *
 * We deliberately keep the platform result shape (including scan/cell lists) instead of
 * returning empty lists: apps that expect a radio environment continue to work, but cannot
 * observe the device's physical BSSIDs or cell identifiers.
 */
internal object RadioEnvironmentHook {
    fun install(classLoader: ClassLoader) {
        hookWifiScans(classLoader)
        hookValue(classLoader, "android.net.wifi.WifiInfo", "getBSSID", ::wifiState) { state, _ -> fakeBssid(state, 0) }
        hookValue(classLoader, "android.net.wifi.WifiInfo", "getSSID", ::wifiState) { state, _ -> fakeSsid(state, 0) }
        hookValue(classLoader, "android.net.wifi.WifiInfo", "getMacAddress", ::wifiState) { state, _ -> fakeBssid(state, 99) }
        hookValue(classLoader, "android.net.wifi.WifiInfo", "getNetworkId", ::wifiState) { _, _ -> 1 }
        hookValue(classLoader, "android.net.wifi.WifiInfo", "getRssi", ::wifiState) { state, _ -> -42 - (fingerprint(state, 7) % 26).toInt() }

        hookCellIdentities(classLoader)
        hookLegacyCellLocations(classLoader)
    }

    private fun hookWifiScans(classLoader: ClassLoader) {
        val manager = XposedHelpers.findClassIfExists("android.net.wifi.WifiManager", classLoader) ?: return
        XposedBridge.hookAllMethods(manager, "getScanResults", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val state = wifiState() ?: return
                (param.result as? List<*>)?.forEachIndexed { index, scan -> rewriteScanResult(scan, state, index) }
            }
        })
    }

    private fun rewriteScanResult(scan: Any?, state: HookState, index: Int) {
        scan ?: return
        runCatching { XposedHelpers.setObjectField(scan, "BSSID", fakeBssid(state, index)) }
        runCatching { XposedHelpers.setObjectField(scan, "SSID", fakeSsid(state, index)) }
        runCatching { XposedHelpers.setIntField(scan, "level", -42 - (fingerprint(state, index) % 32).toInt()) }
        runCatching { XposedHelpers.setIntField(scan, "frequency", if (index % 2 == 0) 5180 else 2412) }
    }

    private fun hookCellIdentities(classLoader: ClassLoader) {
        val identities = listOf(
            "android.telephony.CellIdentity",
            "android.telephony.CellIdentityGsm",
            "android.telephony.CellIdentityLte",
            "android.telephony.CellIdentityNr",
            "android.telephony.CellIdentityWcdma",
            "android.telephony.CellIdentityTdscdma",
            "android.telephony.CellIdentityCdma",
        )
        identities.forEach { name ->
            hookValue(classLoader, name, "getMccString", ::cellState) { _, _ -> "310" }
            hookValue(classLoader, name, "getMncString", ::cellState) { _, _ -> "260" }
            hookValue(classLoader, name, "getMcc", ::cellState) { _, _ -> 310 }
            hookValue(classLoader, name, "getMnc", ::cellState) { _, _ -> 260 }
            hookValue(classLoader, name, "getOperatorAlphaLong", ::cellState) { _, _ -> "Atlas Mobile" }
            hookValue(classLoader, name, "getOperatorAlphaShort", ::cellState) { _, _ -> "ATLAS" }
        }
        listOf("android.telephony.CellIdentityLte", "android.telephony.CellIdentityWcdma", "android.telephony.CellIdentityGsm", "android.telephony.CellIdentityTdscdma").forEach { name ->
            hookValue(classLoader, name, "getCid", ::cellState) { state, _ -> cellId(state).toInt() }
            hookValue(classLoader, name, "getCi", ::cellState) { state, _ -> cellId(state).toInt() }
            hookValue(classLoader, name, "getLac", ::cellState) { state, _ -> trackingArea(state) }
            hookValue(classLoader, name, "getTac", ::cellState) { state, _ -> trackingArea(state) }
            hookValue(classLoader, name, "getPci", ::cellState) { state, _ -> (fingerprint(state, 31) % 503).toInt() }
        }
        hookValue(classLoader, "android.telephony.CellIdentityNr", "getNci", ::cellState) { state, _ -> cellId(state) }
        hookValue(classLoader, "android.telephony.CellIdentityNr", "getTac", ::cellState) { state, _ -> trackingArea(state) }
        hookValue(classLoader, "android.telephony.CellIdentityNr", "getPci", ::cellState) { state, _ -> (fingerprint(state, 31) % 1007).toInt() }
    }

    private fun hookLegacyCellLocations(classLoader: ClassLoader) {
        listOf("android.telephony.gsm.GsmCellLocation", "android.telephony.CellLocation").forEach { name ->
            hookValue(classLoader, name, "getCid", ::cellState) { state, _ -> cellId(state).toInt() }
            hookValue(classLoader, name, "getLac", ::cellState) { state, _ -> trackingArea(state) }
        }
        val cdma = "android.telephony.cdma.CdmaCellLocation"
        hookValue(classLoader, cdma, "getBaseStationId", ::cellState) { state, _ -> cellId(state).toInt() }
        hookValue(classLoader, cdma, "getNetworkId", ::cellState) { state, _ -> trackingArea(state) }
        hookValue(classLoader, cdma, "getSystemId", ::cellState) { _, _ -> 42 }
    }

    private fun hookValue(
        classLoader: ClassLoader,
        className: String,
        methodName: String,
        enabled: () -> HookState?,
        value: (HookState, Int) -> Any,
    ) {
        XposedHelpers.findClassIfExists(className, classLoader)?.let { clazz ->
            XposedBridge.hookAllMethods(clazz, methodName, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    enabled()?.let { state -> param.result = value(state, 0) }
                }
            })
        }
    }

    private fun wifiState(): HookState? = MockStateReader.read()?.takeIf { it.enabled && it.blockWifiSignals }
    private fun cellState(): HookState? = MockStateReader.read()?.takeIf { it.enabled && it.blockCellSignals }

    private fun fakeSsid(state: HookState, index: Int): String =
        "Atlas-%04X".format(Locale.US, fingerprint(state, index) and 0xffff)

    private fun fakeBssid(state: HookState, index: Int): String {
        val value = fingerprint(state, index)
        return String.format(
            Locale.US,
            "02:%02X:%02X:%02X:%02X:%02X",
            (value shr 32) and 0xff,
            (value shr 24) and 0xff,
            (value shr 16) and 0xff,
            (value shr 8) and 0xff,
            value and 0xff,
        )
    }

    private fun cellId(state: HookState): Long = 10_000L + fingerprint(state, 19) % 250_000_000L
    private fun trackingArea(state: HookState): Int = 100 + (fingerprint(state, 23) % 64_000).toInt()

    private fun fingerprint(state: HookState, salt: Int): Long {
        val lat = (state.latitude * 100_000).toLong()
        val lon = (state.longitude * 100_000).toLong()
        return (lat * 73_856_093L xor lon * 19_349_663L xor salt.toLong() * 83_492_791L) and Long.MAX_VALUE
    }
}

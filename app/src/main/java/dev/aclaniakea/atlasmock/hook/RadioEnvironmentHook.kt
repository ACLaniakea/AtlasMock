package dev.aclaniakea.atlasmock.hook

import android.os.Parcel
import android.os.Parcelable
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Replaces exposed radio identifiers with a deterministic virtual environment.
 *
 * We deliberately keep the platform result shape (including scan/cell lists) instead of
 * returning empty lists: apps that expect a radio environment continue to work, but cannot
 * observe the device's physical BSSIDs or cell identifiers.
 */
internal object RadioEnvironmentHook {
    fun install(classLoader: ClassLoader, packageName: String) {
        val wifiProvider = { wifiState(packageName) }
        val cellProvider = { cellState(packageName) }
        hookWifiScans(classLoader, packageName)
        hookValue(classLoader, "android.net.wifi.WifiInfo", "getBSSID", wifiProvider) { state, _ -> fakeBssid(state, 0) }
        hookValue(classLoader, "android.net.wifi.WifiInfo", "getSSID", wifiProvider) { state, _ -> fakeSsid(state, 0) }
        hookValue(classLoader, "android.net.wifi.WifiInfo", "getMacAddress", wifiProvider) { state, _ -> fakeBssid(state, 99) }
        hookValue(classLoader, "android.net.wifi.WifiInfo", "getNetworkId", wifiProvider) { _, _ -> 1 }
        hookValue(classLoader, "android.net.wifi.WifiInfo", "getRssi", wifiProvider) { state, _ -> -42 - (fingerprint(state, 7) % 26).toInt() }

        hookCellIdentities(classLoader, cellProvider)
        hookLegacyCellLocations(classLoader, cellProvider)
    }

    private val wifiServerHooked = AtomicBoolean(false)
    private val cellCallbacksLock = Any()
    private val cellCallbackPackages = WeakHashMap<Any, String>()

    /**
     * Per-caller Wi-Fi isolation inside system_server (android).
     * Handles both pre-APEX (Android 8-10) and Mainline APEX (Android 11-16) classloaders.
     * Deep-clones returned Parcelables so shared server-side objects are never mutated in place.
     */
    fun installSystemWifiServer(classLoader: ClassLoader) {
        tryHookWifiService(classLoader)
        val systemServiceManager = XposedHelpers.findClassIfExists(
            "com.android.server.SystemServiceManager",
            classLoader,
        ) ?: return
        HookSupport.hookConcreteMethods(systemServiceManager, "startService", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (wifiServerHooked.get()) return
                val serviceClass = param.args.firstOrNull() as? Class<*> ?: return
                if (serviceClass.name.startsWith("com.android.server.wifi.")) {
                    serviceClass.classLoader?.let(::tryHookWifiService)
                }
            }
        })
    }

    private fun tryHookWifiService(classLoader: ClassLoader) {
        if (wifiServerHooked.get()) return
        val service = XposedHelpers.findClassIfExists("com.android.server.wifi.WifiServiceImpl", classLoader) ?: return
        if (!wifiServerHooked.compareAndSet(false, true)) return
        val scanCount = HookSupport.hookConcreteMethods(service, "getScanResults", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (param.hasThrowable()) return
                val result = param.result ?: return
                val callerPkg = CallerIdentityResolver.fromMethodArgs(param.args)
                val state = wifiState(callerPkg) ?: return
                rewriteSystemScanResults(result, state)?.let { param.result = it }
            }
        })
        val infoCount = HookSupport.hookConcreteMethods(service, "getConnectionInfo", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (param.hasThrowable()) return
                val original = param.result as? Parcelable ?: return
                val callerPkg = CallerIdentityResolver.fromMethodArgs(param.args)
                val state = wifiState(callerPkg) ?: return
                val cloned = cloneParcelable(original) ?: return
                rewriteWifiInfoFields(cloned, state)
                param.result = cloned
            }
        })
        if (scanCount == 0 && infoCount == 0) {
            wifiServerHooked.set(false)
        }
    }

    /**
     * Per-caller cell info isolation inside com.android.phone.
     * Deep-clones returned CellInfo Parcelables so shared telephony state is never mutated.
     */
    fun installPhoneService(classLoader: ClassLoader) {
        val manager = XposedHelpers.findClassIfExists("com.android.phone.PhoneInterfaceManager", classLoader) ?: return
        HookSupport.hookConcreteMethods(manager, "getAllCellInfo", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (param.hasThrowable()) return
                val original = param.result as? List<*> ?: return
                val callerPkg = CallerIdentityResolver.fromMethodArgs(param.args)
                val state = cellState(callerPkg) ?: return
                param.result = cloneAndRewriteCellInfoList(original, state)
            }
        })
        val requestHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val callback = param.args.firstOrNull { arg ->
                    arg != null && arg.javaClass.name.contains("ICellInfoCallback")
                } ?: return
                val callerPkg = CallerIdentityResolver.fromMethodArgs(param.args) ?: return
                synchronized(cellCallbacksLock) {
                    if (cellCallbackPackages.size > 256) cellCallbackPackages.clear()
                    cellCallbackPackages[callback] = callerPkg
                }
            }
        }
        HookSupport.hookConcreteMethods(manager, "requestCellInfoUpdate", requestHook)
        HookSupport.hookConcreteMethods(manager, "requestCellInfoUpdateWithWorkSource", requestHook)
        XposedHelpers.findClassIfExists("android.telephony.ICellInfoCallback\$Stub\$Proxy", classLoader)
            ?.let { proxy ->
                HookSupport.hookConcreteMethods(proxy, "onCellInfo", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (param.args.isEmpty()) return
                        val original = param.args[0] as? List<*> ?: return
                        val callback = param.thisObject ?: return
                        val callerPkg = synchronized(cellCallbacksLock) { cellCallbackPackages.remove(callback) }
                        val state = cellState(callerPkg) ?: return
                        param.args[0] = cloneAndRewriteCellInfoList(original, state)
                    }
                })
            }
    }

    private fun cloneAndRewriteCellInfoList(original: List<*>, state: HookState): List<Any?> =
        original.mapNotNull { item ->
            val parcelable = item as? Parcelable ?: return@mapNotNull item
            val clone = cloneParcelable(parcelable) ?: return@mapNotNull null
            rewriteCellInfoFields(clone, state)
            clone
        }

    internal fun isHookableMethod(modifiers: Int, isSynthetic: Boolean, isBridge: Boolean): Boolean =
        HookSupport.isHookableMethod(modifiers, isSynthetic, isBridge)

    private fun cloneParcelable(source: Parcelable): Parcelable? {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeParcelable(source, 0)
            parcel.setDataPosition(0)
            @Suppress("DEPRECATION")
            parcel.readParcelable<Parcelable>(source.javaClass.classLoader)
        } catch (_: Throwable) {
            null
        } finally {
            parcel.recycle()
        }
    }

    private fun rewriteSystemScanResults(result: Any, state: HookState): Any? {
        if (result is List<*>) {
            return result.mapIndexedNotNull { index, scan ->
                val parcelable = scan as? Parcelable ?: return@mapIndexedNotNull scan
                val clone = cloneParcelable(parcelable) ?: return@mapIndexedNotNull null
                rewriteScanResult(clone, state, index)
                clone
            }
        }
        if (result.javaClass.name == "android.content.pm.ParceledListSlice") {
            return runCatching {
                val list = XposedHelpers.callMethod(result, "getList") as? List<*> ?: return@runCatching null
                val clonedList = list.mapIndexedNotNull { index, scan ->
                    val parcelable = scan as? Parcelable ?: return@mapIndexedNotNull scan
                    val clone = cloneParcelable(parcelable) ?: return@mapIndexedNotNull null
                    rewriteScanResult(clone, state, index)
                    clone
                }
                XposedHelpers.newInstance(result.javaClass, clonedList)
            }.getOrNull()
        }
        return null
    }

    private fun hookWifiScans(classLoader: ClassLoader, packageName: String) {
        val manager = XposedHelpers.findClassIfExists("android.net.wifi.WifiManager", classLoader) ?: return
        hookConcreteMethods(manager, "getScanResults", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (param.hasThrowable()) return
                val state = wifiState(packageName) ?: return
                val snapshot = (param.result as? List<*>)?.toList() ?: return
                snapshot.forEachIndexed { index, scan -> rewriteScanResult(scan, state, index) }
            }
        })
    }

    private fun rewriteScanResult(scan: Any?, state: HookState, index: Int) {
        scan ?: return
        val fakeSsid = fakeSsid(state, index)
        runCatching { XposedHelpers.setObjectField(scan, "BSSID", fakeBssid(state, index)) }
        runCatching { XposedHelpers.setObjectField(scan, "SSID", fakeSsid) }
        runCatching {
            val wifiSsid = XposedHelpers.getObjectField(scan, "wifiSsid")
            if (wifiSsid != null) {
                val created = createWifiSsid(wifiSsid.javaClass, fakeSsid)
                if (created != null) XposedHelpers.setObjectField(scan, "wifiSsid", created)
            }
        }
        runCatching { XposedHelpers.setIntField(scan, "level", -42 - (fingerprint(state, index) % 32).toInt()) }
        runCatching { XposedHelpers.setIntField(scan, "frequency", if (index % 2 == 0) 5180 else 2412) }
    }

    private fun rewriteWifiInfoFields(wifiInfo: Any, state: HookState) {
        val fakeSsid = fakeSsid(state, 0)
        runCatching { XposedHelpers.setObjectField(wifiInfo, "mBSSID", fakeBssid(state, 0)) }
        runCatching { XposedHelpers.setObjectField(wifiInfo, "mMacAddress", fakeBssid(state, 99)) }
        runCatching { XposedHelpers.setIntField(wifiInfo, "mRssi", -42 - (fingerprint(state, 7) % 26).toInt()) }
        runCatching { XposedHelpers.setIntField(wifiInfo, "mNetworkId", 1) }
        runCatching {
            val wifiSsid = XposedHelpers.getObjectField(wifiInfo, "mWifiSsid")
            if (wifiSsid != null) {
                val created = createWifiSsid(wifiSsid.javaClass, fakeSsid)
                if (created != null) XposedHelpers.setObjectField(wifiInfo, "mWifiSsid", created)
            }
        }
    }

    private fun createWifiSsid(wifiSsidClass: Class<*>, ssid: String): Any? = runCatching {
        XposedHelpers.callStaticMethod(wifiSsidClass, "createFromAsciiEncoded", ssid)
    }.getOrNull() ?: runCatching {
        XposedHelpers.callStaticMethod(wifiSsidClass, "fromBytes", ssid.toByteArray(Charsets.UTF_8))
    }.getOrNull()

    private fun rewriteCellInfoFields(cellInfo: Any, state: HookState) {
        val identity = runCatching { XposedHelpers.callMethod(cellInfo, "getCellIdentity") }.getOrNull()
            ?: runCatching { XposedHelpers.getObjectField(cellInfo, "mCellIdentity") }.getOrNull()
            ?: return
        val cid = cellId(state)
        val tac = trackingArea(state)
        runCatching { XposedHelpers.setObjectField(identity, "mMccStr", "310") }
        runCatching { XposedHelpers.setObjectField(identity, "mMncStr", "260") }
        runCatching { XposedHelpers.setObjectField(identity, "mAlphaLong", "Atlas Mobile") }
        runCatching { XposedHelpers.setObjectField(identity, "mAlphaShort", "ATLAS") }
        runCatching { XposedHelpers.setIntField(identity, "mCi", cid.toInt()) }
        runCatching { XposedHelpers.setIntField(identity, "mCid", cid.toInt()) }
        runCatching { XposedHelpers.setLongField(identity, "mNci", cid) }
        runCatching { XposedHelpers.setIntField(identity, "mLac", tac) }
        runCatching { XposedHelpers.setIntField(identity, "mTac", tac) }
        val pciMod = if (identity.javaClass.name.endsWith("CellIdentityNr")) 1007 else 503
        runCatching { XposedHelpers.setIntField(identity, "mPci", (fingerprint(state, 31) % pciMod).toInt()) }
    }

    private fun hookCellIdentities(classLoader: ClassLoader, cellProvider: () -> HookState?) {
        // Only hook concrete subclasses — abstract base classes can fail or distort dispatch across Android versions.
        val identities = listOf(
            "android.telephony.CellIdentityGsm",
            "android.telephony.CellIdentityLte",
            "android.telephony.CellIdentityNr",
            "android.telephony.CellIdentityWcdma",
            "android.telephony.CellIdentityTdscdma",
            "android.telephony.CellIdentityCdma",
        )
        identities.forEach { name ->
            hookValue(classLoader, name, "getMccString", cellProvider) { _, _ -> "310" }
            hookValue(classLoader, name, "getMncString", cellProvider) { _, _ -> "260" }
            hookValue(classLoader, name, "getMcc", cellProvider) { _, _ -> 310 }
            hookValue(classLoader, name, "getMnc", cellProvider) { _, _ -> 260 }
            hookValue(classLoader, name, "getOperatorAlphaLong", cellProvider) { _, _ -> "Atlas Mobile" }
            hookValue(classLoader, name, "getOperatorAlphaShort", cellProvider) { _, _ -> "ATLAS" }
        }
        listOf(
            "android.telephony.CellIdentityLte",
            "android.telephony.CellIdentityWcdma",
            "android.telephony.CellIdentityGsm",
            "android.telephony.CellIdentityTdscdma",
        ).forEach { name ->
            hookValue(classLoader, name, "getCid", cellProvider) { state, _ -> cellId(state).toInt() }
            hookValue(classLoader, name, "getCi", cellProvider) { state, _ -> cellId(state).toInt() }
            hookValue(classLoader, name, "getLac", cellProvider) { state, _ -> trackingArea(state) }
            hookValue(classLoader, name, "getTac", cellProvider) { state, _ -> trackingArea(state) }
            hookValue(classLoader, name, "getPci", cellProvider) { state, _ -> (fingerprint(state, 31) % 503).toInt() }
        }
        hookValue(classLoader, "android.telephony.CellIdentityNr", "getNci", cellProvider) { state, _ -> cellId(state) }
        hookValue(classLoader, "android.telephony.CellIdentityNr", "getTac", cellProvider) { state, _ -> trackingArea(state) }
        hookValue(classLoader, "android.telephony.CellIdentityNr", "getPci", cellProvider) { state, _ -> (fingerprint(state, 31) % 1007).toInt() }
    }

    private fun hookLegacyCellLocations(classLoader: ClassLoader, cellProvider: () -> HookState?) {
        hookValue(classLoader, "android.telephony.gsm.GsmCellLocation", "getCid", cellProvider) { state, _ -> cellId(state).toInt() }
        hookValue(classLoader, "android.telephony.gsm.GsmCellLocation", "getLac", cellProvider) { state, _ -> trackingArea(state) }
        val cdma = "android.telephony.cdma.CdmaCellLocation"
        hookValue(classLoader, cdma, "getBaseStationId", cellProvider) { state, _ -> cellId(state).toInt() }
        hookValue(classLoader, cdma, "getNetworkId", cellProvider) { state, _ -> trackingArea(state) }
        hookValue(classLoader, cdma, "getSystemId", cellProvider) { _, _ -> 42 }
    }

    private fun hookValue(
        classLoader: ClassLoader,
        className: String,
        methodName: String,
        enabled: () -> HookState?,
        value: (HookState, Int) -> Any,
    ) {
        val clazz = XposedHelpers.findClassIfExists(className, classLoader) ?: return
        hookConcreteMethods(clazz, methodName, object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                runCatching {
                    enabled()?.let { state -> param.result = value(state, 0) }
                }
            }
        })
    }

    private fun hookConcreteMethods(clazz: Class<*>, methodName: String, hook: XC_MethodHook) {
        HookSupport.hookConcreteMethods(clazz, methodName, hook)
    }

    private fun wifiState(packageName: String?): HookState? =
        MockStateReader.readForPackage(packageName)?.takeIf { it.enabled && it.blockWifiSignals }

    private fun cellState(packageName: String?): HookState? =
        MockStateReader.readForPackage(packageName)?.takeIf { it.enabled && it.blockCellSignals }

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

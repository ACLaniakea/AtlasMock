package dev.aclaniakea.atlasmock.hook

import android.os.SystemClock
import dev.aclaniakea.atlasmock.util.CoordinateOffsetMode
import dev.aclaniakea.atlasmock.util.CoordinateTransform
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.cos
import kotlin.math.sin

internal data class HookState(
    val enabled: Boolean,
    val latitude: Double,
    val longitude: Double,
    val altitude: Double,
    val speed: Float,
    val accuracy: Float,
    val bearing: Float,
    val naturalVariationEnabled: Boolean,
    val jitter: Float,
    val rewriteNetworkSources: Boolean,
    val blockWifiSignals: Boolean,
    val blockCellSignals: Boolean,
    val forgeGnssStatus: Boolean,
    val satelliteCount: Int,
    val synthesizeSteps: Boolean,
    val cadenceStepsPerMinute: Float,
    val updateIntervalMillis: Long,
    val motionStartElapsedMs: Long,
    val motionBase: Float,
    val motionPaused: Boolean,
    val coordOffsetMode: CoordinateOffsetMode = CoordinateOffsetMode.NONE,
) {
    fun coordinate(): Pair<Double, Double> {
        val (baseLat, baseLon) = if (!naturalVariationEnabled || jitter <= 0f) {
            latitude to longitude
        } else {
            val seconds = SystemClock.elapsedRealtime() / 1_000.0
            // Low-frequency waves yield a bounded, continuous offset rather than visible jumps.
            val northMeters = jitter * (0.54 * sin(seconds * 0.39) + 0.18 * sin(seconds * 1.17 + 1.2)).toFloat()
            val eastMeters = jitter * (0.46 * cos(seconds * 0.31 + 0.7) + 0.16 * sin(seconds * 0.91)).toFloat()
            val latitudeOffset = northMeters / 111_320.0
            val longitudeScale = (111_320.0 * cos(Math.toRadians(latitude))).coerceAtLeast(1.0)
            val longitudeOffset = eastMeters / longitudeScale
            latitude + latitudeOffset to longitude + longitudeOffset
        }
        return CoordinateTransform.applyOutputOffset(baseLat, baseLon, coordOffsetMode)
    }

    fun effectiveAltitude(): Double {
        if (!naturalVariationEnabled) return altitude
        val seconds = SystemClock.elapsedRealtime() / 1_000.0
        val wave = 0.28 * sin(seconds * 0.23) + 0.12 * cos(seconds * 0.67 + 0.5)
        return (altitude + wave).coerceIn(-500.0, 20_000.0)
    }

    fun effectiveSpeed(): Float {
        if (!naturalVariationEnabled || speed <= 0f) return speed
        val seconds = SystemClock.elapsedRealtime() / 1_000.0
        val scale = 1.0 + 0.022 * sin(seconds * 0.41) + 0.008 * cos(seconds * 1.03 + 0.8)
        return (speed * scale).toFloat().coerceIn(0f, (1000.0 / 3.6).toFloat())
    }
}

internal object MockStateReader {
    private const val PREFIX = "debug.atlasmock"
    private const val APP_PREFIX = "$PREFIX.app"
    private const val POPUP_PREFIX = "$PREFIX.popup"
    private const val SELF_PACKAGE = "dev.aclaniakea.atlasmock"
    private const val GLOBAL_CACHE_KEY = ""
    private const val ACTIVE_CACHE_TTL_MS = 200L
    private const val INACTIVE_CACHE_TTL_MS = 500L
    private const val ANY_ACTIVE_CACHE_TTL_MS = 250L

    private class CachedHookState(val value: HookState?, val updatedAtMs: Long)

    @Volatile private var cachedAnyActiveAtMs: Long = 0L
    @Volatile private var cachedAnyActive: Boolean = false

    private val getter by lazy {
        Class.forName("android.os.SystemProperties")
            .getDeclaredMethod("get", String::class.java, String::class.java)
            .apply { isAccessible = true }
    }

    @Volatile private var cachedAppRev: String = ""
    @Volatile private var cachedPkgToSlot: Map<String, Int> = emptyMap()

    @Volatile private var cachedPopupRev: String = ""
    @Volatile private var cachedPopupPackages: Set<String> = emptySet()

    private val stateCache = ConcurrentHashMap<String, CachedHookState>()

    fun read(): HookState? = readGlobal()

    fun readForPackage(packageName: String?): HookState? = runCatching {
        if (packageName == SELF_PACKAGE) return null
        val cacheKey = if (packageName.isNullOrBlank()) GLOBAL_CACHE_KEY else packageName
        val now = SystemClock.elapsedRealtime()
        val cached = stateCache[cacheKey]
        if (cached != null) {
            val ttl = if (cached.value != null) ACTIVE_CACHE_TTL_MS else INACTIVE_CACHE_TTL_MS
            if (now - cached.updatedAtMs < ttl) return cached.value
        }
        val resolved = resolveForPackage(packageName)
        if (stateCache.size > 128) stateCache.clear()
        stateCache[cacheKey] = CachedHookState(resolved, now)
        resolved
    }.getOrNull()

    fun hasAnyActiveMock(): Boolean = runCatching {
        val now = SystemClock.elapsedRealtime()
        if (now - cachedAnyActiveAtMs < ANY_ACTIVE_CACHE_TTL_MS) return cachedAnyActive
        val active = get("$PREFIX.enabled", "0") == "1" ||
            (get("$APP_PREFIX.count", "0").toIntOrNull() ?: 0) > 0
        cachedAnyActive = active
        cachedAnyActiveAtMs = now
        active
    }.getOrDefault(false)

    private fun resolveForPackage(packageName: String?): HookState? {
        if (packageName == SELF_PACKAGE) return null
        if (!packageName.isNullOrBlank()) {
            val slot = slotMap()[packageName]
            if (slot != null) {
                val cfg = MockSlotCodec.decodeConfig(get("$APP_PREFIX.$slot.cfg", ""))
                if (cfg != null) {
                    if (cfg.mode == SlotMode.BYPASS) return null
                    val pos = MockSlotCodec.decodePosition(get("$APP_PREFIX.$slot.pos", "")) ?: return null
                    val mot = MockSlotCodec.decodeMotion(get("$APP_PREFIX.$slot.mot", ""))
                        ?: DecodedMotion(0L, 0f, false)
                    return HookState(
                        enabled = true,
                        latitude = pos.latitude,
                        longitude = pos.longitude,
                        altitude = pos.altitude,
                        speed = pos.speed,
                        accuracy = pos.accuracy,
                        bearing = pos.bearing,
                        naturalVariationEnabled = cfg.naturalVariationEnabled,
                        jitter = cfg.jitter,
                        rewriteNetworkSources = cfg.rewriteNetworkSources,
                        blockWifiSignals = cfg.blockWifiSignals,
                        blockCellSignals = cfg.blockCellSignals,
                        forgeGnssStatus = cfg.forgeGnssStatus,
                        satelliteCount = cfg.satelliteCount,
                        synthesizeSteps = cfg.synthesizeSteps,
                        cadenceStepsPerMinute = cfg.cadenceStepsPerMinute,
                        updateIntervalMillis = cfg.updateIntervalMillis,
                        motionStartElapsedMs = mot.motionStartElapsedMs,
                        motionBase = mot.motionBase,
                        motionPaused = mot.motionPaused,
                        coordOffsetMode = cfg.coordOffsetMode,
                    )
                }
            }
        }
        return readGlobal()
    }

    fun isBypassed(packageName: String?): Boolean = runCatching {
        if (packageName == SELF_PACKAGE) return true
        if (packageName.isNullOrBlank()) return false
        val slot = slotMap()[packageName] ?: return false
        val cfg = MockSlotCodec.decodeConfig(get("$APP_PREFIX.$slot.cfg", "")) ?: return false
        cfg.mode == SlotMode.BYPASS
    }.getOrDefault(false)

    fun activeAppPackages(): Set<String> = slotMap().keys

    fun shouldPopupOnOpen(packageName: String): Boolean = runCatching {
        if (packageName.isBlank()) return false
        popupPackages().contains(packageName)
    }.getOrDefault(false)

    fun readGlobal(): HookState? = runCatching {
        if (get("$PREFIX.enabled", "0") != "1") return null
        val compactPos = MockSlotCodec.decodePosition(get("$PREFIX.pos", ""))
        val latitude = compactPos?.latitude ?: get("$PREFIX.latitude", "0").toDouble()
        val longitude = compactPos?.longitude ?: get("$PREFIX.longitude", "0").toDouble()
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        HookState(
            enabled = true,
            latitude = latitude,
            longitude = longitude,
            altitude = compactPos?.altitude ?: get("$PREFIX.altitude", "80").toDouble().coerceIn(-500.0, 20_000.0),
            speed = compactPos?.speed ?: get("$PREFIX.speed", "1.4").toFloat().coerceIn(0f, (1000.0 / 3.6).toFloat()),
            accuracy = compactPos?.accuracy ?: get("$PREFIX.accuracy", "8").toFloat().coerceIn(1f, 500f),
            bearing = compactPos?.bearing ?: get("$PREFIX.bearing", "0").toFloat().let { ((it % 360f) + 360f) % 360f },
            naturalVariationEnabled = get("$PREFIX.natural_variation", "0") == "1",
            jitter = get("$PREFIX.jitter", "0").toFloat().coerceIn(0f, 100f),
            rewriteNetworkSources = get("$PREFIX.rewrite_network", "1") == "1",
            blockWifiSignals = get("$PREFIX.block_wifi", "1") == "1",
            blockCellSignals = get("$PREFIX.block_cell", "1") == "1",
            forgeGnssStatus = get("$PREFIX.gnss", "1") == "1",
            satelliteCount = get("$PREFIX.satellites", "24").toInt().coerceIn(8, 40),
            synthesizeSteps = get("$PREFIX.motion", "1") == "1",
            cadenceStepsPerMinute = get("$PREFIX.cadence", "108").toFloat().coerceIn(1f, 300f),
            updateIntervalMillis = get("$PREFIX.interval_ms", "500").toLong().coerceIn(50L, 2_000L),
            motionStartElapsedMs = get("$PREFIX.motion_start_ms", "0").toLong(),
            motionBase = get("$PREFIX.motion_base", "0").toFloat(),
            motionPaused = get("$PREFIX.motion_paused", "0") == "1",
            coordOffsetMode = CoordinateOffsetMode.fromWireValue(
                get("$PREFIX.coord_offset", "0").toIntOrNull() ?: 0,
            ),
        )
    }.getOrNull()

    fun loggingEnabled(): Boolean = runCatching {
        get("$PREFIX.logging", "0") == "1"
    }.getOrDefault(false)

    private fun slotMap(): Map<String, Int> {
        val rev = get("$APP_PREFIX.rev", "")
        if (rev == cachedAppRev) return cachedPkgToSlot
        val count = get("$APP_PREFIX.count", "0").toIntOrNull()?.coerceIn(0, 256) ?: 0
        val updated = buildMap(count) {
            for (index in 0 until count) {
                val pkg = get("$APP_PREFIX.$index.pkg", "")
                if (pkg.isNotEmpty()) put(pkg, index)
            }
        }
        cachedPkgToSlot = updated
        cachedAppRev = rev
        stateCache.clear()
        return updated
    }

    private fun popupPackages(): Set<String> {
        val rev = get("$POPUP_PREFIX.rev", "")
        if (rev == cachedPopupRev) return cachedPopupPackages
        val count = get("$POPUP_PREFIX.count", "0").toIntOrNull()?.coerceIn(0, 256) ?: 0
        val updated = buildSet(count) {
            for (index in 0 until count) {
                val pkg = get("$POPUP_PREFIX.$index", "")
                if (pkg.isNotEmpty()) add(pkg)
            }
        }
        cachedPopupPackages = updated
        cachedPopupRev = rev
        return updated
    }

    private fun get(key: String, defaultValue: String): String =
        getter.invoke(null, key, defaultValue) as String
}

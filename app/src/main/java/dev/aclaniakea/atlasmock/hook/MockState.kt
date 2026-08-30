package dev.aclaniakea.atlasmock.hook

import kotlin.math.PI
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
) {
    fun coordinate(): Pair<Double, Double> {
        if (!naturalVariationEnabled || jitter <= 0f) return latitude to longitude
        val seconds = android.os.SystemClock.elapsedRealtime() / 1_000.0
        // Low-frequency waves yield a bounded, continuous offset rather than visible jumps.
        val northMeters = jitter * (0.54 * sin(seconds * 0.39) + 0.18 * sin(seconds * 1.17 + 1.2)).toFloat()
        val eastMeters = jitter * (0.46 * cos(seconds * 0.31 + 0.7) + 0.16 * sin(seconds * 0.91)).toFloat()
        val latitudeOffset = northMeters / 111_320.0
        val longitudeScale = (111_320.0 * cos(Math.toRadians(latitude))).coerceAtLeast(1.0)
        val longitudeOffset = eastMeters / longitudeScale
        return latitude + latitudeOffset to longitude + longitudeOffset
    }
}

internal object MockStateReader {
    private const val PREFIX = "debug.atlasmock"
    private val getter by lazy {
        Class.forName("android.os.SystemProperties")
            .getDeclaredMethod("get", String::class.java, String::class.java)
            .apply { isAccessible = true }
    }

    fun read(): HookState? = runCatching {
        if (get("$PREFIX.enabled", "0") != "1") return null
        val latitude = get("$PREFIX.latitude", "0").toDouble()
        val longitude = get("$PREFIX.longitude", "0").toDouble()
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        HookState(
            enabled = true,
            latitude = latitude,
            longitude = longitude,
            altitude = get("$PREFIX.altitude", "80").toDouble().coerceIn(-500.0, 20_000.0),
            speed = get("$PREFIX.speed", "1.4").toFloat().coerceIn(0f, (1000.0 / 3.6).toFloat()),
            accuracy = get("$PREFIX.accuracy", "8").toFloat().coerceIn(1f, 500f),
            bearing = get("$PREFIX.bearing", "0").toFloat().let { ((it % 360f) + 360f) % 360f },
            naturalVariationEnabled = get("$PREFIX.natural_variation", "0") == "1",
            jitter = get("$PREFIX.jitter", "0").toFloat().coerceIn(0f, 100f),
            rewriteNetworkSources = get("$PREFIX.rewrite_network", "1") == "1",
            blockWifiSignals = get("$PREFIX.block_wifi", "1") == "1",
            blockCellSignals = get("$PREFIX.block_cell", "1") == "1",
            forgeGnssStatus = get("$PREFIX.gnss", "1") == "1",
            satelliteCount = get("$PREFIX.satellites", "24").toInt().coerceIn(8, 40),
            synthesizeSteps = get("$PREFIX.motion", "1") == "1",
            cadenceStepsPerMinute = get("$PREFIX.cadence", "108").toFloat().coerceIn(1f, 300f),
            updateIntervalMillis = get("$PREFIX.interval_ms", "100").toLong().coerceIn(50L, 1_000L),
            motionStartElapsedMs = get("$PREFIX.motion_start_ms", "0").toLong(),
            motionBase = get("$PREFIX.motion_base", "0").toFloat(),
            motionPaused = get("$PREFIX.motion_paused", "0") == "1",
        )
    }.getOrNull()

    fun loggingEnabled(): Boolean = runCatching {
        get("$PREFIX.logging", "0") == "1"
    }.getOrDefault(false)

    private fun get(key: String, defaultValue: String): String =
        getter.invoke(null, key, defaultValue) as String
}

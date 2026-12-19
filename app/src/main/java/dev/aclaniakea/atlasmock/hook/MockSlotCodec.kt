package dev.aclaniakea.atlasmock.hook

import dev.aclaniakea.atlasmock.util.CoordinateOffsetMode
import java.util.Locale

internal enum class SlotMode(val wireValue: Int) {
    BYPASS(0),
    MOCK(1),
    ;

    companion object {
        fun fromWireValue(value: Int): SlotMode =
            entries.firstOrNull { it.wireValue == value } ?: BYPASS
    }
}

internal data class DecodedPosition(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double,
    val speed: Float,
    val accuracy: Float,
    val bearing: Float,
)

internal data class DecodedConfig(
    val mode: SlotMode,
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
    val coordOffsetMode: CoordinateOffsetMode,
)

internal data class DecodedMotion(
    val motionStartElapsedMs: Long,
    val motionBase: Float,
    val motionPaused: Boolean,
)

/**
 * Compact ASCII codec keeping every per-app system property safely under Android's 91-char limit.
 */
internal object MockSlotCodec {
    const val MAX_PROPERTY_LENGTH = 91
    private const val MAX_SPEED_MPS = 1000.0 / 3.6

    fun encodePosition(
        latitude: Double,
        longitude: Double,
        altitude: Double,
        speed: Double,
        accuracy: Float,
        bearing: Float,
    ): String {
        val lat = latitude.coerceIn(-90.0, 90.0)
        val lon = longitude.coerceIn(-180.0, 180.0)
        val alt = altitude.coerceIn(-500.0, 20_000.0)
        val spd = speed.coerceIn(0.0, MAX_SPEED_MPS)
        val acc = accuracy.coerceIn(1f, 500f)
        val brg = normalizeBearing(bearing)
        return String.format(
            Locale.US,
            "%.6f,%.6f,%.1f,%.2f,%.1f,%.1f",
            lat,
            lon,
            alt,
            spd,
            acc,
            brg,
        )
    }

    fun decodePosition(raw: String?): DecodedPosition? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split(',')
        if (parts.size < 6) return null
        return runCatching {
            val lat = parts[0].toDouble()
            val lon = parts[1].toDouble()
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            DecodedPosition(
                latitude = lat,
                longitude = lon,
                altitude = parts[2].toDouble().coerceIn(-500.0, 20_000.0),
                speed = parts[3].toFloat().coerceIn(0f, MAX_SPEED_MPS.toFloat()),
                accuracy = parts[4].toFloat().coerceIn(1f, 500f),
                bearing = normalizeBearing(parts[5].toFloat()),
            )
        }.getOrNull()
    }

    fun encodeConfig(
        mode: SlotMode,
        naturalVariationEnabled: Boolean,
        jitter: Float,
        rewriteNetworkSources: Boolean,
        blockWifiSignals: Boolean,
        blockCellSignals: Boolean,
        forgeGnssStatus: Boolean,
        satelliteCount: Int,
        synthesizeSteps: Boolean,
        cadenceStepsPerMinute: Float,
        updateIntervalMillis: Long,
        coordOffsetMode: CoordinateOffsetMode,
    ): String = String.format(
        Locale.US,
        "%d,%d,%.1f,%d,%d,%d,%d,%d,%d,%.1f,%d,%d",
        mode.wireValue,
        naturalVariationEnabled.flag(),
        jitter.coerceIn(0f, 100f),
        rewriteNetworkSources.flag(),
        blockWifiSignals.flag(),
        blockCellSignals.flag(),
        forgeGnssStatus.flag(),
        satelliteCount.coerceIn(8, 40),
        synthesizeSteps.flag(),
        cadenceStepsPerMinute.coerceIn(1f, 300f),
        updateIntervalMillis.coerceIn(50L, 2_000L),
        coordOffsetMode.wireValue,
    )

    fun decodeConfig(raw: String?): DecodedConfig? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split(',')
        if (parts.size < 12) return null
        return runCatching {
            DecodedConfig(
                mode = SlotMode.fromWireValue(parts[0].toInt()),
                naturalVariationEnabled = parts[1] == "1",
                jitter = parts[2].toFloat().coerceIn(0f, 100f),
                rewriteNetworkSources = parts[3] == "1",
                blockWifiSignals = parts[4] == "1",
                blockCellSignals = parts[5] == "1",
                forgeGnssStatus = parts[6] == "1",
                satelliteCount = parts[7].toInt().coerceIn(8, 40),
                synthesizeSteps = parts[8] == "1",
                cadenceStepsPerMinute = parts[9].toFloat().coerceIn(1f, 300f),
                updateIntervalMillis = parts[10].toLong().coerceIn(50L, 2_000L),
                coordOffsetMode = CoordinateOffsetMode.fromWireValue(parts[11].toInt()),
            )
        }.getOrNull()
    }

    fun encodeMotion(
        motionStartElapsedMs: Long,
        motionBase: Float,
        motionPaused: Boolean,
    ): String = String.format(
        Locale.US,
        "%d,%.1f,%d",
        motionStartElapsedMs.coerceAtLeast(0L),
        motionBase.coerceAtLeast(0f),
        motionPaused.flag(),
    )

    fun decodeMotion(raw: String?): DecodedMotion? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split(',')
        if (parts.size < 3) return null
        return runCatching {
            DecodedMotion(
                motionStartElapsedMs = parts[0].toLong().coerceAtLeast(0L),
                motionBase = parts[1].toFloat().coerceAtLeast(0f),
                motionPaused = parts[2] == "1",
            )
        }.getOrNull()
    }

    private fun Boolean.flag(): Int = if (this) 1 else 0
    private fun normalizeBearing(value: Float): Float = ((value % 360f) + 360f) % 360f
}

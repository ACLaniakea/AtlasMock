package dev.aclaniakea.atlasmock.hook.gnss

import android.location.GnssStatus
import de.robv.android.xposed.XposedHelpers
import dev.aclaniakea.atlasmock.hook.MockStateReader

internal object SyntheticGnss {
    private data class Snapshot(
        val count: Int,
        val packed: IntArray,
        val cn0: FloatArray,
        val elevation: FloatArray,
        val azimuth: FloatArray,
        val frequency: FloatArray,
        val baseband: FloatArray,
    )

    private const val FLAG_EPHEMERIS = 1
    private const val FLAG_ALMANAC = 1 shl 1
    private const val FLAG_USED_IN_FIX = 1 shl 2
    private const val FLAG_CARRIER = 1 shl 3
    private const val FLAG_BASEBAND_CN0 = 1 shl 4

    fun statusOrNull(packageName: String? = null): Any? {
        val data = snapshot(packageName) ?: return null
        return runCatching {
            XposedHelpers.callStaticMethod(
                GnssStatus::class.java,
                "wrap",
                data.count,
                data.packed,
                data.cn0,
                data.elevation,
                data.azimuth,
                data.frequency,
                data.baseband,
            )
        }.getOrNull()
    }

    private fun snapshot(packageName: String?): Snapshot? {
        val state = MockStateReader.readForPackage(packageName) ?: return null
        if (!state.forgeGnssStatus) return null
        val count = state.satelliteCount
        val packed = IntArray(count)
        val cn0 = FloatArray(count)
        val elevation = FloatArray(count)
        val azimuth = FloatArray(count)
        val frequency = FloatArray(count)
        val baseband = FloatArray(count)
        val rotation = ((System.currentTimeMillis() / 10_000L) % 360).toFloat()

        repeat(count) { index ->
            val constellation = when (index % 3) {
                0 -> GnssStatus.CONSTELLATION_GPS
                1 -> GnssStatus.CONSTELLATION_BEIDOU
                else -> GnssStatus.CONSTELLATION_GALILEO
            }
            val svid = when (constellation) {
                GnssStatus.CONSTELLATION_GPS -> index / 3 + 3
                GnssStatus.CONSTELLATION_BEIDOU -> index / 3 + 19
                else -> index / 3 + 5
            }
            val flags = FLAG_EPHEMERIS or FLAG_ALMANAC or FLAG_CARRIER or
                FLAG_BASEBAND_CN0 or if (index < (count * 2 / 3)) FLAG_USED_IN_FIX else 0
            packed[index] = (svid shl 12) or (constellation shl 8) or flags
            cn0[index] = 29f + (index * 7 % 18)
            baseband[index] = cn0[index] - 2.5f
            elevation[index] = 12f + (index * 11 % 70)
            azimuth[index] = (rotation + index * (360f / count)) % 360f
            frequency[index] = when (constellation) {
                GnssStatus.CONSTELLATION_BEIDOU -> 1_561_098_000f
                else -> 1_575_420_000f
            }
        }

        return Snapshot(count, packed, cn0, elevation, azimuth, frequency, baseband)
    }

    fun replaceCallbackArguments(args: Array<Any?>, packageName: String? = null) {
        if (args.isEmpty()) return
        if (args[0] is GnssStatus) {
            statusOrNull(packageName)?.let { args[0] = it }
            return
        }
        if (args[0] is Int) {
            val data = snapshot(packageName) ?: return
            args[0] = data.count
            if (args.getOrNull(1) is IntArray) args[1] = data.packed
            if (args.getOrNull(2) is FloatArray) args[2] = data.cn0
            if (args.getOrNull(3) is FloatArray) args[3] = data.elevation
            if (args.getOrNull(4) is FloatArray) args[4] = data.azimuth
            if (args.getOrNull(5) is FloatArray) args[5] = data.frequency
            if (args.getOrNull(6) is FloatArray) args[6] = data.baseband
        }
    }
}

package dev.aclaniakea.atlasmock.util

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class CoordinateDatum {
    WGS84,
    GCJ02,
    BD09,
}

enum class CoordinateOffsetMode(val wireValue: Int) {
    NONE(0),
    WGS84_TO_GCJ02(1),
    GCJ02_TO_WGS84(2),
    ;

    companion object {
        fun fromWireValue(value: Int): CoordinateOffsetMode =
            entries.firstOrNull { it.wireValue == value } ?: NONE
    }
}

/**
 * Pure Kotlin conversions between WGS-84, GCJ-02, and BD-09 coordinate datums.
 * Coordinates outside the approximate mainland China bounding box are returned unchanged.
 */
object CoordinateTransform {
    private const val SEMI_MAJOR_AXIS = 6_378_245.0
    private const val ECCENTRICITY_SQUARED = 0.00669342162296594323
    private const val X_PI = PI * 3000.0 / 180.0

    fun outOfChina(latitude: Double, longitude: Double): Boolean =
        longitude !in 72.004..137.8347 || latitude !in 0.8293..55.8271

    fun wgs84ToGcj02(latitude: Double, longitude: Double): Pair<Double, Double> {
        if (outOfChina(latitude, longitude)) return latitude to longitude
        val (dLat, dLon) = delta(latitude, longitude)
        return clamp(latitude + dLat, longitude + dLon)
    }

    fun gcj02ToWgs84(latitude: Double, longitude: Double): Pair<Double, Double> {
        if (outOfChina(latitude, longitude)) return latitude to longitude
        var currentLat = latitude
        var currentLon = longitude
        repeat(4) {
            val (mappedLat, mappedLon) = wgs84ToGcj02(currentLat, currentLon)
            currentLat -= mappedLat - latitude
            currentLon -= mappedLon - longitude
        }
        return clamp(currentLat, currentLon)
    }

    fun gcj02ToBd09(latitude: Double, longitude: Double): Pair<Double, Double> {
        if (outOfChina(latitude, longitude)) return latitude to longitude
        val z = sqrt(longitude * longitude + latitude * latitude) + 0.00002 * sin(latitude * X_PI)
        val theta = atan2(latitude, longitude) + 0.000003 * cos(longitude * X_PI)
        return clamp(z * sin(theta) + 0.006, z * cos(theta) + 0.0065)
    }

    fun bd09ToGcj02(latitude: Double, longitude: Double): Pair<Double, Double> {
        if (outOfChina(latitude, longitude)) return latitude to longitude
        val x = longitude - 0.0065
        val y = latitude - 0.006
        val z = sqrt(x * x + y * y) - 0.00002 * sin(y * X_PI)
        val theta = atan2(y, x) - 0.000003 * cos(x * X_PI)
        return clamp(z * sin(theta), z * cos(theta))
    }

    fun toWgs84(latitude: Double, longitude: Double, datum: CoordinateDatum): Pair<Double, Double> =
        when (datum) {
            CoordinateDatum.WGS84 -> clamp(latitude, longitude)
            CoordinateDatum.GCJ02 -> gcj02ToWgs84(latitude, longitude)
            CoordinateDatum.BD09 -> {
                val (gcjLat, gcjLon) = bd09ToGcj02(latitude, longitude)
                gcj02ToWgs84(gcjLat, gcjLon)
            }
        }

    fun fromWgs84(latitude: Double, longitude: Double, datum: CoordinateDatum): Pair<Double, Double> =
        when (datum) {
            CoordinateDatum.WGS84 -> clamp(latitude, longitude)
            CoordinateDatum.GCJ02 -> wgs84ToGcj02(latitude, longitude)
            CoordinateDatum.BD09 -> {
                val (gcjLat, gcjLon) = wgs84ToGcj02(latitude, longitude)
                gcj02ToBd09(gcjLat, gcjLon)
            }
        }

    fun applyOutputOffset(
        latitude: Double,
        longitude: Double,
        mode: CoordinateOffsetMode,
    ): Pair<Double, Double> = when (mode) {
        CoordinateOffsetMode.NONE -> clamp(latitude, longitude)
        CoordinateOffsetMode.WGS84_TO_GCJ02 -> wgs84ToGcj02(latitude, longitude)
        CoordinateOffsetMode.GCJ02_TO_WGS84 -> gcj02ToWgs84(latitude, longitude)
    }

    private fun delta(latitude: Double, longitude: Double): Pair<Double, Double> {
        var dLat = transformLat(longitude - 105.0, latitude - 35.0)
        var dLon = transformLon(longitude - 105.0, latitude - 35.0)
        val radLat = latitude / 180.0 * PI
        var magic = sin(radLat)
        magic = 1.0 - ECCENTRICITY_SQUARED * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((SEMI_MAJOR_AXIS * (1.0 - ECCENTRICITY_SQUARED)) / (magic * sqrtMagic) * PI)
        dLon = (dLon * 180.0) / (SEMI_MAJOR_AXIS / sqrtMagic * cos(radLat) * PI)
        return dLat to dLon
    }

    private fun transformLat(x: Double, y: Double): Double {
        var result = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        result += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        result += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        result += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return result
    }

    private fun transformLon(x: Double, y: Double): Double {
        var result = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        result += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        result += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        result += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return result
    }

    private fun clamp(latitude: Double, longitude: Double): Pair<Double, Double> =
        latitude.coerceIn(-90.0, 90.0) to longitude.coerceIn(-180.0, 180.0)
}

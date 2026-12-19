package dev.aclaniakea.atlasmock.route

import dev.aclaniakea.atlasmock.model.MapPoint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object RouteInterpolator {
    private const val EARTH_RADIUS = 6_371_000.0

    fun distanceMeters(a: MapPoint, b: MapPoint): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val deltaLat = lat2 - lat1
        val deltaLon = Math.toRadians(b.longitude - a.longitude)
        val h = sin(deltaLat / 2) * sin(deltaLat / 2) +
            cos(lat1) * cos(lat2) * sin(deltaLon / 2) * sin(deltaLon / 2)
        return 2 * EARTH_RADIUS * atan2(sqrt(h), sqrt(1 - h))
    }

    fun bearingDegrees(a: MapPoint, b: MapPoint): Float {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val deltaLon = Math.toRadians(b.longitude - a.longitude)
        val eastward = sin(deltaLon) * cos(lat2)
        val northward = cos(lat1) * sin(lat2) -
            sin(lat1) * cos(lat2) * cos(deltaLon)
        val clockwiseFromNorth = Math.toDegrees(atan2(eastward, northward))
        return ((clockwiseFromNorth + 360.0) % 360.0).toFloat()
    }

    fun interpolate(a: MapPoint, b: MapPoint, fraction: Double): MapPoint {
        val value = fraction.coerceIn(0.0, 1.0)
        return MapPoint(
            latitude = a.latitude + (b.latitude - a.latitude) * value,
            longitude = a.longitude + (b.longitude - a.longitude) * value,
            name = "路线中",
        )
    }

    fun destination(start: MapPoint, distanceMeters: Double, bearingDegrees: Float): MapPoint {
        val angularDistance = distanceMeters / EARTH_RADIUS
        val bearing = Math.toRadians(bearingDegrees.toDouble())
        val latitude = Math.toRadians(start.latitude)
        val longitude = Math.toRadians(start.longitude)
        val targetLatitude = kotlin.math.asin(
            sin(latitude) * cos(angularDistance) +
                cos(latitude) * sin(angularDistance) * cos(bearing)
        )
        val targetLongitude = longitude + atan2(
            sin(bearing) * sin(angularDistance) * cos(latitude),
            cos(angularDistance) - sin(latitude) * sin(targetLatitude),
        )
        return MapPoint(
            latitude = Math.toDegrees(targetLatitude),
            longitude = ((Math.toDegrees(targetLongitude) + 540.0) % 360.0) - 180.0,
            name = "摇杆移动",
        )
    }

    fun traversalPoints(points: List<MapPoint>, loop: Boolean): List<MapPoint> {
        if (!loop || points.size < 2) return points
        return if (distanceMeters(points.last(), points.first()) <= 0.01) points else points + points.first()
    }

    fun totalDistanceMeters(points: List<MapPoint>, loop: Boolean): Double {
        val traversal = traversalPoints(points, loop)
        if (traversal.size < 2) return 0.0
        var total = 0.0
        for (index in 0 until traversal.lastIndex) {
            total += distanceMeters(traversal[index], traversal[index + 1])
        }
        return total
    }
}

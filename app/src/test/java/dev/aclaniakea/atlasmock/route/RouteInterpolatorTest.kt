package dev.aclaniakea.atlasmock.route

import dev.aclaniakea.atlasmock.model.MapPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteInterpolatorTest {
    private val losAngeles = MapPoint(34.052235, -118.243683)

    @Test
    fun interpolationKeepsEndpoints() {
        val end = MapPoint(34.062235, -118.233683)
        assertEquals(losAngeles, RouteInterpolator.interpolate(losAngeles, end, 0.0).copy(name = losAngeles.name))
        val actualEnd = RouteInterpolator.interpolate(losAngeles, end, 1.0)
        assertEquals(end.latitude, actualEnd.latitude, 1e-9)
        assertEquals(end.longitude, actualEnd.longitude, 1e-9)
    }

    @Test
    fun destinationMovesRequestedDistanceNorth() {
        val destination = RouteInterpolator.destination(losAngeles, 100.0, 0f)
        assertEquals(100.0, RouteInterpolator.distanceMeters(losAngeles, destination), 0.05)
        assertTrue(destination.latitude > losAngeles.latitude)
        assertEquals(losAngeles.longitude, destination.longitude, 1e-7)
    }

    @Test
    fun bearingUsesClockwiseDegreesFromNorth() {
        val east = MapPoint(losAngeles.latitude, losAngeles.longitude + 0.01)
        assertEquals(90.0, RouteInterpolator.bearingDegrees(losAngeles, east).toDouble(), 0.01)
    }

    @Test
    fun loopAddsAContinuousReturnSegment() {
        val second = MapPoint(34.053, -118.242)
        val third = MapPoint(34.051, -118.241)
        val traversal = RouteInterpolator.traversalPoints(listOf(losAngeles, second, third), true)

        assertEquals(4, traversal.size)
        assertEquals(losAngeles, traversal.last())
    }

    @Test
    fun alreadyClosedLoopIsNotDuplicated() {
        val second = MapPoint(34.053, -118.242)
        val traversal = RouteInterpolator.traversalPoints(listOf(losAngeles, second, losAngeles), true)

        assertEquals(3, traversal.size)
    }

    @Test
    fun totalDistanceSumsSegmentsAndLoopClosure() {
        val north = RouteInterpolator.destination(losAngeles, 500.0, 0f)
        val east = RouteInterpolator.destination(north, 500.0, 90f)
        val openDistance = RouteInterpolator.totalDistanceMeters(listOf(losAngeles, north, east), loop = false)
        val loopDistance = RouteInterpolator.totalDistanceMeters(listOf(losAngeles, north, east), loop = true)

        assertEquals(1000.0, openDistance, 2.0)
        assertTrue(loopDistance > openDistance + 600.0)
    }
}

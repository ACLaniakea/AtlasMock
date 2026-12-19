package dev.aclaniakea.atlasmock.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CoordinateTransformTest {
    @Test
    fun roundTripsGcj02AndBd09InChina() {
        val wgsLat = 39.908722
        val wgsLon = 116.397499

        val (gcjLat, gcjLon) = CoordinateTransform.wgs84ToGcj02(wgsLat, wgsLon)
        assertNotEquals(wgsLat, gcjLat, 1e-5)
        assertNotEquals(wgsLon, gcjLon, 1e-5)

        val (backLat, backLon) = CoordinateTransform.gcj02ToWgs84(gcjLat, gcjLon)
        assertEquals(wgsLat, backLat, 1e-6)
        assertEquals(wgsLon, backLon, 1e-6)

        val (bdLat, bdLon) = CoordinateTransform.fromWgs84(wgsLat, wgsLon, CoordinateDatum.BD09)
        val (fromBdLat, fromBdLon) = CoordinateTransform.toWgs84(bdLat, bdLon, CoordinateDatum.BD09)
        assertEquals(wgsLat, fromBdLat, 1e-6)
        assertEquals(wgsLon, fromBdLon, 1e-6)
    }

    @Test
    fun leavesCoordinatesOutsideChinaUnchanged() {
        val lat = 34.052235
        val lon = -118.243683
        assertEquals(lat to lon, CoordinateTransform.wgs84ToGcj02(lat, lon))
        assertEquals(lat to lon, CoordinateTransform.gcj02ToWgs84(lat, lon))
        assertEquals(lat to lon, CoordinateTransform.toWgs84(lat, lon, CoordinateDatum.BD09))
        assertEquals(lat to lon, CoordinateTransform.applyOutputOffset(lat, lon, CoordinateOffsetMode.WGS84_TO_GCJ02))
    }

    @Test
    fun appliesOutputOffsetMode() {
        val lat = 31.230416
        val lon = 121.473701
        assertEquals(lat to lon, CoordinateTransform.applyOutputOffset(lat, lon, CoordinateOffsetMode.NONE))
        assertEquals(
            CoordinateTransform.wgs84ToGcj02(lat, lon),
            CoordinateTransform.applyOutputOffset(lat, lon, CoordinateOffsetMode.WGS84_TO_GCJ02),
        )
        assertEquals(
            CoordinateTransform.gcj02ToWgs84(lat, lon),
            CoordinateTransform.applyOutputOffset(lat, lon, CoordinateOffsetMode.GCJ02_TO_WGS84),
        )
    }
}

package dev.aclaniakea.atlasmock.route

import dev.aclaniakea.atlasmock.model.MapPoint
import dev.aclaniakea.atlasmock.model.SavedRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class GpxCodecTest {
    @Test
    fun exportsAndParsesTrackPointsRoundTrip() {
        val route = SavedRoute(
            id = 1L,
            name = "Morning Run & Test",
            points = listOf(
                MapPoint(39.908722, 116.397499, "Start"),
                MapPoint(39.915000, 116.404000, "End"),
            ),
        )
        val xml = GpxCodec.export(route)
        assertTrue(xml.contains("Morning Run &amp; Test"))
        val parsed = GpxCodec.parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8))).getOrThrow()
        assertEquals(2, parsed.size)
        assertEquals(route.points[0].latitude, parsed[0].latitude, 1e-6)
        assertEquals(route.points[1].longitude, parsed[1].longitude, 1e-6)
        assertEquals("Start", parsed[0].name)
        assertEquals("End", parsed[1].name)
    }

    @Test
    fun fallsBackToRoutePointsAndWaypoints() {
        val rteXml = """
            <gpx version="1.1">
              <rte>
                <rtept lat="34.05" lon="-118.24"><name>A</name></rtept>
                <rtept lat="34.06" lon="-118.25" />
              </rte>
            </gpx>
        """.trimIndent()
        val rtePoints = GpxCodec.parse(ByteArrayInputStream(rteXml.toByteArray(Charsets.UTF_8))).getOrThrow()
        assertEquals(2, rtePoints.size)
        assertEquals("A", rtePoints[0].name)

        val wptXml = """
            <gpx version="1.1">
              <wpt lat="35.68" lon="139.76"><name>Tokyo</name></wpt>
            </gpx>
        """.trimIndent()
        val wptPoints = GpxCodec.parse(ByteArrayInputStream(wptXml.toByteArray(Charsets.UTF_8))).getOrThrow()
        assertEquals(1, wptPoints.size)
        assertEquals("Tokyo", wptPoints[0].name)
    }
}

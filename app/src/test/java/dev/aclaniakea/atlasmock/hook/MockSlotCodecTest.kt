package dev.aclaniakea.atlasmock.hook

import dev.aclaniakea.atlasmock.util.CoordinateOffsetMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MockSlotCodecTest {
    @Test
    fun positionRoundTripStaysWithinPropertyLimit() {
        val encoded = MockSlotCodec.encodePosition(
            latitude = -89.987654,
            longitude = -179.987654,
            altitude = 12345.6,
            speed = 277.77,
            accuracy = 12.5f,
            bearing = 725.4f,
        )
        assertTrue("Encoded position too long: ${encoded.length}", encoded.length <= MockSlotCodec.MAX_PROPERTY_LENGTH)
        val decoded = MockSlotCodec.decodePosition(encoded)
        assertNotNull(decoded)
        assertEquals(-89.987654, decoded!!.latitude, 1e-6)
        assertEquals(-179.987654, decoded.longitude, 1e-6)
        assertEquals(12345.6, decoded.altitude, 0.2)
        assertEquals(277.77f, decoded.speed, 0.1f)
        assertEquals(12.5f, decoded.accuracy, 0.2f)
        assertEquals(5.4f, decoded.bearing, 0.2f)
    }

    @Test
    fun configRoundTripStaysWithinPropertyLimit() {
        val encoded = MockSlotCodec.encodeConfig(
            mode = SlotMode.MOCK,
            naturalVariationEnabled = true,
            jitter = 5.5f,
            rewriteNetworkSources = true,
            blockWifiSignals = false,
            blockCellSignals = true,
            forgeGnssStatus = true,
            satelliteCount = 32,
            synthesizeSteps = true,
            cadenceStepsPerMinute = 165.5f,
            updateIntervalMillis = 1_500L,
            coordOffsetMode = CoordinateOffsetMode.WGS84_TO_GCJ02,
        )
        assertTrue("Encoded config too long: ${encoded.length}", encoded.length <= MockSlotCodec.MAX_PROPERTY_LENGTH)
        val decoded = MockSlotCodec.decodeConfig(encoded)
        assertNotNull(decoded)
        assertEquals(SlotMode.MOCK, decoded!!.mode)
        assertEquals(true, decoded.naturalVariationEnabled)
        assertEquals(5.5f, decoded.jitter, 0.1f)
        assertEquals(false, decoded.blockWifiSignals)
        assertEquals(32, decoded.satelliteCount)
        assertEquals(165.5f, decoded.cadenceStepsPerMinute, 0.1f)
        assertEquals(1_500L, decoded.updateIntervalMillis)
        assertEquals(CoordinateOffsetMode.WGS84_TO_GCJ02, decoded.coordOffsetMode)

        val clamped = MockSlotCodec.decodeConfig(
            MockSlotCodec.encodeConfig(
                mode = SlotMode.MOCK,
                naturalVariationEnabled = false,
                jitter = 0f,
                rewriteNetworkSources = true,
                blockWifiSignals = true,
                blockCellSignals = true,
                forgeGnssStatus = true,
                satelliteCount = 24,
                synthesizeSteps = false,
                cadenceStepsPerMinute = 100f,
                updateIntervalMillis = 5_000L,
                coordOffsetMode = CoordinateOffsetMode.NONE,
            ),
        )
        assertEquals(2_000L, clamped!!.updateIntervalMillis)
    }

    @Test
    fun motionRoundTripAndMalformedHandling() {
        val encoded = MockSlotCodec.encodeMotion(987654321L, 4215.5f, true)
        assertTrue(encoded.length <= MockSlotCodec.MAX_PROPERTY_LENGTH)
        val decoded = MockSlotCodec.decodeMotion(encoded)
        assertNotNull(decoded)
        assertEquals(987654321L, decoded!!.motionStartElapsedMs)
        assertEquals(4215.5f, decoded.motionBase, 0.1f)
        assertEquals(true, decoded.motionPaused)

        assertNull(MockSlotCodec.decodePosition("bad"))
        assertNull(MockSlotCodec.decodePosition("999,0,0,0,5,0"))
        assertNull(MockSlotCodec.decodeConfig(""))
        assertNull(MockSlotCodec.decodeMotion("1,2"))
    }
}

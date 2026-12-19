package dev.aclaniakea.atlasmock.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun normalizesLeadingPrefixAndWhitespace() {
        assertEquals("1.8.0", UpdateChecker.normalizeVersion(" v1.8.0 "))
        assertEquals("2.0.1", UpdateChecker.normalizeVersion("V2.0.1"))
        assertEquals("1.7.0", UpdateChecker.normalizeVersion("1.7.0"))
    }

    @Test
    fun comparesSemanticVersionsCorrectly() {
        assertTrue(UpdateChecker.compareVersions("v1.8.0", "1.7.0") > 0)
        assertTrue(UpdateChecker.compareVersions("1.10.0", "1.9.9") > 0)
        assertTrue(UpdateChecker.compareVersions("1.7.0", "1.8.0") < 0)
        assertEquals(0, UpdateChecker.compareVersions("v1.8", "1.8.0"))
        assertTrue(UpdateChecker.compareVersions("1.8.0", "1.8.0-beta.1") > 0)
        assertTrue(UpdateChecker.compareVersions("1.8.0-alpha", "1.8.0-beta") < 0)
    }
}

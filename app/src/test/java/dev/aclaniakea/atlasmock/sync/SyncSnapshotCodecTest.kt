package dev.aclaniakea.atlasmock.sync

import dev.aclaniakea.atlasmock.model.AppLanguage
import dev.aclaniakea.atlasmock.model.AppMockMode
import dev.aclaniakea.atlasmock.model.AppMockRule
import dev.aclaniakea.atlasmock.model.MapPoint
import dev.aclaniakea.atlasmock.model.MapStyle
import dev.aclaniakea.atlasmock.model.RouteBehavior
import dev.aclaniakea.atlasmock.model.SavedRoute
import dev.aclaniakea.atlasmock.model.ThemeMode
import dev.aclaniakea.atlasmock.util.CoordinateOffsetMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncSnapshotCodecTest {
    private val sampleSettings = SyncedSettings(
        speed = 2.5,
        altitude = 120.0,
        accuracy = 6f,
        naturalVariationEnabled = true,
        jitter = 2.5f,
        rewriteNetworkSources = true,
        blockWifiSignals = true,
        blockCellSignals = false,
        forgeGnssStatus = true,
        satelliteCount = 28,
        synthesizeSteps = true,
        cadenceStepsPerMinute = 132f,
        routeUpdateIntervalMillis = 600,
        routeBehavior = RouteBehavior.FITNESS,
        coordOffsetMode = CoordinateOffsetMode.WGS84_TO_GCJ02,
        overlayStartCollapsed = false,
        loggingEnabled = false,
        monetEnabled = true,
        themeMode = ThemeMode.DARK,
        mapStyle = MapStyle.SATELLITE,
        language = AppLanguage.CHINESE,
    )

    @Test
    fun roundTripsFullSnapshot() {
        val snapshot = SyncSnapshot(
            appVersion = "1.8.1-beta.2",
            exportedAt = 1_700_000_000_000L,
            deviceName = "PKX110",
            history = listOf(MapPoint(35.6762, 139.6503, "Tokyo", "Japan")),
            routes = listOf(
                SavedRoute(
                    id = 42L,
                    name = "Morning Run",
                    points = listOf(MapPoint(35.0, 139.0, "A"), MapPoint(35.01, 139.01, "B")),
                ),
            ),
            appRules = listOf(
                AppMockRule(
                    packageName = "com.example.map",
                    appLabel = "Map",
                    enabled = true,
                    mode = AppMockMode.ROUTE,
                    routePoints = listOf(MapPoint(34.0, -118.0, "S"), MapPoint(34.01, -118.01, "E")),
                    routeBehavior = RouteBehavior.FITNESS,
                    speedMetersPerSecond = 3.0,
                    routeLoop = true,
                    popupOnOpen = true,
                    coordOffsetMode = CoordinateOffsetMode.GCJ02_TO_WGS84,
                    useCustomParameters = true,
                    altitudeMeters = 55.0,
                    satelliteCount = 20,
                ),
            ),
            settings = sampleSettings,
        )

        val decoded = SyncSnapshotCodec.decode(SyncSnapshotCodec.encode(snapshot))
        assertTrue(decoded.isSuccess)
        val out = decoded.getOrThrow()
        assertEquals(snapshot.appVersion, out.appVersion)
        assertEquals(snapshot.deviceName, out.deviceName)
        assertEquals(1, out.history.size)
        assertEquals("Tokyo", out.history.first().name)
        assertEquals(42L, out.routes.first().id)
        assertEquals(20, out.appRules.first().satelliteCount)
        assertEquals(sampleSettings, out.settings)
    }

    @Test
    fun smartMergePreservesNonOverlappingDataAndPrefersRemoteOnCollision() {
        val local = SyncSnapshot(
            appVersion = "1.8.1",
            exportedAt = 100L,
            deviceName = "Local",
            history = listOf(
                MapPoint(35.0, 139.0, "LocalName"),
                MapPoint(40.0, 116.0, "Beijing"),
            ),
            routes = listOf(
                SavedRoute(1L, "Local Route 1", listOf(MapPoint(1.0, 1.0), MapPoint(2.0, 2.0))),
                SavedRoute(2L, "Local Only", listOf(MapPoint(3.0, 3.0), MapPoint(4.0, 4.0))),
            ),
            appRules = listOf(
                AppMockRule("pkg.shared", "Old", enabled = false, mode = AppMockMode.FIXED),
                AppMockRule("pkg.local", "LocalApp", enabled = true, mode = AppMockMode.BYPASS),
            ),
            settings = sampleSettings.copy(themeMode = ThemeMode.LIGHT),
        )
        val remote = SyncSnapshot(
            appVersion = "1.8.1-beta.2",
            exportedAt = 200L,
            deviceName = "Remote",
            history = listOf(
                MapPoint(35.0, 139.0, "RemoteName"),
                MapPoint(51.5, -0.1, "London"),
            ),
            routes = listOf(
                SavedRoute(1L, "Remote Route 1", listOf(MapPoint(5.0, 5.0), MapPoint(6.0, 6.0))),
            ),
            appRules = listOf(
                AppMockRule("pkg.shared", "New", enabled = true, mode = AppMockMode.ROUTE),
            ),
            settings = sampleSettings.copy(themeMode = ThemeMode.DARK),
        )

        val merged = SyncSnapshotCodec.merge(local, remote)
        assertEquals(3, merged.history.size)
        assertEquals("RemoteName", merged.history.first { it.latitude == 35.0 }.name)
        assertEquals(2, merged.routes.size)
        assertEquals("Remote Route 1", merged.routes.first { it.id == 1L }.name)
        assertEquals(2, merged.appRules.size)
        assertEquals("New", merged.appRules.first { it.packageName == "pkg.shared" }.appLabel)
        assertEquals("LocalApp", merged.appRules.first { it.packageName == "pkg.local" }.appLabel)
        assertEquals(ThemeMode.DARK, merged.settings?.themeMode)
    }
}

package dev.aclaniakea.atlasmock.model

data class MapPoint(
    val latitude: Double,
    val longitude: Double,
    val name: String = "所选位置",
    val address: String = "",
) {
    init {
        require(latitude in -90.0..90.0)
        require(longitude in -180.0..180.0)
    }
}

data class MockProfile(
    val point: MapPoint,
    val altitudeMeters: Double = 80.0,
    val speedMetersPerSecond: Double = 1.4,
    val accuracyMeters: Float = 8f,
    val bearingDegrees: Float = 0f,
    val naturalVariationEnabled: Boolean = true,
    val jitterMeters: Float = 3f,
    val rewriteNetworkSources: Boolean = true,
    val blockWifiSignals: Boolean = true,
    val blockCellSignals: Boolean = true,
    val forgeGnssStatus: Boolean = true,
    val satelliteCount: Int = 24,
    val synthesizeSteps: Boolean = true,
    val cadenceStepsPerMinute: Float = 108f,
    val routeUpdateIntervalMillis: Int = 100,
    val loggingEnabled: Boolean = false,
)

data class SavedRoute(
    val id: Long = System.currentTimeMillis(),
    val name: String,
    val points: List<MapPoint>,
)

enum class SimulationMode { STOPPED, FIXED, ROUTE }

enum class RouteBehavior { GENERAL, FITNESS }

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class MapStyle { STREET, SATELLITE }
enum class AppLanguage { SYSTEM, CHINESE, ENGLISH }

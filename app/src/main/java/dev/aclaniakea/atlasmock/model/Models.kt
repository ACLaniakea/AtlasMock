package dev.aclaniakea.atlasmock.model

import dev.aclaniakea.atlasmock.util.CoordinateOffsetMode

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
    val routeUpdateIntervalMillis: Int = 500,
    val loggingEnabled: Boolean = false,
    val coordOffsetMode: CoordinateOffsetMode = CoordinateOffsetMode.NONE,
)

data class SavedRoute(
    val id: Long = System.currentTimeMillis(),
    val name: String,
    val points: List<MapPoint>,
)

enum class AppMockMode { FIXED, ROUTE, BYPASS }

enum class AppSessionState { IDLE, FIXED, READY, PREPARED, RUNNING, PAUSED, FINISHED, BYPASS }

data class AppRuntimeSnapshot(
    val state: AppSessionState = AppSessionState.IDLE,
    val currentPoint: MapPoint? = null,
    val progress: Float = 0f,
    val speedMetersPerSecond: Double = 0.0,
)

data class AppMockRule(
    val packageName: String,
    val appLabel: String,
    val enabled: Boolean = true,
    val mode: AppMockMode = AppMockMode.FIXED,
    val fixedPoint: MapPoint? = null,
    val routeId: Long? = null,
    val routeName: String = "",
    val routePoints: List<MapPoint> = emptyList(),
    val routeBehavior: RouteBehavior = RouteBehavior.GENERAL,
    val speedMetersPerSecond: Double = 1.4,
    val cadenceStepsPerMinute: Float = 108f,
    val routeLoop: Boolean = false,
    val popupOnOpen: Boolean = (mode == AppMockMode.ROUTE),
    val coordOffsetMode: CoordinateOffsetMode? = null,
    val useCustomParameters: Boolean = false,
    val altitudeMeters: Double? = null,
    val accuracyMeters: Float? = null,
    val naturalVariationEnabled: Boolean? = null,
    val jitterMeters: Float? = null,
    val rewriteNetworkSources: Boolean? = null,
    val blockWifiSignals: Boolean? = null,
    val blockCellSignals: Boolean? = null,
    val forgeGnssStatus: Boolean? = null,
    val satelliteCount: Int? = null,
    val synthesizeSteps: Boolean? = null,
    val routeUpdateIntervalMillis: Int? = null,
) {
    fun resolveProfile(base: MockProfile): MockProfile {
        val targetPoint = when (mode) {
            AppMockMode.FIXED -> fixedPoint ?: base.point
            AppMockMode.ROUTE -> routePoints.firstOrNull() ?: fixedPoint ?: base.point
            AppMockMode.BYPASS -> base.point
        }
        val effectiveSpeed = when (mode) {
            AppMockMode.FIXED -> 0.0
            AppMockMode.ROUTE -> speedMetersPerSecond
            AppMockMode.BYPASS -> 0.0
        }
        val stepsEnabled = if (mode == AppMockMode.ROUTE && routeBehavior == RouteBehavior.FITNESS) {
            if (useCustomParameters) synthesizeSteps ?: base.synthesizeSteps else base.synthesizeSteps
        } else {
            false
        }
        if (!useCustomParameters) {
            return base.copy(
                point = targetPoint,
                speedMetersPerSecond = effectiveSpeed,
                cadenceStepsPerMinute = cadenceStepsPerMinute,
                synthesizeSteps = stepsEnabled,
                coordOffsetMode = coordOffsetMode ?: base.coordOffsetMode,
            )
        }
        return base.copy(
            point = targetPoint,
            altitudeMeters = altitudeMeters ?: base.altitudeMeters,
            speedMetersPerSecond = effectiveSpeed,
            accuracyMeters = accuracyMeters ?: base.accuracyMeters,
            naturalVariationEnabled = naturalVariationEnabled ?: base.naturalVariationEnabled,
            jitterMeters = jitterMeters ?: base.jitterMeters,
            rewriteNetworkSources = rewriteNetworkSources ?: base.rewriteNetworkSources,
            blockWifiSignals = blockWifiSignals ?: base.blockWifiSignals,
            blockCellSignals = blockCellSignals ?: base.blockCellSignals,
            forgeGnssStatus = forgeGnssStatus ?: base.forgeGnssStatus,
            satelliteCount = satelliteCount ?: base.satelliteCount,
            synthesizeSteps = stepsEnabled,
            cadenceStepsPerMinute = cadenceStepsPerMinute,
            routeUpdateIntervalMillis = routeUpdateIntervalMillis ?: base.routeUpdateIntervalMillis,
            coordOffsetMode = coordOffsetMode ?: base.coordOffsetMode,
        )
    }
}

enum class SimulationMode { STOPPED, FIXED, ROUTE }

enum class RouteBehavior { GENERAL, FITNESS }

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class MapStyle { STREET, SATELLITE }
enum class AppLanguage { SYSTEM, CHINESE, ENGLISH }

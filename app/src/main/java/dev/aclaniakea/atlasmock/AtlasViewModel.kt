package dev.aclaniakea.atlasmock

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.aclaniakea.atlasmock.data.LocalRepository
import dev.aclaniakea.atlasmock.environment.LsposedBridge
import dev.aclaniakea.atlasmock.environment.LsposedStatus
import dev.aclaniakea.atlasmock.map.OpenStreetMapSearch
import dev.aclaniakea.atlasmock.map.TerrainElevation
import dev.aclaniakea.atlasmock.model.MapPoint
import dev.aclaniakea.atlasmock.model.MapStyle
import dev.aclaniakea.atlasmock.model.AppLanguage
import dev.aclaniakea.atlasmock.model.MockProfile
import dev.aclaniakea.atlasmock.model.SavedRoute
import dev.aclaniakea.atlasmock.model.SimulationMode
import dev.aclaniakea.atlasmock.model.RouteBehavior
import dev.aclaniakea.atlasmock.model.ThemeMode
import dev.aclaniakea.atlasmock.root.RootBridge
import dev.aclaniakea.atlasmock.service.LocationSimulationService
import dev.aclaniakea.atlasmock.service.SimulationRuntime
import dev.aclaniakea.atlasmock.util.AppLanguageResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

data class AtlasUiState(
    val selectedPoint: MapPoint = MapPoint(34.052235, -118.243683, "洛杉矶"),
    val history: List<MapPoint> = emptyList(),
    val savedRoutes: List<SavedRoute> = emptyList(),
    val routeDraft: List<MapPoint> = emptyList(),
    val searchResults: List<MapPoint> = emptyList(),
    val searching: Boolean = false,
    val rootAvailable: Boolean? = null,
    val lsposedStatus: LsposedStatus = LsposedStatus.CHECKING,
    val openingLsposed: Boolean = false,
    val mode: SimulationMode = SimulationMode.STOPPED,
    val routePaused: Boolean = false,
    val speed: Double = 1.4,
    val altitude: Double = 80.0,
    val accuracy: Float = 8f,
    val naturalVariationEnabled: Boolean = true,
    val jitter: Float = 3f,
    val rewriteNetworkSources: Boolean = true,
    val blockWifiSignals: Boolean = true,
    val blockCellSignals: Boolean = true,
    val forgeGnssStatus: Boolean = true,
    val satelliteCount: Int = 24,
    val synthesizeSteps: Boolean = true,
    val cadenceStepsPerMinute: Float = 108f,
    val routeUpdateIntervalMillis: Int = 100,
    val routeBehavior: RouteBehavior = RouteBehavior.GENERAL,
    val loggingEnabled: Boolean = false,
    val monetEnabled: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val mapStyle: MapStyle = MapStyle.STREET,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val routeLoop: Boolean = false,
    val message: String? = null,
)

class AtlasViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = LocalRepository(application)
    private val preferences = application.getSharedPreferences("atlas_mock_preferences", Application.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(AtlasUiState(
        history = repository.history(),
        savedRoutes = repository.routes(),
        loggingEnabled = preferences.getBoolean("logging", false),
        monetEnabled = preferences.getBoolean("monet_enabled", true),
        themeMode = runCatching {
            ThemeMode.valueOf(preferences.getString("theme_mode", ThemeMode.SYSTEM.name)!!)
        }.getOrDefault(ThemeMode.SYSTEM),
        mapStyle = runCatching {
            MapStyle.valueOf(preferences.getString("map_style", MapStyle.STREET.name)!!)
        }.getOrDefault(MapStyle.STREET),
        language = runCatching {
            AppLanguage.valueOf(preferences.getString("language", AppLanguage.SYSTEM.name)!!)
        }.getOrDefault(AppLanguage.SYSTEM),
    ))
    val state: StateFlow<AtlasUiState> = mutableState.asStateFlow()
    private var environmentRefreshJob: Job? = null

    init {
        refreshEnvironment(restoreSimulation = true)
        viewModelScope.launch {
            SimulationRuntime.mode.collect { mode -> mutableState.update { it.copy(mode = mode) } }
        }
        viewModelScope.launch {
            SimulationRuntime.routePaused.collect { paused -> mutableState.update { it.copy(routePaused = paused) } }
        }
    }

    fun select(point: MapPoint) = mutableState.update { it.copy(selectedPoint = point, searchResults = emptyList()) }
    fun addRoutePoint(point: MapPoint) {
        mutableState.update { it.copy(routeDraft = it.routeDraft + point, selectedPoint = point) }
    }
    fun undoRoutePoint() {
        mutableState.update { it.copy(routeDraft = it.routeDraft.dropLast(1)) }
    }
    fun clearRoute() {
        mutableState.update { it.copy(routeDraft = emptyList()) }
    }
    fun saveLocation(name: String) {
        val current = mutableState.value
        val normalized = name.trim()
        if (normalized.isEmpty()) return
        repository.addHistory(current.selectedPoint.copy(name = normalized))
        mutableState.update { it.copy(history = repository.history(), message = localized("位置已保存", "Location saved")) }
    }
    fun saveRoute(name: String) {
        val current = mutableState.value
        val normalized = name.trim()
        if (normalized.isEmpty() || current.routeDraft.size < 2) return
        repository.saveRoute(SavedRoute(name = normalized, points = current.routeDraft))
        mutableState.update { it.copy(savedRoutes = repository.routes(), message = localized("路线已保存", "Route saved")) }
    }
    fun setSpeed(value: Double) = updateProfileSettings { state ->
        val range = if (state.routeBehavior == RouteBehavior.FITNESS) {
            1000.0 / (20.0 * 60.0)..1000.0 / (2.0 * 60.0)
        } else {
            0.0..(1000.0 / 3.6)
        }
        val speed = value.coerceIn(range.start, range.endInclusive)
        state.copy(
            speed = speed,
            cadenceStepsPerMinute = if (state.routeBehavior == RouteBehavior.FITNESS) cadenceForPace(1000.0 / (speed * 60.0)) else state.cadenceStepsPerMinute,
        )
    }
    fun setAltitude(value: Double) = updateProfileSettings { it.copy(altitude = value) }
    fun setAccuracy(value: Float) = updateProfileSettings { it.copy(accuracy = value) }
    fun setNaturalVariationEnabled(value: Boolean) = updateProfileSettings { it.copy(naturalVariationEnabled = value) }
    fun setJitter(value: Float) = updateProfileSettings { it.copy(jitter = value) }
    fun setRewriteNetworkSources(value: Boolean) = updateProfileSettings { it.copy(rewriteNetworkSources = value) }
    fun setBlockWifiSignals(value: Boolean) = updateProfileSettings { it.copy(blockWifiSignals = value) }
    fun setBlockCellSignals(value: Boolean) = updateProfileSettings { it.copy(blockCellSignals = value) }
    fun setForgeGnssStatus(value: Boolean) = updateProfileSettings { it.copy(forgeGnssStatus = value) }
    fun setSatelliteCount(value: Int) = updateProfileSettings { it.copy(satelliteCount = value.coerceIn(8, 40)) }
    fun setSynthesizeSteps(value: Boolean) = updateProfileSettings { it.copy(synthesizeSteps = value) }
    fun setCadence(value: Float) = updateProfileSettings { it.copy(cadenceStepsPerMinute = value.coerceIn(60f, 240f)) }
    fun setFitnessPace(value: Double) = updateProfileSettings { state ->
        val pace = value.coerceIn(2.0, 20.0)
        state.copy(
            routeBehavior = RouteBehavior.FITNESS,
            speed = 1000.0 / (pace * 60.0),
            cadenceStepsPerMinute = cadenceForPace(pace),
        )
    }
    fun setGeneralPreset(kilometersPerHour: Double) = updateProfileSettings { state ->
        state.copy(routeBehavior = RouteBehavior.GENERAL, speed = (kilometersPerHour / 3.6).coerceIn(0.0, 1000.0 / 3.6))
    }
    fun setRouteUpdateInterval(value: Int) = updateProfileSettings { it.copy(routeUpdateIntervalMillis = value.coerceIn(50, 1_000)) }
    fun setRouteBehavior(value: RouteBehavior) = updateProfileSettings { state ->
        val speed = when (value) {
            RouteBehavior.GENERAL -> state.speed.coerceIn(0.0, 1000.0 / 3.6)
            RouteBehavior.FITNESS -> state.speed.coerceIn(1000.0 / (20.0 * 60.0), 1000.0 / (2.0 * 60.0))
        }
        state.copy(
            routeBehavior = value,
            speed = speed,
            cadenceStepsPerMinute = if (value == RouteBehavior.FITNESS) cadenceForPace(1000.0 / (speed * 60.0)) else state.cadenceStepsPerMinute,
        )
    }
    fun setMonetEnabled(value: Boolean) {
        preferences.edit().putBoolean("monet_enabled", value).apply()
        mutableState.update { it.copy(monetEnabled = value) }
    }
    fun setThemeMode(value: ThemeMode) {
        preferences.edit().putString("theme_mode", value.name).apply()
        mutableState.update { it.copy(themeMode = value) }
    }
    fun setMapStyle(value: MapStyle) {
        preferences.edit().putString("map_style", value.name).apply()
        mutableState.update { it.copy(mapStyle = value) }
    }
    fun setLanguage(value: AppLanguage) {
        preferences.edit().putString("language", value.name).apply()
        mutableState.update { it.copy(language = value) }
    }
    fun setLogging(value: Boolean) {
        preferences.edit().putBoolean("logging", value).apply()
        mutableState.update { it.copy(loggingEnabled = value) }
        viewModelScope.launch { RootBridge.setLogging(value) }
    }
    fun setRouteLoop(value: Boolean) = mutableState.update { it.copy(routeLoop = value) }
    fun refreshEnvironment(restoreSimulation: Boolean = false) {
        if (environmentRefreshJob?.isActive == true) return
        environmentRefreshJob = viewModelScope.launch {
            mutableState.update { it.copy(lsposedStatus = LsposedStatus.CHECKING) }
            val root = RootBridge.isAvailable()
            mutableState.update { it.copy(rootAvailable = root) }
            if (restoreSimulation) {
                val enabled = root && RootBridge.isEnabled()
                SimulationRuntime.mode.value = if (enabled) SimulationMode.FIXED else SimulationMode.STOPPED
            }
            val lsposed = LsposedBridge.status(root)
            mutableState.update { it.copy(lsposedStatus = lsposed) }
        }
    }

    fun openLsposedScope() {
        if (state.value.openingLsposed) return
        viewModelScope.launch {
            mutableState.update { it.copy(openingLsposed = true) }
            try {
                LsposedBridge.openModuleScope(getApplication()).onFailure {
                    mutableState.update { current ->
                        current.copy(message = localized(
                            "无法打开 LSPosed，请确认框架已运行并已授予 Root 权限",
                            "Could not open LSPosed. Check that the framework is running and root access is granted.",
                        ))
                    }
                }
            } finally {
                mutableState.update { it.copy(openingLsposed = false) }
            }
        }
    }

    fun consumeMessage() = mutableState.update { it.copy(message = null) }

    private fun updateProfileSettings(transform: (AtlasUiState) -> AtlasUiState) {
        mutableState.update(transform)
        val current = mutableState.value
        if (current.mode == SimulationMode.ROUTE && current.routePaused) {
            startService(LocationSimulationService.ACTION_ROUTE_PROFILE_UPDATE, current.profile())
        }
    }

    private fun cadenceForPace(paceMinutesPerKilometer: Double): Float =
        (65.0 + 600.0 / paceMinutesPerKilometer).coerceIn(80.0, 220.0).toFloat()

    private fun localized(chinese: String, english: String) =
        AppLanguageResolver.text(getApplication(), chinese, english)

    fun search(query: String) {
        if (query.isBlank()) return
        viewModelScope.launch {
            mutableState.update { it.copy(searching = true, message = null) }
            val result = withContext(Dispatchers.IO) { OpenStreetMapSearch.search(query) }
            mutableState.update {
                result.fold(
                    onSuccess = { points -> it.copy(searching = false, searchResults = points, message = if (points.isEmpty()) localized("没有找到地点", "No places found") else null) },
                    onFailure = { error -> it.copy(searching = false, message = error.message ?: localized("搜索失败", "Search failed")) },
                )
            }
        }
    }

    fun startFixed() {
        val current = mutableState.value
        if (current.rootAvailable != true) {
            mutableState.update { it.copy(message = localized("未获得 Root 权限", "Root access is unavailable")) }
            return
        }
        mutableState.update { it.copy(message = localized("正在获取虚拟位置海拔", "Fetching mock-location elevation")) }
        viewModelScope.launch {
            val profile = current.profileWithTerrainAltitude()
            repository.addHistory(current.selectedPoint)
            startService(LocationSimulationService.ACTION_FIXED, profile)
            mutableState.update {
                it.copy(
                    mode = SimulationMode.FIXED,
                    history = repository.history(),
                    message = if (profile.altitudeMeters == current.altitude) localized("固定位置已启动（使用海拔回退值）", "Fixed location started (using fallback elevation)") else localized("固定位置已启动", "Fixed location started"),
                )
            }
        }
    }

    fun startRoute() {
        val current = mutableState.value
        if (current.rootAvailable != true || current.routeDraft.size < 2) {
            mutableState.update { it.copy(message = if (current.rootAvailable != true) localized("未获得 Root 权限", "Root access is unavailable") else localized("路线至少需要两个点", "A route needs at least two points")) }
            return
        }
        mutableState.update { it.copy(message = localized("正在获取路线地形", "Fetching route terrain")) }
        viewModelScope.launch {
            val altitudes = current.routeAltitudes()
            val route = SavedRoute(name = "路线 ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date())}", points = current.routeDraft)
            repository.saveRoute(route)
            startService(
                LocationSimulationService.ACTION_ROUTE,
                current.profile().copy(altitudeMeters = altitudes.first()),
                current.routeDraft,
                current.routeLoop,
                false,
                altitudes,
            )
            mutableState.update { it.copy(mode = SimulationMode.ROUTE, savedRoutes = repository.routes(), message = localized("路线模拟已启动", "Route simulation started")) }
        }
    }

    fun loadRoute(route: SavedRoute) {
        mutableState.update { it.copy(routeDraft = route.points, selectedPoint = route.points.first()) }
    }

    fun openRouteOverlay() {
        val current = mutableState.value
        if (current.rootAvailable != true) {
            mutableState.update { it.copy(message = localized("Root 不可用", "Root is unavailable")) }
            return
        }
        if (current.mode == SimulationMode.FIXED) {
            mutableState.update { it.copy(message = localized("请先停止固定定位", "Stop fixed location first")) }
            return
        }
        if (current.mode == SimulationMode.ROUTE) {
            getApplication<Application>().startService(
                Intent(getApplication(), LocationSimulationService::class.java)
                    .setAction(LocationSimulationService.ACTION_OVERLAY_SHOW)
            )
            return
        }
        if (current.routeDraft.size < 2) {
            mutableState.update { it.copy(message = localized("请先添加两个路线点", "Add two route points first")) }
            return
        }
        mutableState.update { it.copy(message = "正在获取路线地形") }
        viewModelScope.launch {
            val altitudes = current.routeAltitudes()
            startService(
                LocationSimulationService.ACTION_ROUTE_PREPARE,
                current.profile().copy(altitudeMeters = altitudes.first()),
                current.routeDraft,
                current.routeLoop,
                routeOverlay = true,
                routeAltitudes = altitudes,
            )
            mutableState.update { it.copy(message = localized("悬浮窗已打开", "Route controls opened")) }
        }
    }

    fun deleteRoute(route: SavedRoute) {
        repository.deleteRoute(route.id)
        mutableState.update { it.copy(savedRoutes = repository.routes()) }
    }

    fun renameRoute(route: SavedRoute, name: String) {
        val normalized = name.trim()
        if (normalized.isEmpty()) return
        repository.renameRoute(route.id, normalized)
        mutableState.update { it.copy(savedRoutes = repository.routes()) }
    }

    fun deleteHistory(point: MapPoint) {
        repository.deleteHistory(point)
        mutableState.update { it.copy(history = repository.history()) }
    }

    fun renameHistory(point: MapPoint, name: String) {
        val normalized = name.trim()
        if (normalized.isEmpty()) return
        repository.renameHistory(point, normalized)
        mutableState.update {
            val selected = if (
                it.selectedPoint.latitude == point.latitude && it.selectedPoint.longitude == point.longitude
            ) it.selectedPoint.copy(name = normalized) else it.selectedPoint
            it.copy(history = repository.history(), selectedPoint = selected)
        }
    }

    fun clearHistory() {
        repository.clearHistory()
        mutableState.update { it.copy(history = emptyList()) }
    }

    fun stop() {
        mutableState.update { it.copy(mode = SimulationMode.STOPPED, message = localized("正在恢复真实定位", "Restoring real location")) }
        viewModelScope.launch {
            RootBridge.disable()
            getApplication<Application>().stopService(Intent(getApplication(), LocationSimulationService::class.java))
            mutableState.update { it.copy(message = localized("虚拟定位已停止", "Mock location stopped")) }
        }
    }

    private fun AtlasUiState.profile() = MockProfile(
        point = selectedPoint,
        altitudeMeters = altitude,
        speedMetersPerSecond = speed,
        accuracyMeters = accuracy,
        naturalVariationEnabled = naturalVariationEnabled,
        jitterMeters = jitter,
        rewriteNetworkSources = rewriteNetworkSources,
        blockWifiSignals = blockWifiSignals,
        blockCellSignals = blockCellSignals,
        forgeGnssStatus = forgeGnssStatus,
        satelliteCount = satelliteCount,
        synthesizeSteps = synthesizeSteps && routeBehavior == RouteBehavior.FITNESS,
        cadenceStepsPerMinute = cadenceStepsPerMinute,
        routeUpdateIntervalMillis = routeUpdateIntervalMillis,
        loggingEnabled = loggingEnabled,
    )

    private suspend fun AtlasUiState.profileWithTerrainAltitude(): MockProfile = profile().copy(
        altitudeMeters = withContext(Dispatchers.IO) {
            TerrainElevation.elevations(listOf(selectedPoint)).getOrNull()?.firstOrNull()
        } ?: altitude,
    )

    private suspend fun AtlasUiState.routeAltitudes(): List<Double> = withContext(Dispatchers.IO) {
        TerrainElevation.elevations(routeDraft).getOrNull()
    } ?: List(routeDraft.size) { altitude }

    private fun startService(
        action: String,
        profile: MockProfile,
        route: List<MapPoint> = emptyList(),
        loop: Boolean = false,
        routeOverlay: Boolean = false,
        routeAltitudes: List<Double> = emptyList(),
    ) {
        val intent = Intent(getApplication(), LocationSimulationService::class.java)
            .setAction(action)
            .putExtra(LocationSimulationService.EXTRA_LATITUDE, profile.point.latitude)
            .putExtra(LocationSimulationService.EXTRA_LONGITUDE, profile.point.longitude)
            .putExtra(LocationSimulationService.EXTRA_ALTITUDE, profile.altitudeMeters)
            .putExtra(LocationSimulationService.EXTRA_SPEED, profile.speedMetersPerSecond)
            .putExtra(LocationSimulationService.EXTRA_ACCURACY, profile.accuracyMeters)
            .putExtra(LocationSimulationService.EXTRA_BEARING, profile.bearingDegrees)
            .putExtra(LocationSimulationService.EXTRA_NATURAL_VARIATION, profile.naturalVariationEnabled)
            .putExtra(LocationSimulationService.EXTRA_JITTER, profile.jitterMeters)
            .putExtra(LocationSimulationService.EXTRA_REWRITE_NETWORK, profile.rewriteNetworkSources)
            .putExtra(LocationSimulationService.EXTRA_BLOCK_WIFI, profile.blockWifiSignals)
            .putExtra(LocationSimulationService.EXTRA_BLOCK_CELL, profile.blockCellSignals)
            .putExtra(LocationSimulationService.EXTRA_FORGE_GNSS, profile.forgeGnssStatus)
            .putExtra(LocationSimulationService.EXTRA_SATELLITES, profile.satelliteCount)
            .putExtra(LocationSimulationService.EXTRA_SYNTHESIZE_STEPS, profile.synthesizeSteps)
            .putExtra(LocationSimulationService.EXTRA_CADENCE, profile.cadenceStepsPerMinute)
            .putExtra(LocationSimulationService.EXTRA_ROUTE_UPDATE_INTERVAL, profile.routeUpdateIntervalMillis)
            .putExtra(LocationSimulationService.EXTRA_LOGGING, profile.loggingEnabled)
            .putExtra(LocationSimulationService.EXTRA_LOOP, loop)
            .putExtra(LocationSimulationService.EXTRA_ROUTE_OVERLAY, routeOverlay)
            .putExtra(LocationSimulationService.EXTRA_LATITUDES, route.map { it.latitude }.toDoubleArray())
            .putExtra(LocationSimulationService.EXTRA_LONGITUDES, route.map { it.longitude }.toDoubleArray())
            .putExtra(LocationSimulationService.EXTRA_ROUTE_ALTITUDES, routeAltitudes.toDoubleArray())
        ContextCompat.startForegroundService(getApplication(), intent)
    }
}

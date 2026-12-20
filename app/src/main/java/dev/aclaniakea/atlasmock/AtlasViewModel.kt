package dev.aclaniakea.atlasmock

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.aclaniakea.atlasmock.data.LocalRepository
import dev.aclaniakea.atlasmock.environment.LsposedBridge
import dev.aclaniakea.atlasmock.environment.LsposedStatus
import dev.aclaniakea.atlasmock.map.OpenStreetMapSearch
import dev.aclaniakea.atlasmock.map.TerrainElevation
import dev.aclaniakea.atlasmock.model.AppLanguage
import dev.aclaniakea.atlasmock.model.AppMockMode
import dev.aclaniakea.atlasmock.model.AppMockRule
import dev.aclaniakea.atlasmock.model.AppRuntimeSnapshot
import dev.aclaniakea.atlasmock.model.MapPoint
import dev.aclaniakea.atlasmock.model.MapStyle
import dev.aclaniakea.atlasmock.model.MockProfile
import dev.aclaniakea.atlasmock.model.RouteBehavior
import dev.aclaniakea.atlasmock.model.SavedRoute
import dev.aclaniakea.atlasmock.model.SimulationMode
import dev.aclaniakea.atlasmock.model.ThemeMode
import dev.aclaniakea.atlasmock.root.RootBridge
import dev.aclaniakea.atlasmock.route.GpxCodec
import dev.aclaniakea.atlasmock.security.BiometricAuthHelper
import dev.aclaniakea.atlasmock.security.LocalCryptoVault
import dev.aclaniakea.atlasmock.security.SecurityPreferences
import dev.aclaniakea.atlasmock.security.SyncCryptoException
import dev.aclaniakea.atlasmock.service.LocationSimulationService
import dev.aclaniakea.atlasmock.service.SimulationRuntime
import dev.aclaniakea.atlasmock.sync.RemotePreview
import dev.aclaniakea.atlasmock.sync.RestoreMode
import dev.aclaniakea.atlasmock.sync.SyncSnapshot
import dev.aclaniakea.atlasmock.sync.SyncSnapshotCodec
import dev.aclaniakea.atlasmock.sync.SyncedSettings
import dev.aclaniakea.atlasmock.sync.WebDavConfig
import dev.aclaniakea.atlasmock.sync.WebDavConfigStore
import dev.aclaniakea.atlasmock.sync.WebDavSyncManager
import dev.aclaniakea.atlasmock.util.AppLanguageResolver
import dev.aclaniakea.atlasmock.util.CoordinateOffsetMode
import dev.aclaniakea.atlasmock.util.UpdateCheckState
import dev.aclaniakea.atlasmock.util.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val icon: Drawable?,
)

sealed interface WebDavSyncStatus {
    data object Idle : WebDavSyncStatus
    data class Busy(val label: String) : WebDavSyncStatus
    data class Success(val detail: String) : WebDavSyncStatus
    data class Error(val detail: String) : WebDavSyncStatus
}

data class SecurityUiState(
    val localEncryptionEnabled: Boolean = true,
    val dataEncryptedOnDisk: Boolean = false,
    val keystoreAvailable: Boolean = true,
    val biometricAvailable: Boolean = false,
    val biometricLockEnabled: Boolean = false,
    val lockTimeoutSeconds: Int = 60,
    val blockScreenshots: Boolean = false,
    val isLocked: Boolean = false,
)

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
    val ignoringBatteryOptimizations: Boolean = false,
    val overlayPermissionGranted: Boolean = false,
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
    val routeUpdateIntervalMillis: Int = 500,
    val routeBehavior: RouteBehavior = RouteBehavior.GENERAL,
    val coordOffsetMode: CoordinateOffsetMode = CoordinateOffsetMode.NONE,
    val overlayStartCollapsed: Boolean = true,
    val loggingEnabled: Boolean = false,
    val monetEnabled: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val mapStyle: MapStyle = MapStyle.STREET,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val routeLoop: Boolean = false,
    val appRules: List<AppMockRule> = emptyList(),
    val activeAppStates: Map<String, AppRuntimeSnapshot> = emptyMap(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val loadingApps: Boolean = false,
    val pickingForPackage: String? = null,
    val updateState: UpdateCheckState = UpdateCheckState.Idle,
    val webDavConfig: WebDavConfig = WebDavConfig(),
    val webDavStatus: WebDavSyncStatus = WebDavSyncStatus.Idle,
    val pendingRemotePreview: RemotePreview? = null,
    val security: SecurityUiState = SecurityUiState(),
    val message: String? = null,
)

class AtlasViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = LocalRepository(application)
    private val securityPreferences = SecurityPreferences(application)
    private val webDavStore = WebDavConfigStore(application)
    private val preferences = application.getSharedPreferences("atlas_mock_preferences", Application.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(
        AtlasUiState(
            history = repository.history(),
            savedRoutes = repository.routes(),
            appRules = repository.appRules(),
            speed = preferences.getFloat("speed", 1.4f).toDouble(),
            altitude = preferences.getFloat("altitude", 80f).toDouble(),
            accuracy = preferences.getFloat("accuracy", 8f),
            naturalVariationEnabled = preferences.getBoolean("natural_variation", true),
            jitter = preferences.getFloat("jitter", 3f),
            rewriteNetworkSources = preferences.getBoolean("rewrite_network", true),
            blockWifiSignals = preferences.getBoolean("block_wifi", true),
            blockCellSignals = preferences.getBoolean("block_cell", true),
            forgeGnssStatus = preferences.getBoolean("forge_gnss", true),
            satelliteCount = preferences.getInt("satellites", 24).coerceIn(8, 40),
            synthesizeSteps = preferences.getBoolean("synthesize_steps", true),
            cadenceStepsPerMinute = preferences.getFloat("cadence", 108f).coerceIn(1f, 300f),
            routeUpdateIntervalMillis = preferences.getInt("route_update_interval", 500).coerceIn(200, 2_000),
            routeBehavior = runCatching {
                RouteBehavior.valueOf(preferences.getString("route_behavior", RouteBehavior.GENERAL.name)!!)
            }.getOrDefault(RouteBehavior.GENERAL),
            coordOffsetMode = runCatching {
                CoordinateOffsetMode.valueOf(preferences.getString("coord_offset_mode", CoordinateOffsetMode.NONE.name)!!)
            }.getOrDefault(CoordinateOffsetMode.NONE),
            overlayStartCollapsed = preferences.getBoolean("overlay_start_collapsed", true),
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
            webDavConfig = webDavStore.load(),
            security = SecurityUiState(
                localEncryptionEnabled = securityPreferences.localEncryptionEnabled,
                dataEncryptedOnDisk = repository.isDataEncryptedOnDisk(),
                keystoreAvailable = LocalCryptoVault.isKeystoreAvailable(),
                biometricAvailable = BiometricAuthHelper.canAuthenticate(application),
                biometricLockEnabled = securityPreferences.biometricLockEnabled,
                lockTimeoutSeconds = securityPreferences.lockTimeoutSeconds,
                blockScreenshots = securityPreferences.blockScreenshots,
                isLocked = securityPreferences.biometricLockEnabled && BiometricAuthHelper.canAuthenticate(application),
            ),
        ),
    )
    val state: StateFlow<AtlasUiState> = mutableState.asStateFlow()
    private var environmentRefreshJob: Job? = null
    private var autoUploadJob: Job? = null
    private var suppressAutoUpload = false
    private var initialAppRulesSynced = false

    init {
        refreshEnvironment(restoreSimulation = true)
        if (securityPreferences.localEncryptionEnabled) {
            viewModelScope.launch {
                val encrypted = withContext(Dispatchers.IO) {
                    repository.rewriteStorageEncryption(true)
                }
                mutableState.update { it.copy(security = it.security.copy(dataEncryptedOnDisk = encrypted)) }
            }
        }
        viewModelScope.launch {
            SimulationRuntime.mode.collect { mode -> mutableState.update { it.copy(mode = mode) } }
        }
        viewModelScope.launch {
            SimulationRuntime.routePaused.collect { paused -> mutableState.update { it.copy(routePaused = paused) } }
        }
        viewModelScope.launch {
            SimulationRuntime.activeAppStates.collect { appStates ->
                mutableState.update { it.copy(activeAppStates = appStates) }
            }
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
        scheduleAutoUpload()
    }

    fun saveRoute(name: String) {
        val current = mutableState.value
        val normalized = name.trim()
        if (normalized.isEmpty() || current.routeDraft.size < 2) return
        repository.saveRoute(SavedRoute(name = normalized, points = current.routeDraft))
        mutableState.update { it.copy(savedRoutes = repository.routes(), message = localized("路线已保存", "Route saved")) }
        scheduleAutoUpload()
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
            cadenceStepsPerMinute = if (state.routeBehavior == RouteBehavior.FITNESS) {
                cadenceForPace(1000.0 / (speed * 60.0))
            } else {
                state.cadenceStepsPerMinute
            },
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
    fun setCoordOffsetMode(value: CoordinateOffsetMode) = updateProfileSettings { it.copy(coordOffsetMode = value) }

    fun setOverlayStartCollapsed(value: Boolean) {
        preferences.edit().putBoolean("overlay_start_collapsed", value).apply()
        mutableState.update { it.copy(overlayStartCollapsed = value) }
        scheduleAutoUpload()
    }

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

    fun setRouteUpdateInterval(value: Int) = updateProfileSettings { it.copy(routeUpdateIntervalMillis = value.coerceIn(200, 2_000)) }

    fun setRouteBehavior(value: RouteBehavior) = updateProfileSettings { state ->
        val speed = when (value) {
            RouteBehavior.GENERAL -> state.speed.coerceIn(0.0, 1000.0 / 3.6)
            RouteBehavior.FITNESS -> state.speed.coerceIn(1000.0 / (20.0 * 60.0), 1000.0 / (2.0 * 60.0))
        }
        state.copy(
            routeBehavior = value,
            speed = speed,
            cadenceStepsPerMinute = if (value == RouteBehavior.FITNESS) {
                cadenceForPace(1000.0 / (speed * 60.0))
            } else {
                state.cadenceStepsPerMinute
            },
        )
    }

    fun setMonetEnabled(value: Boolean) {
        preferences.edit().putBoolean("monet_enabled", value).apply()
        mutableState.update { it.copy(monetEnabled = value) }
        scheduleAutoUpload()
    }

    fun setThemeMode(value: ThemeMode) {
        preferences.edit().putString("theme_mode", value.name).apply()
        mutableState.update { it.copy(themeMode = value) }
        scheduleAutoUpload()
    }

    fun setMapStyle(value: MapStyle) {
        preferences.edit().putString("map_style", value.name).apply()
        mutableState.update { it.copy(mapStyle = value) }
        scheduleAutoUpload()
    }

    fun setLanguage(value: AppLanguage) {
        preferences.edit().putString("language", value.name).apply()
        mutableState.update { it.copy(language = value) }
        scheduleAutoUpload()
    }

    fun setLogging(value: Boolean) {
        preferences.edit().putBoolean("logging", value).apply()
        mutableState.update { it.copy(loggingEnabled = value) }
        viewModelScope.launch { RootBridge.setLogging(value) }
        scheduleAutoUpload()
    }

    fun setRouteLoop(value: Boolean) = mutableState.update { it.copy(routeLoop = value) }

    fun refreshEnvironment(restoreSimulation: Boolean = false) {
        val context = getApplication<Application>()
        val ignoringBattery = runCatching {
            context.getSystemService(PowerManager::class.java)
                ?.isIgnoringBatteryOptimizations(context.packageName) == true
        }.getOrDefault(false)
        val overlayGranted = runCatching { AndroidSettings.canDrawOverlays(context) }.getOrDefault(false)
        mutableState.update {
            it.copy(
                ignoringBatteryOptimizations = ignoringBattery,
                overlayPermissionGranted = overlayGranted,
                security = it.security.copy(
                    biometricAvailable = BiometricAuthHelper.canAuthenticate(context),
                    dataEncryptedOnDisk = repository.isDataEncryptedOnDisk(),
                ),
            )
        }
        if (environmentRefreshJob?.isActive == true) return
        environmentRefreshJob = viewModelScope.launch {
            mutableState.update { it.copy(lsposedStatus = LsposedStatus.CHECKING) }
            val root = RootBridge.isAvailable()
            mutableState.update { it.copy(rootAvailable = root) }
            if (restoreSimulation) {
                val enabled = root && RootBridge.isEnabled()
                SimulationRuntime.mode.value = if (enabled) SimulationMode.FIXED else SimulationMode.STOPPED
            }
            if (root && !initialAppRulesSynced && repository.appRules().any { it.enabled }) {
                initialAppRulesSynced = true
                sendServiceAction(LocationSimulationService.ACTION_SYNC_APP_RULES)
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
                        current.copy(
                            message = localized(
                                "无法打开 LSPosed，请确认框架已运行并已授予 Root 权限",
                                "Could not open LSPosed. Check that the framework is running and root access is granted.",
                            ),
                        )
                    }
                }
            } finally {
                mutableState.update { it.copy(openingLsposed = false) }
            }
        }
    }

    // ==================== PER-APP RULES ====================

    fun loadInstalledApps(includeSystem: Boolean = false) {
        viewModelScope.launch {
            mutableState.update { it.copy(loadingApps = true) }
            val apps = withContext(Dispatchers.IO) {
                val context = getApplication<Application>()
                val pm = context.packageManager
                pm.getInstalledApplications(0)
                    .asSequence()
                    .filter { it.packageName != context.packageName }
                    .filter { app ->
                        val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                            (app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                        includeSystem || !isSystem
                    }
                    .map { app ->
                        val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                            (app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                        InstalledAppInfo(
                            packageName = app.packageName,
                            label = runCatching { pm.getApplicationLabel(app).toString() }.getOrDefault(app.packageName),
                            isSystem = isSystem,
                            icon = runCatching { pm.getApplicationIcon(app) }.getOrNull(),
                        )
                    }
                    .sortedBy { it.label.lowercase() }
                    .toList()
            }
            mutableState.update { it.copy(installedApps = apps, loadingApps = false) }
        }
    }

    fun saveAppRule(rule: AppMockRule) {
        repository.saveAppRule(rule)
        mutableState.update {
            it.copy(
                appRules = repository.appRules(),
                message = localized("已保存 ${rule.appLabel} 的规则", "Saved rule for ${rule.appLabel}"),
            )
        }
        syncAppRulesIfRoot()
        scheduleAutoUpload()
    }

    fun toggleAppRule(packageName: String, enabled: Boolean) {
        val rule = repository.appRule(packageName) ?: return
        repository.saveAppRule(rule.copy(enabled = enabled))
        mutableState.update { it.copy(appRules = repository.appRules()) }
        syncAppRulesIfRoot()
        scheduleAutoUpload()
    }

    fun deleteAppRule(packageName: String) {
        repository.deleteAppRule(packageName)
        mutableState.update {
            it.copy(
                appRules = repository.appRules(),
                message = localized("已删除应用规则", "App rule deleted"),
            )
        }
        syncAppRulesIfRoot()
        scheduleAutoUpload()
    }

    fun openAppOverlay(packageName: String) {
        if (state.value.rootAvailable != true) {
            mutableState.update { it.copy(message = localized("Root 不可用", "Root is unavailable")) }
            return
        }
        val intent = Intent(getApplication(), LocationSimulationService::class.java)
            .setAction(LocationSimulationService.ACTION_APP_OVERLAY_SHOW)
            .putExtra(LocationSimulationService.EXTRA_PACKAGE_NAME, packageName)
        ContextCompat.startForegroundService(getApplication(), intent)
    }

    fun stopAppRuleSession(packageName: String) {
        val intent = Intent(getApplication(), LocationSimulationService::class.java)
            .setAction(LocationSimulationService.ACTION_APP_STOP)
            .putExtra(LocationSimulationService.EXTRA_PACKAGE_NAME, packageName)
        runCatching { ContextCompat.startForegroundService(getApplication(), intent) }
    }

    fun stopAllAppRules() {
        val updated = repository.appRules().map { it.copy(enabled = false) }
        updated.forEach(repository::saveAppRule)
        mutableState.update {
            it.copy(
                appRules = repository.appRules(),
                message = localized("已停用全部应用规则", "All app rules disabled"),
            )
        }
        sendServiceAction(LocationSimulationService.ACTION_STOP_ALL_APPS)
    }

    fun startPickingLocationForApp(packageName: String) {
        val existing = repository.appRule(packageName)
        mutableState.update {
            it.copy(
                pickingForPackage = packageName,
                selectedPoint = existing?.fixedPoint ?: it.selectedPoint,
            )
        }
    }

    fun cancelPickingForApp() {
        mutableState.update { it.copy(pickingForPackage = null) }
    }

    fun confirmPickedLocationForApp() {
        val pkg = mutableState.value.pickingForPackage ?: return
        val point = mutableState.value.selectedPoint
        val existing = repository.appRule(pkg)
        val rule = existing?.copy(
            fixedPoint = point,
            mode = if (existing.mode == AppMockMode.BYPASS) AppMockMode.FIXED else existing.mode,
            enabled = true,
        ) ?: AppMockRule(
            packageName = pkg,
            appLabel = pkg,
            enabled = true,
            mode = AppMockMode.FIXED,
            fixedPoint = point,
            popupOnOpen = false,
        )
        repository.saveAppRule(rule)
        mutableState.update {
            it.copy(
                appRules = repository.appRules(),
                pickingForPackage = null,
                message = localized("已更新 ${rule.appLabel} 的固定位置", "Updated fixed location for ${rule.appLabel}"),
            )
        }
        syncAppRulesIfRoot()
        scheduleAutoUpload()
    }

    private fun syncAppRulesIfRoot() {
        if (state.value.rootAvailable == true) {
            sendServiceAction(LocationSimulationService.ACTION_SYNC_APP_RULES)
        }
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(getApplication(), LocationSimulationService::class.java).setAction(action)
        runCatching { ContextCompat.startForegroundService(getApplication(), intent) }
            .onFailure { runCatching { getApplication<Application>().startService(intent) } }
    }

    // ==================== GPX IMPORT / EXPORT ====================

    fun importGpx(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                getApplication<Application>().contentResolver.openInputStream(uri)?.use { stream ->
                    GpxCodec.parse(stream)
                } ?: Result.failure(IllegalStateException("Unable to read GPX file"))
            }
            result.fold(
                onSuccess = { points ->
                    if (points.size < 2) {
                        mutableState.update {
                            it.copy(message = localized("GPX 至少需要 2 个有效坐标点", "GPX needs at least 2 valid points"))
                        }
                    } else {
                        val route = SavedRoute(
                            name = "GPX ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date())}",
                            points = points,
                        )
                        repository.saveRoute(route)
                        mutableState.update {
                            it.copy(
                                routeDraft = points,
                                selectedPoint = points.first(),
                                savedRoutes = repository.routes(),
                                message = localized("已导入 ${points.size} 个 GPX 路线点", "Imported ${points.size} GPX points"),
                            )
                        }
                        scheduleAutoUpload()
                    }
                },
                onFailure = { error ->
                    mutableState.update {
                        it.copy(message = localized("GPX 导入失败：${error.message}", "GPX import failed: ${error.message}"))
                    }
                },
            )
        }
    }

    fun exportRouteGpx(uri: Uri, route: SavedRoute) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val xml = GpxCodec.export(route)
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(xml.toByteArray(Charsets.UTF_8))
                    } ?: error("Unable to open output stream")
                }
            }
            mutableState.update {
                it.copy(
                    message = if (result.isSuccess) {
                        localized("GPX 导出成功", "GPX exported")
                    } else {
                        localized("GPX 导出失败：${result.exceptionOrNull()?.message}", "GPX export failed: ${result.exceptionOrNull()?.message}")
                    },
                )
            }
        }
    }

    fun consumeMessage() = mutableState.update { it.copy(message = null) }

    fun checkForUpdates() {
        if (mutableState.value.updateState is UpdateCheckState.Checking) return
        val currentVersion = BuildConfig.VERSION_NAME
        mutableState.update { it.copy(updateState = UpdateCheckState.Checking) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { UpdateChecker.checkLatest(currentVersion) }
            result.fold(
                onSuccess = { (hasUpdate, release) ->
                    mutableState.update {
                        if (hasUpdate && release != null) {
                            it.copy(updateState = UpdateCheckState.UpdateAvailable(currentVersion, release))
                        } else {
                            it.copy(
                                updateState = UpdateCheckState.UpToDate(currentVersion, release?.tagName),
                                message = localized("当前已是最新版本", "Already up to date"),
                            )
                        }
                    }
                },
                onFailure = { error ->
                    val detail = error.message ?: localized("网络错误", "Network error")
                    mutableState.update {
                        it.copy(
                            updateState = UpdateCheckState.Error(detail),
                            message = localized("检查更新失败：$detail", "Update check failed: $detail"),
                        )
                    }
                },
            )
        }
    }

    fun dismissUpdateState() = mutableState.update { it.copy(updateState = UpdateCheckState.Idle) }

    // ==================== WEBDAV CLOUD SYNC ====================

    fun saveWebDavConfig(config: WebDavConfig) {
        webDavStore.save(config)
        mutableState.update { it.copy(webDavConfig = config) }
    }

    fun testWebDavConnection(config: WebDavConfig) {
        if (mutableState.value.webDavStatus is WebDavSyncStatus.Busy) return
        saveWebDavConfig(config)
        mutableState.update {
            it.copy(webDavStatus = WebDavSyncStatus.Busy(localized("正在测试连接…", "Testing connection…")))
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { WebDavSyncManager.testConnection(config) }
            result.fold(
                onSuccess = { hasBackup ->
                    val detail = if (hasBackup) {
                        localized("连接成功，已检测到云端备份", "Connected; existing backup found")
                    } else {
                        localized("连接成功，目录已就绪（暂无备份）", "Connected; remote folder ready (no backup yet)")
                    }
                    mutableState.update { it.copy(webDavStatus = WebDavSyncStatus.Success(detail), message = detail) }
                },
                onFailure = { error ->
                    val detail = error.message ?: localized("连接失败", "Connection failed")
                    mutableState.update {
                        it.copy(
                            webDavStatus = WebDavSyncStatus.Error(detail),
                            message = localized("WebDAV 连接失败：$detail", "WebDAV connection failed: $detail"),
                        )
                    }
                },
            )
        }
    }

    fun uploadToWebDav(config: WebDavConfig) {
        if (mutableState.value.webDavStatus is WebDavSyncStatus.Busy) return
        saveWebDavConfig(config)
        performUpload(config, silent = false)
    }

    private fun performUpload(config: WebDavConfig, silent: Boolean) {
        val snapshot = buildLocalSnapshot(mutableState.value)
        mutableState.update {
            it.copy(webDavStatus = WebDavSyncStatus.Busy(localized("正在上传备份…", "Uploading backup…")))
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { WebDavSyncManager.upload(config, snapshot) }
            result.fold(
                onSuccess = { encrypted ->
                    val now = System.currentTimeMillis()
                    val summary = localized(
                        "已上传 ${snapshot.history.size} 点 / ${snapshot.routes.size} 路线 / ${snapshot.appRules.size} 规则" +
                            if (encrypted) "（E2EE）" else "",
                        "Uploaded ${snapshot.history.size} pts / ${snapshot.routes.size} routes / ${snapshot.appRules.size} rules" +
                            if (encrypted) " (E2EE)" else "",
                    )
                    webDavStore.updateLastSync(now, summary)
                    mutableState.update { current ->
                        current.copy(
                            webDavConfig = current.webDavConfig.copy(lastSyncAt = now, lastSyncSummary = summary),
                            webDavStatus = WebDavSyncStatus.Success(summary),
                            message = if (silent) current.message else summary,
                        )
                    }
                },
                onFailure = { error ->
                    val detail = error.message ?: localized("上传失败", "Upload failed")
                    mutableState.update { current ->
                        current.copy(
                            webDavStatus = WebDavSyncStatus.Error(detail),
                            message = if (silent) current.message else localized("上传失败：$detail", "Upload failed: $detail"),
                        )
                    }
                },
            )
        }
    }

    fun fetchWebDavBackup(config: WebDavConfig) {
        if (mutableState.value.webDavStatus is WebDavSyncStatus.Busy) return
        saveWebDavConfig(config)
        mutableState.update {
            it.copy(webDavStatus = WebDavSyncStatus.Busy(localized("正在拉取云端备份…", "Fetching cloud backup…")))
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { WebDavSyncManager.fetchRemote(config) }
            result.fold(
                onSuccess = { preview ->
                    mutableState.update {
                        it.copy(
                            pendingRemotePreview = preview,
                            webDavStatus = WebDavSyncStatus.Idle,
                        )
                    }
                },
                onFailure = { error ->
                    val detail = when (error) {
                        is SyncCryptoException.MissingPassphrase ->
                            localized("云端备份已加密，请先填写同步密钥", "Cloud backup is encrypted; enter sync passphrase first")
                        is SyncCryptoException.WrongPassphrase ->
                            localized("同步密钥错误或备份文件已损坏", "Wrong sync passphrase or corrupted backup")
                        else -> error.message ?: localized("拉取失败", "Fetch failed")
                    }
                    mutableState.update {
                        it.copy(
                            webDavStatus = WebDavSyncStatus.Error(detail),
                            message = localized("恢复失败：$detail", "Restore failed: $detail"),
                        )
                    }
                },
            )
        }
    }

    fun applyRemoteBackup(mode: RestoreMode) {
        val preview = mutableState.value.pendingRemotePreview ?: return
        val local = buildLocalSnapshot(mutableState.value)
        val target = when (mode) {
            RestoreMode.MERGE -> SyncSnapshotCodec.merge(local, preview.snapshot)
            RestoreMode.OVERWRITE -> preview.snapshot
        }
        suppressAutoUpload = true
        try {
            repository.replaceAll(target.history, target.routes, target.appRules)
            target.settings?.let(::persistSyncedSettings)
            val now = System.currentTimeMillis()
            val summary = localized(
                if (mode == RestoreMode.MERGE) {
                    "已合并恢复 ${target.history.size} 点 / ${target.routes.size} 路线 / ${target.appRules.size} 规则"
                } else {
                    "已覆盖恢复 ${target.history.size} 点 / ${target.routes.size} 路线 / ${target.appRules.size} 规则"
                },
                if (mode == RestoreMode.MERGE) {
                    "Merged ${target.history.size} pts / ${target.routes.size} routes / ${target.appRules.size} rules"
                } else {
                    "Restored ${target.history.size} pts / ${target.routes.size} routes / ${target.appRules.size} rules"
                },
            )
            webDavStore.updateLastSync(now, summary)
            mutableState.update { current ->
                val s = target.settings
                current.copy(
                    history = repository.history(),
                    savedRoutes = repository.routes(),
                    appRules = repository.appRules(),
                    speed = s?.speed ?: current.speed,
                    altitude = s?.altitude ?: current.altitude,
                    accuracy = s?.accuracy ?: current.accuracy,
                    naturalVariationEnabled = s?.naturalVariationEnabled ?: current.naturalVariationEnabled,
                    jitter = s?.jitter ?: current.jitter,
                    rewriteNetworkSources = s?.rewriteNetworkSources ?: current.rewriteNetworkSources,
                    blockWifiSignals = s?.blockWifiSignals ?: current.blockWifiSignals,
                    blockCellSignals = s?.blockCellSignals ?: current.blockCellSignals,
                    forgeGnssStatus = s?.forgeGnssStatus ?: current.forgeGnssStatus,
                    satelliteCount = s?.satelliteCount ?: current.satelliteCount,
                    synthesizeSteps = s?.synthesizeSteps ?: current.synthesizeSteps,
                    cadenceStepsPerMinute = s?.cadenceStepsPerMinute ?: current.cadenceStepsPerMinute,
                    routeUpdateIntervalMillis = s?.routeUpdateIntervalMillis ?: current.routeUpdateIntervalMillis,
                    routeBehavior = s?.routeBehavior ?: current.routeBehavior,
                    coordOffsetMode = s?.coordOffsetMode ?: current.coordOffsetMode,
                    overlayStartCollapsed = s?.overlayStartCollapsed ?: current.overlayStartCollapsed,
                    loggingEnabled = s?.loggingEnabled ?: current.loggingEnabled,
                    monetEnabled = s?.monetEnabled ?: current.monetEnabled,
                    themeMode = s?.themeMode ?: current.themeMode,
                    mapStyle = s?.mapStyle ?: current.mapStyle,
                    language = s?.language ?: current.language,
                    pendingRemotePreview = null,
                    webDavConfig = current.webDavConfig.copy(lastSyncAt = now, lastSyncSummary = summary),
                    webDavStatus = WebDavSyncStatus.Success(summary),
                    security = current.security.copy(dataEncryptedOnDisk = repository.isDataEncryptedOnDisk()),
                    message = summary,
                )
            }
            syncAppRulesIfRoot()
        } finally {
            suppressAutoUpload = false
        }
    }

    fun dismissRemotePreview() = mutableState.update { it.copy(pendingRemotePreview = null) }

    private fun scheduleAutoUpload() {
        if (suppressAutoUpload) return
        val config = mutableState.value.webDavConfig
        if (!config.autoUpload || !config.isConfigured) return
        autoUploadJob?.cancel()
        autoUploadJob = viewModelScope.launch {
            delay(5_000L)
            val latest = mutableState.value.webDavConfig
            if (latest.autoUpload && latest.isConfigured && mutableState.value.webDavStatus !is WebDavSyncStatus.Busy) {
                performUpload(latest, silent = true)
            }
        }
    }

    private fun buildLocalSnapshot(state: AtlasUiState): SyncSnapshot = SyncSnapshot(
        schemaVersion = SyncSnapshot.SCHEMA_VERSION,
        appVersion = BuildConfig.VERSION_NAME,
        exportedAt = System.currentTimeMillis(),
        deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
        history = repository.history(),
        routes = repository.routes(),
        appRules = repository.appRules(),
        settings = SyncedSettings(
            speed = state.speed,
            altitude = state.altitude,
            accuracy = state.accuracy,
            naturalVariationEnabled = state.naturalVariationEnabled,
            jitter = state.jitter,
            rewriteNetworkSources = state.rewriteNetworkSources,
            blockWifiSignals = state.blockWifiSignals,
            blockCellSignals = state.blockCellSignals,
            forgeGnssStatus = state.forgeGnssStatus,
            satelliteCount = state.satelliteCount,
            synthesizeSteps = state.synthesizeSteps,
            cadenceStepsPerMinute = state.cadenceStepsPerMinute,
            routeUpdateIntervalMillis = state.routeUpdateIntervalMillis,
            routeBehavior = state.routeBehavior,
            coordOffsetMode = state.coordOffsetMode,
            overlayStartCollapsed = state.overlayStartCollapsed,
            loggingEnabled = state.loggingEnabled,
            monetEnabled = state.monetEnabled,
            themeMode = state.themeMode,
            mapStyle = state.mapStyle,
            language = state.language,
        ),
    )

    private fun persistSyncedSettings(s: SyncedSettings) {
        preferences.edit()
            .putFloat("speed", s.speed.toFloat())
            .putFloat("altitude", s.altitude.toFloat())
            .putFloat("accuracy", s.accuracy)
            .putBoolean("natural_variation", s.naturalVariationEnabled)
            .putFloat("jitter", s.jitter)
            .putBoolean("rewrite_network", s.rewriteNetworkSources)
            .putBoolean("block_wifi", s.blockWifiSignals)
            .putBoolean("block_cell", s.blockCellSignals)
            .putBoolean("forge_gnss", s.forgeGnssStatus)
            .putInt("satellites", s.satelliteCount)
            .putBoolean("synthesize_steps", s.synthesizeSteps)
            .putFloat("cadence", s.cadenceStepsPerMinute)
            .putInt("route_update_interval", s.routeUpdateIntervalMillis)
            .putString("route_behavior", s.routeBehavior.name)
            .putString("coord_offset_mode", s.coordOffsetMode.name)
            .putBoolean("overlay_start_collapsed", s.overlayStartCollapsed)
            .putBoolean("logging", s.loggingEnabled)
            .putBoolean("monet_enabled", s.monetEnabled)
            .putString("theme_mode", s.themeMode.name)
            .putString("map_style", s.mapStyle.name)
            .putString("language", s.language.name)
            .apply()
    }

    // ==================== LOCAL SECURITY & BIOMETRIC LOCK ====================

    fun setLocalEncryptionEnabled(enabled: Boolean) {
        securityPreferences.localEncryptionEnabled = enabled
        mutableState.update { it.copy(security = it.security.copy(localEncryptionEnabled = enabled)) }
        viewModelScope.launch {
            val encrypted = withContext(Dispatchers.IO) {
                repository.rewriteStorageEncryption(enabled)
            }
            mutableState.update {
                it.copy(
                    security = it.security.copy(dataEncryptedOnDisk = encrypted),
                    message = if (enabled) {
                        localized("已启用本机 AES-256 加密存储", "Local AES-256 encryption enabled")
                    } else {
                        localized("已切换为明文存储", "Switched to plaintext local storage")
                    },
                )
            }
        }
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        securityPreferences.biometricLockEnabled = enabled
        mutableState.update {
            it.copy(
                security = it.security.copy(
                    biometricLockEnabled = enabled,
                    isLocked = if (!enabled) false else it.security.isLocked,
                ),
                message = if (enabled) {
                    localized("已启用生物识别应用锁", "Biometric app lock enabled")
                } else {
                    localized("已关闭生物识别应用锁", "Biometric app lock disabled")
                },
            )
        }
    }

    fun setLockTimeoutSeconds(seconds: Int) {
        securityPreferences.lockTimeoutSeconds = seconds
        mutableState.update { it.copy(security = it.security.copy(lockTimeoutSeconds = seconds)) }
    }

    fun setBlockScreenshots(enabled: Boolean) {
        securityPreferences.blockScreenshots = enabled
        mutableState.update { it.copy(security = it.security.copy(blockScreenshots = enabled)) }
    }

    fun unlockApp() {
        mutableState.update { it.copy(security = it.security.copy(isLocked = false)) }
    }

    fun checkAutoLockOnResume(lastBackgroundElapsedMs: Long) {
        val current = mutableState.value.security
        if (!current.biometricLockEnabled || !current.biometricAvailable || lastBackgroundElapsedMs <= 0L) return
        val elapsedMs = SystemClock.elapsedRealtime() - lastBackgroundElapsedMs
        if (elapsedMs >= current.lockTimeoutSeconds * 1_000L) {
            mutableState.update { it.copy(security = it.security.copy(isLocked = true)) }
        }
    }

    private fun updateProfileSettings(transform: (AtlasUiState) -> AtlasUiState) {
        mutableState.update(transform)
        val current = mutableState.value
        persistSimulationPreferences(current)
        if (current.mode == SimulationMode.ROUTE && current.routePaused) {
            startService(LocationSimulationService.ACTION_ROUTE_PROFILE_UPDATE, current.profile())
        }
        if (current.appRules.any { it.enabled }) {
            syncAppRulesIfRoot()
        }
        scheduleAutoUpload()
    }

    private fun persistSimulationPreferences(state: AtlasUiState) {
        preferences.edit()
            .putFloat("speed", state.speed.toFloat())
            .putFloat("altitude", state.altitude.toFloat())
            .putFloat("accuracy", state.accuracy)
            .putBoolean("natural_variation", state.naturalVariationEnabled)
            .putFloat("jitter", state.jitter)
            .putBoolean("rewrite_network", state.rewriteNetworkSources)
            .putBoolean("block_wifi", state.blockWifiSignals)
            .putBoolean("block_cell", state.blockCellSignals)
            .putBoolean("forge_gnss", state.forgeGnssStatus)
            .putInt("satellites", state.satelliteCount)
            .putBoolean("synthesize_steps", state.synthesizeSteps)
            .putFloat("cadence", state.cadenceStepsPerMinute)
            .putInt("route_update_interval", state.routeUpdateIntervalMillis)
            .putString("route_behavior", state.routeBehavior.name)
            .putString("coord_offset_mode", state.coordOffsetMode.name)
            .apply()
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
                    onSuccess = { points ->
                        it.copy(
                            searching = false,
                            searchResults = points,
                            message = if (points.isEmpty()) localized("没有找到地点", "No places found") else null,
                        )
                    },
                    onFailure = { error ->
                        it.copy(searching = false, message = error.message ?: localized("搜索失败", "Search failed"))
                    },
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
                    message = if (profile.altitudeMeters == current.altitude) {
                        localized("固定位置已启动（使用海拔回退值）", "Fixed location started (using fallback elevation)")
                    } else {
                        localized("固定位置已启动", "Fixed location started")
                    },
                )
            }
        }
    }

    fun startRoute() {
        val current = mutableState.value
        if (current.rootAvailable != true || current.routeDraft.size < 2) {
            mutableState.update {
                it.copy(
                    message = if (current.rootAvailable != true) {
                        localized("未获得 Root 权限", "Root access is unavailable")
                    } else {
                        localized("路线至少需要两个点", "A route needs at least two points")
                    },
                )
            }
            return
        }
        mutableState.update { it.copy(message = localized("正在获取路线地形", "Fetching route terrain")) }
        viewModelScope.launch {
            val altitudes = current.routeAltitudes()
            val route = SavedRoute(
                name = "路线 ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date())}",
                points = current.routeDraft,
            )
            repository.saveRoute(route)
            startService(
                LocationSimulationService.ACTION_ROUTE,
                current.profile().copy(altitudeMeters = altitudes.first()),
                current.routeDraft,
                current.routeLoop,
                false,
                altitudes,
            )
            mutableState.update {
                it.copy(
                    mode = SimulationMode.ROUTE,
                    savedRoutes = repository.routes(),
                    message = localized("路线模拟已启动", "Route simulation started"),
                )
            }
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
                    .setAction(LocationSimulationService.ACTION_OVERLAY_SHOW),
            )
            return
        }
        if (current.routeDraft.size < 2) {
            mutableState.update { it.copy(message = localized("请先添加两个路线点", "Add two route points first")) }
            return
        }
        mutableState.update { it.copy(message = localized("正在获取路线地形", "Fetching route terrain")) }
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
        scheduleAutoUpload()
    }

    fun renameRoute(route: SavedRoute, name: String) {
        val normalized = name.trim()
        if (normalized.isEmpty()) return
        repository.renameRoute(route.id, normalized)
        mutableState.update { it.copy(savedRoutes = repository.routes()) }
        scheduleAutoUpload()
    }

    fun deleteHistory(point: MapPoint) {
        repository.deleteHistory(point)
        mutableState.update { it.copy(history = repository.history()) }
        scheduleAutoUpload()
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
        scheduleAutoUpload()
    }

    fun clearHistory() {
        repository.clearHistory()
        mutableState.update { it.copy(history = emptyList()) }
        scheduleAutoUpload()
    }

    fun stop() {
        mutableState.update { it.copy(mode = SimulationMode.STOPPED, message = localized("正在恢复真实定位", "Restoring real location")) }
        sendServiceAction(LocationSimulationService.ACTION_STOP)
        viewModelScope.launch {
            RootBridge.disable()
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
        coordOffsetMode = coordOffsetMode,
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
            .putExtra(LocationSimulationService.EXTRA_COORD_OFFSET, profile.coordOffsetMode.wireValue)
            .putExtra(LocationSimulationService.EXTRA_LOOP, loop)
            .putExtra(LocationSimulationService.EXTRA_ROUTE_OVERLAY, routeOverlay)
            .putExtra(LocationSimulationService.EXTRA_LATITUDES, route.map { it.latitude }.toDoubleArray())
            .putExtra(LocationSimulationService.EXTRA_LONGITUDES, route.map { it.longitude }.toDoubleArray())
            .putExtra(LocationSimulationService.EXTRA_ROUTE_ALTITUDES, routeAltitudes.toDoubleArray())
        ContextCompat.startForegroundService(getApplication(), intent)
    }
}

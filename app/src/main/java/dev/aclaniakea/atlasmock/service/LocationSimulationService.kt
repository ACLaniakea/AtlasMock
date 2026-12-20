package dev.aclaniakea.atlasmock.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.aclaniakea.atlasmock.MainActivity
import dev.aclaniakea.atlasmock.data.LocalRepository
import dev.aclaniakea.atlasmock.hook.ForegroundAppHook
import dev.aclaniakea.atlasmock.hook.SlotMode
import dev.aclaniakea.atlasmock.map.TerrainElevation
import dev.aclaniakea.atlasmock.model.AppMockMode
import dev.aclaniakea.atlasmock.model.AppMockRule
import dev.aclaniakea.atlasmock.model.AppRuntimeSnapshot
import dev.aclaniakea.atlasmock.model.AppSessionState
import dev.aclaniakea.atlasmock.model.MapPoint
import dev.aclaniakea.atlasmock.model.MockProfile
import dev.aclaniakea.atlasmock.model.RouteBehavior
import dev.aclaniakea.atlasmock.model.SimulationMode
import dev.aclaniakea.atlasmock.overlay.RouteOverlayController
import dev.aclaniakea.atlasmock.root.ActiveAppSlotSpec
import dev.aclaniakea.atlasmock.root.RootBridge
import dev.aclaniakea.atlasmock.route.RouteInterpolator
import dev.aclaniakea.atlasmock.util.AppLanguageResolver
import dev.aclaniakea.atlasmock.util.CoordinateOffsetMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.atan2
import kotlin.math.hypot

class LocationSimulationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repository by lazy { LocalRepository(this) }
    private val preferences by lazy { getSharedPreferences("atlas_mock_preferences", MODE_PRIVATE) }

    // Global session state
    private var globalJob: Job? = null
    @Volatile private var globalRoutePaused = false
    @Volatile private var globalRouteAtEnd = false
    @Volatile private var globalRouteRestartRequested = false
    @Volatile private var globalJoystickX = 0f
    @Volatile private var globalJoystickY = 0f
    @Volatile private var globalCompletedSteps = 0f
    @Volatile private var globalRoutePrepared = false
    @Volatile private var globalRouteSpeedMultiplier = 1.0
    private var globalRouteProfile: MockProfile? = null
    @Volatile private var globalRuntimeProfile: MockProfile? = null
    private var globalRoutePoints: List<MapPoint> = emptyList()
    private var globalRouteAltitudes: List<Double> = emptyList()
    private var globalRouteLoop = false
    @Volatile private var globalCurrentPoint: MapPoint? = null
    @Volatile private var globalProgress: Float = 0f

    // Per-app independent sessions
    private class AppSession(
        @Volatile var rule: AppMockRule,
        @Volatile var profile: MockProfile,
        @Volatile var state: AppSessionState,
        @Volatile var routePoints: List<MapPoint> = emptyList(),
        @Volatile var routeAltitudes: List<Double> = emptyList(),
        @Volatile var routePaused: Boolean = false,
        @Volatile var routeAtEnd: Boolean = false,
        @Volatile var routeRestartRequested: Boolean = false,
        @Volatile var routePrepared: Boolean = false,
        @Volatile var joystickX: Float = 0f,
        @Volatile var joystickY: Float = 0f,
        @Volatile var speedMultiplier: Double = 1.0,
        @Volatile var completedSteps: Float = 0f,
        @Volatile var motionStartElapsedMs: Long = 0L,
        @Volatile var currentPoint: MapPoint? = null,
        @Volatile var progress: Float = 0f,
        var job: Job? = null,
    )

    private val appSessions = ConcurrentHashMap<String, AppSession>()
    private val slotSyncLock = Any()

    // Shared unified multi-target overlay controller (GLOBAL_TARGET = "" or packageName)
    private val overlayLock = Any()
    private val overlayTargets = LinkedHashSet<String>()
    private var overlay: RouteOverlayController? = null
    @Volatile private var overlayTargetKey: String? = null

    private val foregroundEventReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val pkg = intent?.getStringExtra(ForegroundAppHook.EXTRA_PACKAGE_NAME)?.trim().orEmpty()
            if (pkg.isEmpty() || pkg == packageName) return
            when (intent?.action) {
                ForegroundAppHook.ACTION_FOREGROUND_APP -> handleAppForeground(pkg)
                ForegroundAppHook.ACTION_APP_DIED -> handleAppDied(pkg)
            }
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                localized("虚拟定位运行状态", "Mock location status"),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        val filter = IntentFilter().apply {
            addAction(ForegroundAppHook.ACTION_FOREGROUND_APP)
            addAction(ForegroundAppHook.ACTION_APP_DIED)
        }
        ContextCompat.registerReceiver(this, foregroundEventReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.refreshTheme()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForeground()
        when (intent?.action) {
            ACTION_STOP -> stopGlobalSimulation()
            ACTION_STOP_ALL_APPS -> stopAllAppSessions()
            ACTION_STOP_ALL -> stopEverything()
            ACTION_OVERLAY_SHOW -> {
                if (globalRouteProfile != null && globalRoutePoints.size >= 2) {
                    showOverlayForGlobal()
                } else {
                    stopSelfIfIdle(startId)
                }
            }
            ACTION_OVERLAY_HIDE -> {
                dismissOverlay()
                stopSelfIfIdle(startId)
            }
            ACTION_FIXED -> startGlobalFixed(intent.profile())
            ACTION_ROUTE_PREPARE -> prepareGlobalRoute(
                intent.profile(),
                intent.routePoints(),
                intent.routeAltitudes(),
                intent.getBooleanExtra(EXTRA_LOOP, false),
            )
            ACTION_ROUTE -> startGlobalRoute(
                intent.profile(),
                intent.routePoints(),
                intent.routeAltitudes(),
                intent.getBooleanExtra(EXTRA_LOOP, false),
                intent.getBooleanExtra(EXTRA_ROUTE_OVERLAY, false),
            )
            ACTION_ROUTE_PROFILE_UPDATE -> updatePausedGlobalRouteProfile(intent.profile())
            ACTION_SYNC_APP_RULES -> syncRulesFromRepository()
            ACTION_APP_FOREGROUND -> {
                val pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME)?.trim().orEmpty()
                if (pkg.isNotEmpty()) handleAppForeground(pkg, startId)
            }
            ACTION_APP_DIED -> {
                val pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME)?.trim().orEmpty()
                if (pkg.isNotEmpty()) handleAppDied(pkg, startId)
            }
            ACTION_APP_OVERLAY_SHOW -> {
                val pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME)?.trim().orEmpty()
                if (pkg.isNotEmpty()) handleAppOverlayShow(pkg)
            }
            ACTION_APP_STOP -> {
                val pkg = intent.getStringExtra(EXTRA_PACKAGE_NAME)?.trim().orEmpty()
                if (pkg.isNotEmpty()) stopAppSession(pkg)
            }
            null -> syncRulesFromRepository()
        }
        val keepAlive = SimulationRuntime.mode.value != SimulationMode.STOPPED ||
            appSessions.isNotEmpty() ||
            repository.appRules().any { it.enabled }
        return if (keepAlive) START_STICKY else START_NOT_STICKY
    }

    private fun ensureForeground() {
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): android.app.Notification {
        val globalActive = SimulationRuntime.mode.value != SimulationMode.STOPPED
        val activeApps = appSessions.values.count {
            it.state == AppSessionState.FIXED ||
                it.state == AppSessionState.RUNNING ||
                it.state == AppSessionState.PREPARED ||
                it.state == AppSessionState.PAUSED ||
                it.state == AppSessionState.BYPASS
        }
        val text = when {
            globalActive && activeApps > 0 -> localized(
                "全局模拟中 · $activeApps 个应用独立规则运行",
                "Global active · $activeApps app rules active",
            )
            activeApps > 0 -> localized(
                "$activeApps 个应用独立规则生效中",
                "$activeApps per-app rules active",
            )
            SimulationRuntime.mode.value == SimulationMode.ROUTE && globalRoutePaused ->
                localized("全局路线已暂停", "Global route paused")
            SimulationRuntime.mode.value == SimulationMode.ROUTE ->
                localized("全局路线模拟中", "Global route running")
            SimulationRuntime.mode.value == SimulationMode.FIXED ->
                localized("全局固定定位运行中", "Global fixed location active")
            else -> localized("虚拟定位已就绪", "Atlas Mock ready")
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Atlas Mock")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .addAction(
                0,
                localized("全部停止", "Stop all"),
                PendingIntent.getService(
                    this,
                    1,
                    Intent(this, LocationSimulationService::class.java).setAction(ACTION_STOP_ALL),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
    }

    // ==================== GLOBAL SIMULATION ====================

    private fun startGlobalFixed(profile: MockProfile) {
        globalJob?.cancel()
        globalRouteProfile = null
        globalRuntimeProfile = null
        globalRoutePoints = emptyList()
        globalRouteAltitudes = emptyList()
        globalRoutePrepared = false
        globalRoutePaused = false
        globalCurrentPoint = profile.point
        globalProgress = 0f
        SimulationRuntime.routePaused.value = false
        removeOverlayTarget(GLOBAL_TARGET)
        SimulationRuntime.mode.value = SimulationMode.FIXED
        updateNotification()
        refreshWakeLock()
        globalJob = scope.launch {
            RootBridge.enable(profile).onFailure {
                SimulationRuntime.mode.value = SimulationMode.STOPPED
                stopSelfIfIdle()
            }
        }
    }

    private fun prepareGlobalRoute(
        profile: MockProfile,
        points: List<MapPoint>,
        altitudes: List<Double>,
        loop: Boolean,
    ) {
        if (points.size < 2) return
        if (globalJob?.isActive == true && SimulationRuntime.mode.value == SimulationMode.ROUTE) {
            showOverlayForGlobal()
            return
        }
        globalRouteProfile = profile
        globalRuntimeProfile = profile
        globalRoutePoints = points
        globalRouteAltitudes = altitudes.withFallback(profile.altitudeMeters, points.size)
        globalRouteLoop = loop
        globalRoutePrepared = false
        globalRoutePaused = true
        globalRouteAtEnd = false
        globalRouteRestartRequested = false
        globalRouteSpeedMultiplier = 1.0
        globalCurrentPoint = points.first()
        globalProgress = 0f
        SimulationRuntime.routePaused.value = true
        updateNotification()
        showOverlayForGlobal()
        refreshUnifiedOverlay()
    }

    private fun startGlobalRoute(
        profile: MockProfile,
        points: List<MapPoint>,
        altitudes: List<Double>,
        loop: Boolean,
        showOverlay: Boolean,
    ) {
        if (points.size < 2) return
        val traversalPoints = RouteInterpolator.traversalPoints(points, loop)
        val routeAltitudes = altitudes.withFallback(profile.altitudeMeters, points.size)
        val traversalAltitudes = if (loop) routeAltitudes + routeAltitudes.first() else routeAltitudes
        val totalDistance = RouteInterpolator.totalDistanceMeters(points, loop).coerceAtLeast(0.01)

        globalJob?.cancel()
        globalRouteProfile = profile
        globalRuntimeProfile = profile
        globalRoutePoints = points
        globalRouteAltitudes = routeAltitudes
        globalRouteLoop = loop
        globalRoutePrepared = true
        globalRoutePaused = false
        globalRouteAtEnd = false
        globalRouteRestartRequested = false
        globalJoystickX = 0f
        globalJoystickY = 0f
        globalCompletedSteps = 0f
        globalCurrentPoint = points.first()
        globalProgress = 0f
        SimulationRuntime.routePaused.value = false
        SimulationRuntime.mode.value = SimulationMode.ROUTE
        updateNotification()
        refreshWakeLock()
        if (showOverlay) showOverlayForGlobal() else if (overlayTargetKey == GLOBAL_TARGET) dismissOverlay()

        globalJob = scope.launch {
            var segmentIndex = 0
            var distanceInSegment = 0.0
            var traveled = 0.0
            var currentPoint = points.first()
            var latitudeOffset = 0.0
            var longitudeOffset = 0.0
            var lastTick = SystemClock.elapsedRealtime()
            var lastTelemetryAt = 0L

            RootBridge.enable(
                profile.copy(
                    point = currentPoint,
                    altitudeMeters = traversalAltitudes.first(),
                    bearingDegrees = RouteInterpolator.bearingDegrees(traversalPoints[0], traversalPoints[1]),
                ),
            )

            while (isActive) {
                val baseProfile = globalRuntimeProfile ?: profile
                val effectiveSpeed = (baseProfile.speedMetersPerSecond * globalRouteSpeedMultiplier)
                    .coerceIn(0.0, 1000.0 / 3.6)
                val routeProfile = baseProfile.copy(
                    speedMetersPerSecond = effectiveSpeed,
                    cadenceStepsPerMinute = (baseProfile.cadenceStepsPerMinute * globalRouteSpeedMultiplier.toFloat())
                        .coerceIn(1f, 300f),
                )
                delay(routeProfile.routeUpdateIntervalMillis.toLong())
                val now = SystemClock.elapsedRealtime()
                val elapsedSeconds = ((now - lastTick).coerceIn(0L, 1_000L)) / 1_000.0
                lastTick = now

                if (globalRouteRestartRequested) {
                    globalRouteRestartRequested = false
                    globalRouteAtEnd = false
                    segmentIndex = 0
                    distanceInSegment = 0.0
                    traveled = 0.0
                    currentPoint = traversalPoints.first()
                    latitudeOffset = 0.0
                    longitudeOffset = 0.0
                    globalCompletedSteps = 0f
                    RootBridge.enable(routeProfile.copy(point = currentPoint, altitudeMeters = traversalAltitudes.first()))
                }
                if (globalRoutePaused) continue
                if (routeProfile.speedMetersPerSecond <= 0.0) continue

                if (routeProfile.synthesizeSteps) {
                    globalCompletedSteps += (elapsedSeconds * routeProfile.cadenceStepsPerMinute / 60.0).toFloat()
                }
                val x = globalJoystickX
                val y = globalJoystickY
                val joystickMagnitude = hypot(x, y).coerceAtMost(1f)
                if (joystickMagnitude >= 0.12f) {
                    val bearing = ((Math.toDegrees(atan2(x.toDouble(), -y.toDouble())) + 360.0) % 360.0).toFloat()
                    val movedPoint = RouteInterpolator.destination(
                        currentPoint,
                        routeProfile.speedMetersPerSecond * joystickMagnitude * elapsedSeconds,
                        bearing,
                    )
                    latitudeOffset += movedPoint.latitude - currentPoint.latitude
                    longitudeOffset += movedPoint.longitude - currentPoint.longitude
                    currentPoint = movedPoint
                    globalCurrentPoint = currentPoint
                    RootBridge.update(
                        routeProfile.copy(
                            point = currentPoint,
                            altitudeMeters = routeAltitude(traversalAltitudes, segmentIndex, 0.0),
                            bearingDegrees = bearing,
                        ),
                    )
                    if (now - lastTelemetryAt >= 400L) {
                        lastTelemetryAt = now
                        updateGlobalOverlayTelemetry()
                    }
                    continue
                }

                val stepDist = routeProfile.speedMetersPerSecond * elapsedSeconds
                var remaining = stepDist
                while (remaining > 0.0 && !globalRouteAtEnd) {
                    val start = traversalPoints[segmentIndex]
                    val end = traversalPoints[segmentIndex + 1]
                    val segmentDistance = RouteInterpolator.distanceMeters(start, end)
                    if (segmentDistance <= 0.01) {
                        segmentIndex++
                    } else {
                        val available = segmentDistance - distanceInSegment
                        if (remaining < available) {
                            distanceInSegment += remaining
                            traveled += remaining
                            remaining = 0.0
                        } else {
                            remaining -= available
                            traveled += available
                            segmentIndex++
                            distanceInSegment = 0.0
                        }
                    }
                    if (segmentIndex >= traversalPoints.lastIndex) {
                        if (loop) {
                            segmentIndex = 0
                            distanceInSegment = 0.0
                            traveled = 0.0
                        } else {
                            globalRouteAtEnd = true
                            currentPoint = offsetPoint(traversalPoints.last(), latitudeOffset, longitudeOffset)
                            traveled = totalDistance
                        }
                    }
                }
                globalProgress = (traveled / totalDistance).toFloat().coerceIn(0f, 1f)
                if (globalRouteAtEnd) {
                    globalCurrentPoint = currentPoint
                    RootBridge.update(
                        routeProfile.copy(
                            point = currentPoint,
                            altitudeMeters = traversalAltitudes.last(),
                            speedMetersPerSecond = 0.0,
                        ),
                    )
                    globalRoutePaused = true
                    SimulationRuntime.routePaused.value = true
                    RootBridge.setPaused(true, baseProfile, globalCompletedSteps)
                    refreshUnifiedOverlay()
                    updateNotification()
                    continue
                }
                val segmentStart = traversalPoints[segmentIndex]
                val segmentEnd = traversalPoints[segmentIndex + 1]
                val segmentDistance = RouteInterpolator.distanceMeters(segmentStart, segmentEnd).coerceAtLeast(0.01)
                currentPoint = offsetPoint(
                    RouteInterpolator.interpolate(segmentStart, segmentEnd, distanceInSegment / segmentDistance),
                    latitudeOffset,
                    longitudeOffset,
                )
                globalCurrentPoint = currentPoint
                val bearing = RouteInterpolator.bearingDegrees(segmentStart, segmentEnd)
                RootBridge.update(
                    routeProfile.copy(
                        point = currentPoint,
                        altitudeMeters = routeAltitude(traversalAltitudes, segmentIndex, distanceInSegment / segmentDistance),
                        bearingDegrees = bearing,
                    ),
                )
                if (now - lastTelemetryAt >= 400L) {
                    lastTelemetryAt = now
                    updateGlobalOverlayTelemetry()
                }
            }
        }
        refreshUnifiedOverlay()
    }

    private fun updatePausedGlobalRouteProfile(profile: MockProfile) {
        if (globalRouteProfile == null || !globalRoutePaused) return
        globalRouteProfile = profile
        globalRuntimeProfile = profile
    }

    private fun stopGlobalSimulation() {
        globalJob?.cancel()
        globalJob = null
        removeOverlayTarget(GLOBAL_TARGET)
        globalRouteProfile = null
        globalRuntimeProfile = null
        globalRoutePoints = emptyList()
        globalRoutePrepared = false
        globalRoutePaused = false
        globalCurrentPoint = null
        globalProgress = 0f
        SimulationRuntime.mode.value = SimulationMode.STOPPED
        SimulationRuntime.routePaused.value = false
        refreshWakeLock()
        updateNotification()
        scope.launch {
            RootBridge.disable()
            stopSelfIfIdle()
        }
    }

    // ==================== PER-APP SESSIONS ====================

    private fun readBaseProfileFromPrefs(): MockProfile {
        val offset = runCatching {
            CoordinateOffsetMode.valueOf(
                preferences.getString("coord_offset_mode", CoordinateOffsetMode.NONE.name)!!,
            )
        }.getOrDefault(CoordinateOffsetMode.NONE)
        return MockProfile(
            point = MapPoint(0.0, 0.0),
            altitudeMeters = preferences.getFloat("altitude", 80f).toDouble(),
            speedMetersPerSecond = preferences.getFloat("speed", 1.4f).toDouble(),
            accuracyMeters = preferences.getFloat("accuracy", 8f),
            naturalVariationEnabled = preferences.getBoolean("natural_variation", true),
            jitterMeters = preferences.getFloat("jitter", 3f),
            rewriteNetworkSources = preferences.getBoolean("rewrite_network", true),
            blockWifiSignals = preferences.getBoolean("block_wifi", true),
            blockCellSignals = preferences.getBoolean("block_cell", true),
            forgeGnssStatus = preferences.getBoolean("forge_gnss", true),
            satelliteCount = preferences.getInt("satellites", 24),
            synthesizeSteps = preferences.getBoolean("synthesize_steps", true),
            cadenceStepsPerMinute = preferences.getFloat("cadence", 108f),
            routeUpdateIntervalMillis = preferences.getInt("route_update_interval", 500).coerceIn(200, 2_000),
            loggingEnabled = preferences.getBoolean("logging", false),
            coordOffsetMode = offset,
        )
    }

    private fun syncRulesFromRepository() {
        scope.launch {
            val baseProfile = readBaseProfileFromPrefs()
            val rules = repository.appRules()
            val enabledRules = rules.filter { it.enabled }
            val enabledPkgs = enabledRules.map { it.packageName }.toSet()

            // Stop removed or disabled sessions
            appSessions.keys.filter { it !in enabledPkgs }.forEach { pkg ->
                appSessions.remove(pkg)?.let { session ->
                    session.job?.cancel()
                    removeOverlayTarget(pkg)
                }
            }

            // Upsert enabled rules
            enabledRules.forEach { rule ->
                val resolvedProfile = rule.resolveProfile(baseProfile)
                val existing = appSessions[rule.packageName]
                when (rule.mode) {
                    AppMockMode.BYPASS -> {
                        existing?.job?.cancel()
                        appSessions[rule.packageName] = AppSession(
                            rule = rule,
                            profile = resolvedProfile,
                            state = AppSessionState.BYPASS,
                            currentPoint = null,
                        )
                    }
                    AppMockMode.FIXED -> {
                        val point = rule.fixedPoint
                        if (point != null) {
                            val needsRestart = existing == null ||
                                existing.rule.mode != AppMockMode.FIXED ||
                                existing.rule.fixedPoint != point ||
                                existing.rule.useCustomParameters != rule.useCustomParameters ||
                                existing.rule.coordOffsetMode != rule.coordOffsetMode
                            if (needsRestart) {
                                existing?.job?.cancel()
                                val session = AppSession(
                                    rule = rule,
                                    profile = resolvedProfile.copy(point = point, speedMetersPerSecond = 0.0),
                                    state = AppSessionState.FIXED,
                                    currentPoint = point,
                                )
                                appSessions[rule.packageName] = session
                                fetchFixedAppAltitudeAndSync(session)
                            } else {
                                existing.rule = rule
                            }
                        } else {
                            existing?.job?.cancel()
                            appSessions.remove(rule.packageName)
                        }
                    }
                    AppMockMode.ROUTE -> {
                        if (rule.routePoints.size >= 2) {
                            val routeChanged = existing == null ||
                                existing.rule.mode != AppMockMode.ROUTE ||
                                existing.rule.routePoints != rule.routePoints ||
                                existing.rule.routeLoop != rule.routeLoop
                            if (routeChanged) {
                                existing?.job?.cancel()
                                val session = AppSession(
                                    rule = rule,
                                    profile = resolvedProfile,
                                    state = AppSessionState.READY,
                                    routePoints = rule.routePoints,
                                    routeAltitudes = List(rule.routePoints.size) { resolvedProfile.altitudeMeters },
                                    routePaused = true,
                                    routePrepared = false,
                                    currentPoint = rule.routePoints.first(),
                                )
                                appSessions[rule.packageName] = session
                            } else {
                                existing.rule = rule
                                existing.profile = resolvedProfile.copy(
                                    point = existing.currentPoint ?: resolvedProfile.point,
                                )
                            }
                        } else {
                            existing?.job?.cancel()
                            appSessions.remove(rule.packageName)
                        }
                    }
                }
            }

            publishAppStates()
            pushAllSlotsToRoot()
            refreshWakeLock()
            updateNotification()
            stopSelfIfIdle()
        }
    }

    private fun fetchFixedAppAltitudeAndSync(session: AppSession) {
        val point = session.currentPoint ?: return
        session.job = scope.launch {
            val altitude = TerrainElevation.elevations(listOf(point)).getOrNull()?.firstOrNull()
            if (altitude != null && appSessions[session.rule.packageName] === session) {
                session.profile = session.profile.copy(altitudeMeters = altitude)
                pushAllSlotsToRoot()
            }
        }
    }

    private fun hydrateAppSessionsIfEmpty() {
        if (appSessions.isNotEmpty()) return
        val baseProfile = readBaseProfileFromPrefs()
        repository.appRules().filter { it.enabled }.forEach { rule ->
            val resolved = rule.resolveProfile(baseProfile)
            val session = when (rule.mode) {
                AppMockMode.BYPASS -> AppSession(
                    rule = rule,
                    profile = resolved,
                    state = AppSessionState.BYPASS,
                    currentPoint = null,
                )
                AppMockMode.FIXED -> {
                    val point = rule.fixedPoint ?: return@forEach
                    AppSession(
                        rule = rule,
                        profile = resolved.copy(point = point, speedMetersPerSecond = 0.0),
                        state = AppSessionState.FIXED,
                        currentPoint = point,
                    )
                }
                AppMockMode.ROUTE -> {
                    if (rule.routePoints.size < 2) return@forEach
                    AppSession(
                        rule = rule,
                        profile = resolved,
                        state = AppSessionState.READY,
                        routePoints = rule.routePoints,
                        routeAltitudes = List(rule.routePoints.size) { resolved.altitudeMeters },
                        routePaused = true,
                        routePrepared = false,
                        currentPoint = rule.routePoints.first(),
                    )
                }
            }
            appSessions.putIfAbsent(rule.packageName, session)
        }
    }

    private fun handleAppForeground(packageName: String, startId: Int? = null) {
        if (overlayTargetKey == packageName && overlay?.isShowing == true) {
            refreshUnifiedOverlay()
            return
        }
        val rule = repository.appRule(packageName)
        if (rule == null || !rule.enabled || !rule.popupOnOpen) {
            stopSelfIfIdle(startId)
            return
        }
        hydrateAppSessionsIfEmpty()
        if (!showOverlayForApp(packageName, rule)) {
            stopSelfIfIdle(startId)
        }
    }

    private fun handleAppDied(packageName: String, startId: Int? = null) {
        if (appSessions.containsKey(packageName)) {
            stopAppSession(packageName)
        } else {
            removeOverlayTarget(packageName)
            stopSelfIfIdle(startId)
        }
    }

    private fun handleAppOverlayShow(packageName: String) {
        val rule = repository.appRule(packageName) ?: return
        hydrateAppSessionsIfEmpty()
        showOverlayForApp(packageName, rule)
    }

    private fun showOverlayForApp(packageName: String, rule: AppMockRule): Boolean {
        val createdFixed = !appSessions.containsKey(packageName) && rule.mode == AppMockMode.FIXED
        appSessions[packageName] ?: run {
            val baseProfile = readBaseProfileFromPrefs()
            val resolved = rule.resolveProfile(baseProfile)
            AppSession(
                rule = rule,
                profile = resolved,
                state = when (rule.mode) {
                    AppMockMode.BYPASS -> AppSessionState.BYPASS
                    AppMockMode.FIXED -> AppSessionState.FIXED
                    AppMockMode.ROUTE -> AppSessionState.READY
                },
                routePoints = rule.routePoints,
                routeAltitudes = List(rule.routePoints.size) { resolved.altitudeMeters },
                routePaused = rule.mode == AppMockMode.ROUTE,
                currentPoint = if (rule.mode == AppMockMode.ROUTE) rule.routePoints.firstOrNull() else rule.fixedPoint,
            ).also { appSessions[packageName] = it }
        }
        val shown = ensureUnifiedOverlay(packageName)
        publishAppStates()
        if (createdFixed) {
            pushAllSlotsToRoot()
        }
        return shown
    }

    private fun prepareAppRoute(packageName: String) {
        val session = appSessions[packageName] ?: return
        if (session.rule.mode != AppMockMode.ROUTE || session.routePoints.size < 2) return
        if (session.job?.isActive == true && session.state == AppSessionState.RUNNING) return
        scope.launch {
            val altitudes = TerrainElevation.elevations(session.routePoints).getOrNull()
                ?.withFallback(session.profile.altitudeMeters, session.routePoints.size)
                ?: List(session.routePoints.size) { session.profile.altitudeMeters }
            val startPoint = session.routePoints.first()
            val startBearing = RouteInterpolator.bearingDegrees(session.routePoints[0], session.routePoints[1])
            session.routeAltitudes = altitudes
            session.currentPoint = startPoint
            session.progress = 0f
            session.routePrepared = true
            session.routePaused = true
            session.routeAtEnd = false
            session.completedSteps = 0f
            session.motionStartElapsedMs = SystemClock.elapsedRealtime()
            session.profile = session.profile.copy(
                point = startPoint,
                altitudeMeters = altitudes.first(),
                speedMetersPerSecond = 0.0,
                bearingDegrees = startBearing,
            )
            session.state = AppSessionState.PREPARED
            pushAllSlotsToRoot()
            publishAppStates()
            updateNotification()
            refreshUnifiedOverlay()
        }
    }

    private fun resumeAppRoute(packageName: String) {
        val session = appSessions[packageName] ?: return
        if (session.rule.mode != AppMockMode.ROUTE || session.routePoints.size < 2) return
        if (session.job?.isActive != true) {
            if (!session.routePrepared) return
            startAppRouteLoop(session)
            return
        }
        if (session.routeAtEnd) session.routeRestartRequested = true
        session.routePaused = false
        session.state = AppSessionState.RUNNING
        session.motionStartElapsedMs = SystemClock.elapsedRealtime()
        scope.launch {
            RootBridge.setAppPaused(packageName, false, session.profile, session.completedSteps)
        }
        publishAppStates()
        updateNotification()
        refreshUnifiedOverlay()
    }

    private fun pauseAppRoute(packageName: String) {
        val session = appSessions[packageName] ?: return
        session.routePaused = true
        session.joystickX = 0f
        session.joystickY = 0f
        session.state = AppSessionState.PAUSED
        scope.launch {
            RootBridge.setAppPaused(packageName, true, session.profile, session.completedSteps)
        }
        publishAppStates()
        updateNotification()
        refreshUnifiedOverlay()
    }

    private fun selectSavedLocationForApp(packageName: String, index: Int) {
        val session = appSessions[packageName] ?: return
        val point = repository.history().getOrNull(index) ?: return
        session.currentPoint = point
        session.profile = session.profile.copy(point = point)
        session.rule = session.rule.copy(fixedPoint = point)
        repository.saveAppRule(session.rule)
        scope.launch {
            RootBridge.updateAppPosition(packageName, session.profile)
        }
        publishAppStates()
        updateAppOverlayTelemetry(session)
    }

    private val unifiedOverlayCallbacks = object : RouteOverlayController.Callbacks {
        override fun onPrepare() {
            val key = overlayTargetKey ?: return
            if (key == GLOBAL_TARGET) prepareGlobalRouteFromOverlay() else prepareAppRoute(key)
        }

        override fun onResume() {
            val key = overlayTargetKey ?: return
            if (key == GLOBAL_TARGET) resumeGlobalRouteFromOverlay() else resumeAppRoute(key)
        }

        override fun onPause() {
            val key = overlayTargetKey ?: return
            if (key == GLOBAL_TARGET) pauseGlobalRouteFromOverlay() else pauseAppRoute(key)
        }

        override fun onStop() {
            val key = overlayTargetKey ?: return
            if (key == GLOBAL_TARGET) stopGlobalSimulation() else stopAppSession(key)
        }

        override fun onClose() {
            dismissOverlay()
            stopSelfIfIdle()
        }

        override fun onOpenApp() {
            val key = overlayTargetKey
            val intent = Intent(this@LocationSimulationService, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            if (!key.isNullOrEmpty()) {
                intent.putExtra(MainActivity.EXTRA_PICK_FOR_PACKAGE, key)
            }
            startActivity(intent)
        }

        override fun onJoystick(x: Float, y: Float) {
            val key = overlayTargetKey ?: return
            if (key == GLOBAL_TARGET) {
                globalJoystickX = x
                globalJoystickY = y
            } else {
                val session = appSessions[key] ?: return
                session.joystickX = x
                session.joystickY = y
                if (session.rule.mode == AppMockMode.FIXED && hypot(x, y) >= 0.12f) {
                    ensureFixedJoystickLoop(session)
                }
            }
        }

        override fun onSpeedDelta(multiplier: Double) {
            val key = overlayTargetKey ?: return
            if (key == GLOBAL_TARGET) {
                globalRouteSpeedMultiplier = (globalRouteSpeedMultiplier * multiplier).coerceIn(0.2, 8.0)
                updateGlobalOverlayTelemetry()
            } else {
                val session = appSessions[key] ?: return
                session.speedMultiplier = (session.speedMultiplier * multiplier).coerceIn(0.2, 8.0)
                updateAppOverlayTelemetry(session)
            }
        }

        override fun getSavedLocationNames(): List<String> = repository.history().take(3).map { it.name }

        override fun onSelectSavedLocation(index: Int) {
            val key = overlayTargetKey ?: return
            if (key != GLOBAL_TARGET) selectSavedLocationForApp(key, index)
        }

        override fun onSelectTarget(key: String) {
            val valid = synchronized(overlayLock) { key in overlayTargets }
            if (!valid || key == overlayTargetKey) return
            // Clear joystick on the previous target before switching.
            val prev = overlayTargetKey
            if (prev == GLOBAL_TARGET) {
                globalJoystickX = 0f
                globalJoystickY = 0f
            } else if (prev != null) {
                appSessions[prev]?.let {
                    it.joystickX = 0f
                    it.joystickY = 0f
                }
            }
            overlayTargetKey = key
            SimulationRuntime.overlayTargetKey.value = key
            refreshUnifiedOverlay()
        }
    }

    private fun ensureFixedJoystickLoop(session: AppSession) {
        if (session.job?.isActive == true) return
        val pkg = session.rule.packageName
        session.job = scope.launch {
            var lastTick = SystemClock.elapsedRealtime()
            while (isActive) {
                val x = session.joystickX
                val y = session.joystickY
                val mag = hypot(x, y).coerceAtMost(1f)
                if (mag < 0.12f) break
                delay(120L)
                val now = SystemClock.elapsedRealtime()
                val elapsedSec = ((now - lastTick).coerceIn(0L, 500L)) / 1_000.0
                lastTick = now
                val current = session.currentPoint ?: continue
                val bearing = ((Math.toDegrees(atan2(x.toDouble(), -y.toDouble())) + 360.0) % 360.0).toFloat()
                val speed = 6.0 * mag
                val moved = RouteInterpolator.destination(current, speed * elapsedSec, bearing)
                session.currentPoint = moved
                session.profile = session.profile.copy(point = moved, bearingDegrees = bearing)
                RootBridge.updateAppPosition(pkg, session.profile)
                if (overlayTargetKey == pkg) updateAppOverlayTelemetry(session)
            }
            publishAppStates()
        }
    }

    private fun startAppRouteLoop(session: AppSession) {
        val pkg = session.rule.packageName
        val points = session.routePoints
        if (points.size < 2) return
        val loop = session.rule.routeLoop
        val traversalPoints = RouteInterpolator.traversalPoints(points, loop)
        val routeAltitudes = session.routeAltitudes.withFallback(session.profile.altitudeMeters, points.size)
        val traversalAltitudes = if (loop) routeAltitudes + routeAltitudes.first() else routeAltitudes
        val totalDistance = RouteInterpolator.totalDistanceMeters(points, loop).coerceAtLeast(0.01)

        session.job?.cancel()
        session.routePrepared = true
        session.routePaused = false
        session.routeAtEnd = false
        session.routeRestartRequested = false
        session.joystickX = 0f
        session.joystickY = 0f
        session.completedSteps = 0f
        session.motionStartElapsedMs = SystemClock.elapsedRealtime()
        session.state = AppSessionState.RUNNING
        session.currentPoint = points.first()
        session.progress = 0f

        refreshWakeLock()
        publishAppStates()
        updateNotification()
        refreshUnifiedOverlay()

        session.job = scope.launch {
            var segmentIndex = 0
            var distanceInSegment = 0.0
            var traveled = 0.0
            var currentPoint = points.first()
            var latitudeOffset = 0.0
            var longitudeOffset = 0.0
            var lastTick = SystemClock.elapsedRealtime()
            var lastTelemetryAt = 0L

            session.profile = session.profile.copy(
                point = currentPoint,
                altitudeMeters = traversalAltitudes.first(),
                bearingDegrees = RouteInterpolator.bearingDegrees(traversalPoints[0], traversalPoints[1]),
            )
            pushAllSlotsToRoot()

            while (isActive) {
                val baseSpeed = session.rule.speedMetersPerSecond
                val effectiveSpeed = (baseSpeed * session.speedMultiplier).coerceIn(0.0, 1000.0 / 3.6)
                val intervalMs = session.profile.routeUpdateIntervalMillis.toLong().coerceIn(200L, 2_000L)
                delay(intervalMs)
                val now = SystemClock.elapsedRealtime()
                val elapsedSeconds = ((now - lastTick).coerceIn(0L, 1_000L)) / 1_000.0
                lastTick = now

                if (session.routeRestartRequested) {
                    session.routeRestartRequested = false
                    session.routeAtEnd = false
                    segmentIndex = 0
                    distanceInSegment = 0.0
                    traveled = 0.0
                    currentPoint = traversalPoints.first()
                    latitudeOffset = 0.0
                    longitudeOffset = 0.0
                    session.completedSteps = 0f
                    session.motionStartElapsedMs = SystemClock.elapsedRealtime()
                    session.profile = session.profile.copy(
                        point = currentPoint,
                        altitudeMeters = traversalAltitudes.first(),
                        speedMetersPerSecond = effectiveSpeed,
                    )
                    RootBridge.setAppPaused(pkg, false, session.profile, 0f)
                }
                if (session.routePaused) continue
                if (effectiveSpeed <= 0.0) continue

                val cadence = (session.rule.cadenceStepsPerMinute * session.speedMultiplier.toFloat()).coerceIn(1f, 300f)
                if (session.rule.routeBehavior == RouteBehavior.FITNESS && session.profile.synthesizeSteps) {
                    session.completedSteps += (elapsedSeconds * cadence / 60.0).toFloat()
                }

                val x = session.joystickX
                val y = session.joystickY
                val joystickMagnitude = hypot(x, y).coerceAtMost(1f)
                if (joystickMagnitude >= 0.12f) {
                    val bearing = ((Math.toDegrees(atan2(x.toDouble(), -y.toDouble())) + 360.0) % 360.0).toFloat()
                    val moved = RouteInterpolator.destination(
                        currentPoint,
                        effectiveSpeed * joystickMagnitude * elapsedSeconds,
                        bearing,
                    )
                    latitudeOffset += moved.latitude - currentPoint.latitude
                    longitudeOffset += moved.longitude - currentPoint.longitude
                    currentPoint = moved
                    session.currentPoint = currentPoint
                    session.profile = session.profile.copy(
                        point = currentPoint,
                        altitudeMeters = routeAltitude(traversalAltitudes, segmentIndex, 0.0),
                        speedMetersPerSecond = effectiveSpeed,
                        bearingDegrees = bearing,
                    )
                    RootBridge.updateAppPosition(pkg, session.profile)
                    if (now - lastTelemetryAt >= 400L) {
                        lastTelemetryAt = now
                        publishAppStates()
                        if (overlayTargetKey == pkg) updateAppOverlayTelemetry(session)
                    }
                    continue
                }

                var remaining = effectiveSpeed * elapsedSeconds
                while (remaining > 0.0 && !session.routeAtEnd) {
                    val start = traversalPoints[segmentIndex]
                    val end = traversalPoints[segmentIndex + 1]
                    val segmentDistance = RouteInterpolator.distanceMeters(start, end)
                    if (segmentDistance <= 0.01) {
                        segmentIndex++
                    } else {
                        val available = segmentDistance - distanceInSegment
                        if (remaining < available) {
                            distanceInSegment += remaining
                            traveled += remaining
                            remaining = 0.0
                        } else {
                            remaining -= available
                            traveled += available
                            segmentIndex++
                            distanceInSegment = 0.0
                        }
                    }
                    if (segmentIndex >= traversalPoints.lastIndex) {
                        if (loop) {
                            segmentIndex = 0
                            distanceInSegment = 0.0
                            traveled = 0.0
                        } else {
                            session.routeAtEnd = true
                            currentPoint = offsetPoint(traversalPoints.last(), latitudeOffset, longitudeOffset)
                            traveled = totalDistance
                        }
                    }
                }
                session.progress = (traveled / totalDistance).toFloat().coerceIn(0f, 1f)
                if (session.routeAtEnd) {
                    session.currentPoint = currentPoint
                    session.profile = session.profile.copy(
                        point = currentPoint,
                        altitudeMeters = traversalAltitudes.last(),
                        speedMetersPerSecond = 0.0,
                    )
                    session.routePaused = true
                    session.state = AppSessionState.FINISHED
                    RootBridge.setAppPaused(pkg, true, session.profile, session.completedSteps)
                    publishAppStates()
                    refreshUnifiedOverlay()
                    updateNotification()
                    continue
                }
                val start = traversalPoints[segmentIndex]
                val end = traversalPoints[segmentIndex + 1]
                val segDist = RouteInterpolator.distanceMeters(start, end).coerceAtLeast(0.01)
                currentPoint = offsetPoint(
                    RouteInterpolator.interpolate(start, end, distanceInSegment / segDist),
                    latitudeOffset,
                    longitudeOffset,
                )
                session.currentPoint = currentPoint
                val bearing = RouteInterpolator.bearingDegrees(start, end)
                session.profile = session.profile.copy(
                    point = currentPoint,
                    altitudeMeters = routeAltitude(traversalAltitudes, segmentIndex, distanceInSegment / segDist),
                    speedMetersPerSecond = effectiveSpeed,
                    bearingDegrees = bearing,
                )
                RootBridge.updateAppPosition(pkg, session.profile)
                if (now - lastTelemetryAt >= 400L) {
                    lastTelemetryAt = now
                    publishAppStates()
                    if (overlayTargetKey == pkg) updateAppOverlayTelemetry(session)
                }
            }
        }
    }

    private fun stopAppSession(packageName: String) {
        val session = appSessions[packageName] ?: return
        session.job?.cancel()
        session.job = null
        if (session.rule.mode == AppMockMode.ROUTE) {
            session.state = AppSessionState.READY
            session.routePaused = true
            session.routePrepared = false
            session.routeAtEnd = false
            session.progress = 0f
            session.currentPoint = session.routePoints.firstOrNull()
        } else {
            appSessions.remove(packageName)
        }
        removeOverlayTarget(packageName)
        publishAppStates()
        refreshWakeLock()
        updateNotification()
        scope.launch {
            pushAllSlotsToRoot()
            stopSelfIfIdle()
        }
    }

    private fun stopAllAppSessions() {
        appSessions.values.forEach { it.job?.cancel() }
        appSessions.clear()
        val hasGlobal = synchronized(overlayLock) {
            overlayTargets.retainAll(setOf(GLOBAL_TARGET))
            GLOBAL_TARGET in overlayTargets
        }
        if (hasGlobal) {
            overlayTargetKey = GLOBAL_TARGET
            SimulationRuntime.overlayTargetKey.value = GLOBAL_TARGET
            refreshUnifiedOverlay()
        } else {
            dismissOverlay()
        }
        publishAppStates()
        refreshWakeLock()
        updateNotification()
        scope.launch {
            RootBridge.clearAppSlots()
            stopSelfIfIdle()
        }
    }

    private fun stopEverything() {
        globalJob?.cancel()
        globalJob = null
        appSessions.values.forEach { it.job?.cancel() }
        appSessions.clear()
        dismissOverlay()
        globalRouteProfile = null
        globalRuntimeProfile = null
        globalRoutePoints = emptyList()
        globalRoutePrepared = false
        globalRoutePaused = false
        globalCurrentPoint = null
        globalProgress = 0f
        SimulationRuntime.mode.value = SimulationMode.STOPPED
        SimulationRuntime.routePaused.value = false
        publishAppStates()
        refreshWakeLock()
        scope.launch {
            RootBridge.disableAllBlocking()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun pushAllSlotsToRoot() {
        val slots: List<ActiveAppSlotSpec>
        val popups: List<String>
        synchronized(slotSyncLock) {
            slots = appSessions.values.mapNotNull { session ->
                when (session.state) {
                    AppSessionState.BYPASS -> ActiveAppSlotSpec(
                        packageName = session.rule.packageName,
                        mode = SlotMode.BYPASS,
                        profile = session.profile,
                    )
                    AppSessionState.FIXED,
                    AppSessionState.PREPARED,
                    AppSessionState.RUNNING,
                    AppSessionState.PAUSED,
                    AppSessionState.FINISHED,
                    -> ActiveAppSlotSpec(
                        packageName = session.rule.packageName,
                        mode = SlotMode.MOCK,
                        profile = session.profile,
                        motionStartElapsedMs = session.motionStartElapsedMs,
                        motionBase = session.completedSteps,
                        motionPaused = session.routePaused,
                    )
                    AppSessionState.IDLE, AppSessionState.READY -> null
                }
            }
            popups = repository.appRules()
                .filter { it.enabled && it.popupOnOpen }
                .map { it.packageName }
        }
        scope.launch {
            RootBridge.syncAppSlots(slots, popups)
        }
    }

    private fun publishAppStates() {
        val snapshot = appSessions.mapValues { (_, session) ->
            AppRuntimeSnapshot(
                state = session.state,
                currentPoint = session.currentPoint,
                progress = session.progress,
                speedMetersPerSecond = if (session.routePaused) 0.0 else session.rule.speedMetersPerSecond * session.speedMultiplier,
            )
        }
        SimulationRuntime.activeAppStates.value = snapshot
    }

    // ==================== UNIFIED OVERLAY ====================

    private fun prepareGlobalRouteFromOverlay() {
        if (globalJob?.isActive == true) return
        val profile = globalRouteProfile ?: return
        val points = globalRoutePoints
        if (points.size < 2) return
        scope.launch {
            val startProfile = profile.copy(
                point = points.first(),
                speedMetersPerSecond = 0.0,
                bearingDegrees = RouteInterpolator.bearingDegrees(points[0], points[1]),
            )
            RootBridge.enable(startProfile).onSuccess {
                RootBridge.setPaused(true, profile, 0f)
                globalRoutePrepared = true
                globalCurrentPoint = points.first()
                SimulationRuntime.mode.value = SimulationMode.ROUTE
                SimulationRuntime.routePaused.value = true
                updateNotification()
                refreshUnifiedOverlay()
            }.onFailure {
                refreshUnifiedOverlay()
            }
        }
    }

    private fun resumeGlobalRouteFromOverlay() {
        if (globalJob?.isActive != true) {
            if (!globalRoutePrepared) return
            val profile = globalRouteProfile ?: return
            val points = globalRoutePoints
            if (points.size >= 2) {
                startGlobalRoute(profile, points, globalRouteAltitudes, globalRouteLoop, true)
            }
            return
        }
        if (globalRouteAtEnd) globalRouteRestartRequested = true
        globalRoutePaused = false
        SimulationRuntime.routePaused.value = false
        updateNotification()
        refreshUnifiedOverlay()
        globalRouteProfile?.let { profile ->
            scope.launch { RootBridge.setPaused(false, profile, globalCompletedSteps) }
        }
    }

    private fun pauseGlobalRouteFromOverlay() {
        globalRoutePaused = true
        SimulationRuntime.routePaused.value = true
        globalJoystickX = 0f
        globalJoystickY = 0f
        updateNotification()
        refreshUnifiedOverlay()
        globalRouteProfile?.let { profile ->
            scope.launch { RootBridge.setPaused(true, profile, globalCompletedSteps) }
        }
    }

    private fun showOverlayForGlobal() {
        ensureUnifiedOverlay(GLOBAL_TARGET)
    }

    private fun collectActiveRouteTargets(): List<String> = buildList {
        if (globalJob?.isActive == true || globalRoutePrepared) {
            add(GLOBAL_TARGET)
        }
        appSessions.values.forEach { session ->
            if (session.rule.mode == AppMockMode.ROUTE &&
                (session.state == AppSessionState.PREPARED ||
                    session.state == AppSessionState.RUNNING ||
                    session.state == AppSessionState.PAUSED ||
                    session.state == AppSessionState.FINISHED)
            ) {
                add(session.rule.packageName)
            }
        }
    }

    private fun isTargetValid(key: String): Boolean =
        if (key == GLOBAL_TARGET) {
            globalRouteProfile != null && globalRoutePoints.size >= 2
        } else {
            appSessions.containsKey(key)
        }

    private fun ensureUnifiedOverlay(selectKey: String): Boolean {
        val (mode, title) = resolveOverlayPresentation(selectKey) ?: return false
        synchronized(overlayLock) {
            overlayTargets.retainAll { it == selectKey || isTargetValid(it) }
            collectActiveRouteTargets().forEach { overlayTargets.add(it) }
            overlayTargets.add(selectKey)
        }
        overlayTargetKey = selectKey
        SimulationRuntime.overlayTargetKey.value = selectKey
        val existing = overlay
        if (existing?.isShowing == true) {
            refreshUnifiedOverlay()
            return true
        }
        val controller = RouteOverlayController(this, unifiedOverlayCallbacks)
        val shown = controller.show(
            mode = mode,
            title = title,
            startCollapsed = preferences.getBoolean("overlay_start_collapsed", true),
        )
        if (!shown) {
            synchronized(overlayLock) { overlayTargets.remove(selectKey) }
            overlayTargetKey = null
            SimulationRuntime.overlayTargetKey.value = null
            return false
        }
        overlay = controller
        refreshUnifiedOverlay()
        return true
    }

    private fun removeOverlayTarget(key: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { removeOverlayTarget(key) }
            return
        }
        val nextKey = synchronized(overlayLock) {
            overlayTargets.remove(key)
            if (overlayTargets.isEmpty()) null
            else if (overlayTargetKey == key) overlayTargets.first()
            else overlayTargetKey
        }
        if (nextKey == null) {
            dismissOverlay()
        } else {
            overlayTargetKey = nextKey
            SimulationRuntime.overlayTargetKey.value = nextKey
            refreshUnifiedOverlay()
        }
    }

    private fun resolveOverlayPresentation(key: String): Pair<RouteOverlayController.OverlayMode, String>? =
        if (key == GLOBAL_TARGET) {
            RouteOverlayController.OverlayMode.ROUTE to localized("全局路线", "Global route")
        } else {
            val session = appSessions[key] ?: return null
            val mode = if (session.rule.mode == AppMockMode.ROUTE) {
                RouteOverlayController.OverlayMode.ROUTE
            } else {
                RouteOverlayController.OverlayMode.FIXED
            }
            mode to session.rule.appLabel
        }

    private fun refreshUnifiedOverlay() {
        val controller = overlay ?: return
        val selected = overlayTargetKey ?: return
        val keysSnapshot = synchronized(overlayLock) {
            overlayTargets.retainAll { isTargetValid(it) }
            collectActiveRouteTargets().forEach { overlayTargets.add(it) }
            overlayTargets.toList()
        }
        if (keysSnapshot.isEmpty()) {
            dismissOverlay()
            return
        }
        val activeSelected = if (selected in keysSnapshot) selected else keysSnapshot.first().also {
            overlayTargetKey = it
            SimulationRuntime.overlayTargetKey.value = it
        }
        val items = keysSnapshot.mapNotNull { key ->
            if (key == GLOBAL_TARGET) {
                RouteOverlayController.TargetItem(
                    key = GLOBAL_TARGET,
                    label = localized("全局路线", "Global"),
                    running = globalJob?.isActive == true && !globalRoutePaused && !globalRouteAtEnd,
                )
            } else {
                val session = appSessions[key] ?: return@mapNotNull null
                RouteOverlayController.TargetItem(
                    key = key,
                    label = session.rule.appLabel,
                    running = session.state == AppSessionState.RUNNING || session.state == AppSessionState.FIXED,
                )
            }
        }
        val mode: RouteOverlayController.OverlayMode
        val title: String
        val state: RouteOverlayController.State
        val telemetry: String
        if (activeSelected == GLOBAL_TARGET) {
            mode = RouteOverlayController.OverlayMode.ROUTE
            title = localized("全局路线", "Global route")
            state = when {
                globalRouteAtEnd -> RouteOverlayController.State.FINISHED
                globalJob?.isActive != true && globalRoutePrepared -> RouteOverlayController.State.PREPARED
                globalJob?.isActive != true -> RouteOverlayController.State.READY
                globalRoutePaused -> RouteOverlayController.State.PAUSED
                else -> RouteOverlayController.State.RUNNING
            }
            val speedKmh = ((globalRuntimeProfile?.speedMetersPerSecond ?: 0.0) * globalRouteSpeedMultiplier * 3.6)
            val percent = (globalProgress * 100f).toInt().coerceIn(0, 100)
            telemetry = "%.1f km/h · %d%%".format(speedKmh, percent)
        } else {
            val session = appSessions[activeSelected] ?: return
            mode = if (session.rule.mode == AppMockMode.ROUTE) {
                RouteOverlayController.OverlayMode.ROUTE
            } else {
                RouteOverlayController.OverlayMode.FIXED
            }
            title = session.rule.appLabel
            state = session.state.toOverlayState()
            telemetry = if (session.rule.mode == AppMockMode.ROUTE) {
                val speedKmh = session.rule.speedMetersPerSecond * session.speedMultiplier * 3.6
                val percent = (session.progress * 100f).toInt().coerceIn(0, 100)
                "%.1f km/h · %d%%".format(speedKmh, percent)
            } else {
                val p = session.currentPoint ?: session.rule.fixedPoint
                if (p != null) "%.4f, %.4f".format(p.latitude, p.longitude) else localized("真实位置", "Real location")
            }
        }
        controller.updateTarget(mode, title, state, telemetry, items, activeSelected)
    }

    private fun updateGlobalOverlayTelemetry() {
        val controller = overlay ?: return
        if (overlayTargetKey != GLOBAL_TARGET) return
        val speedKmh = ((globalRuntimeProfile?.speedMetersPerSecond ?: 0.0) * globalRouteSpeedMultiplier * 3.6)
        val percent = (globalProgress * 100f).toInt().coerceIn(0, 100)
        controller.setTelemetry("%.1f km/h · %d%%".format(speedKmh, percent))
    }

    private fun updateAppOverlayTelemetry(session: AppSession) {
        val controller = overlay ?: return
        if (overlayTargetKey != session.rule.packageName) return
        if (session.rule.mode == AppMockMode.ROUTE) {
            val speedKmh = session.rule.speedMetersPerSecond * session.speedMultiplier * 3.6
            val percent = (session.progress * 100f).toInt().coerceIn(0, 100)
            controller.setTelemetry("%.1f km/h · %d%%".format(speedKmh, percent))
        } else {
            val p = session.currentPoint ?: session.rule.fixedPoint
            controller.setTelemetry(
                if (p != null) "%.4f, %.4f".format(p.latitude, p.longitude) else localized("真实位置", "Real location"),
            )
        }
    }

    private fun dismissOverlay() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { dismissOverlay() }
            return
        }
        synchronized(overlayLock) { overlayTargets.clear() }
        overlay?.dismiss()
        overlay = null
        overlayTargetKey = null
        SimulationRuntime.overlayTargetKey.value = null
    }

    private fun refreshWakeLock() {
        val needsWakeLock = globalJob?.isActive == true && SimulationRuntime.mode.value == SimulationMode.ROUTE ||
            appSessions.values.any { it.state == AppSessionState.RUNNING }
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:route-simulation")
            .also { wakeLock = it }
        if (needsWakeLock) {
            if (!lock.isHeld) lock.acquire()
        } else {
            if (lock.isHeld) lock.release()
            RootBridge.releaseIdleSession()
        }
    }

    private fun stopSelfIfIdle(startId: Int? = null) {
        val hasGlobal = SimulationRuntime.mode.value != SimulationMode.STOPPED || globalJob?.isActive == true
        val hasApps = appSessions.values.any {
            it.state == AppSessionState.FIXED ||
                it.state == AppSessionState.PREPARED ||
                it.state == AppSessionState.RUNNING ||
                it.state == AppSessionState.PAUSED ||
                it.state == AppSessionState.BYPASS
        }
        val hasOverlay = overlay?.isShowing == true
        if (!hasGlobal && !hasApps && !hasOverlay) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            if (startId != null) stopSelf(startId) else stopSelf()
        }
    }

    private fun offsetPoint(point: MapPoint, latitudeOffset: Double, longitudeOffset: Double): MapPoint =
        point.copy(
            latitude = (point.latitude + latitudeOffset).coerceIn(-90.0, 90.0),
            longitude = ((point.longitude + longitudeOffset + 540.0) % 360.0) - 180.0,
        )

    private fun AppSessionState.toOverlayState(): RouteOverlayController.State = when (this) {
        AppSessionState.READY, AppSessionState.IDLE -> RouteOverlayController.State.READY
        AppSessionState.PREPARED -> RouteOverlayController.State.PREPARED
        AppSessionState.RUNNING -> RouteOverlayController.State.RUNNING
        AppSessionState.PAUSED -> RouteOverlayController.State.PAUSED
        AppSessionState.FINISHED -> RouteOverlayController.State.FINISHED
        AppSessionState.FIXED, AppSessionState.BYPASS -> RouteOverlayController.State.RUNNING
    }

    private fun localized(chinese: String, english: String) = AppLanguageResolver.text(this, chinese, english)

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        runCatching { unregisterReceiver(foregroundEventReceiver) }
        dismissOverlay()
        wakeLock?.let { if (it.isHeld) it.release() }
        globalJob?.cancel()
        appSessions.values.forEach { it.job?.cancel() }
        appSessions.clear()
        // Do not wipe debug.atlasmock.* on OS process reclamation; explicit stop actions handle cleanup.
        SimulationRuntime.mode.value = SimulationMode.STOPPED
        SimulationRuntime.routePaused.value = false
        SimulationRuntime.activeAppStates.value = emptyMap()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val GLOBAL_TARGET = ""
        const val ACTION_FIXED = "dev.aclaniakea.atlasmock.FIXED"
        const val ACTION_ROUTE_PREPARE = "dev.aclaniakea.atlasmock.ROUTE_PREPARE"
        const val ACTION_ROUTE = "dev.aclaniakea.atlasmock.ROUTE"
        const val ACTION_ROUTE_PROFILE_UPDATE = "dev.aclaniakea.atlasmock.ROUTE_PROFILE_UPDATE"
        const val ACTION_STOP = "dev.aclaniakea.atlasmock.STOP"
        const val ACTION_STOP_ALL_APPS = "dev.aclaniakea.atlasmock.STOP_ALL_APPS"
        const val ACTION_STOP_ALL = "dev.aclaniakea.atlasmock.STOP_ALL"
        const val ACTION_OVERLAY_SHOW = "dev.aclaniakea.atlasmock.OVERLAY_SHOW"
        const val ACTION_OVERLAY_HIDE = "dev.aclaniakea.atlasmock.OVERLAY_HIDE"
        const val ACTION_SYNC_APP_RULES = "dev.aclaniakea.atlasmock.SYNC_APP_RULES"
        const val ACTION_APP_FOREGROUND = "dev.aclaniakea.atlasmock.APP_FOREGROUND"
        const val ACTION_APP_DIED = "dev.aclaniakea.atlasmock.APP_DIED"
        const val ACTION_APP_OVERLAY_SHOW = "dev.aclaniakea.atlasmock.APP_OVERLAY_SHOW"
        const val ACTION_APP_STOP = "dev.aclaniakea.atlasmock.APP_STOP"

        const val EXTRA_PACKAGE_NAME = "package_name"
        const val EXTRA_LATITUDES = "latitudes"
        const val EXTRA_LONGITUDES = "longitudes"
        const val EXTRA_LATITUDE = "latitude"
        const val EXTRA_LONGITUDE = "longitude"
        const val EXTRA_ALTITUDE = "altitude"
        const val EXTRA_SPEED = "speed"
        const val EXTRA_ACCURACY = "accuracy"
        const val EXTRA_BEARING = "bearing"
        const val EXTRA_NATURAL_VARIATION = "natural_variation"
        const val EXTRA_JITTER = "jitter"
        const val EXTRA_REWRITE_NETWORK = "rewrite_network"
        const val EXTRA_BLOCK_WIFI = "block_wifi"
        const val EXTRA_BLOCK_CELL = "block_cell"
        const val EXTRA_FORGE_GNSS = "forge_gnss"
        const val EXTRA_SATELLITES = "satellites"
        const val EXTRA_SYNTHESIZE_STEPS = "synthesize_steps"
        const val EXTRA_CADENCE = "cadence"
        const val EXTRA_ROUTE_UPDATE_INTERVAL = "route_update_interval"
        const val EXTRA_LOGGING = "logging"
        const val EXTRA_COORD_OFFSET = "coord_offset"
        const val EXTRA_LOOP = "loop"
        const val EXTRA_ROUTE_OVERLAY = "route_overlay"
        const val EXTRA_ROUTE_ALTITUDES = "route_altitudes"

        private const val CHANNEL_ID = "atlas_mock_running"
        private const val NOTIFICATION_ID = 2207

        @Volatile private var activeInstance: LocationSimulationService? = null
        private val mainHandler = Handler(Looper.getMainLooper())

        fun isRunning(): Boolean = activeInstance != null

        fun dispatchForegroundIfRunning(packageName: String): Boolean {
            val instance = activeInstance ?: return false
            mainHandler.post {
                if (activeInstance === instance) instance.handleAppForeground(packageName)
            }
            return true
        }

        fun dispatchAppDiedIfRunning(packageName: String): Boolean {
            val instance = activeInstance ?: return false
            mainHandler.post {
                if (activeInstance === instance) instance.handleAppDied(packageName)
            }
            return true
        }
    }
}

private fun Intent.profile() = MockProfile(
    point = MapPoint(
        getDoubleExtra(LocationSimulationService.EXTRA_LATITUDE, 0.0),
        getDoubleExtra(LocationSimulationService.EXTRA_LONGITUDE, 0.0),
    ),
    altitudeMeters = getDoubleExtra(LocationSimulationService.EXTRA_ALTITUDE, 80.0),
    speedMetersPerSecond = getDoubleExtra(LocationSimulationService.EXTRA_SPEED, 1.4),
    accuracyMeters = getFloatExtra(LocationSimulationService.EXTRA_ACCURACY, 8f),
    bearingDegrees = getFloatExtra(LocationSimulationService.EXTRA_BEARING, 0f),
    naturalVariationEnabled = getBooleanExtra(LocationSimulationService.EXTRA_NATURAL_VARIATION, false),
    jitterMeters = getFloatExtra(LocationSimulationService.EXTRA_JITTER, 0f),
    rewriteNetworkSources = getBooleanExtra(LocationSimulationService.EXTRA_REWRITE_NETWORK, true),
    blockWifiSignals = getBooleanExtra(LocationSimulationService.EXTRA_BLOCK_WIFI, true),
    blockCellSignals = getBooleanExtra(LocationSimulationService.EXTRA_BLOCK_CELL, true),
    forgeGnssStatus = getBooleanExtra(LocationSimulationService.EXTRA_FORGE_GNSS, true),
    satelliteCount = getIntExtra(LocationSimulationService.EXTRA_SATELLITES, 24),
    synthesizeSteps = getBooleanExtra(LocationSimulationService.EXTRA_SYNTHESIZE_STEPS, true),
    cadenceStepsPerMinute = getFloatExtra(LocationSimulationService.EXTRA_CADENCE, 108f),
    routeUpdateIntervalMillis = getIntExtra(LocationSimulationService.EXTRA_ROUTE_UPDATE_INTERVAL, 500).coerceIn(200, 2_000),
    loggingEnabled = getBooleanExtra(LocationSimulationService.EXTRA_LOGGING, false),
    coordOffsetMode = CoordinateOffsetMode.fromWireValue(
        getIntExtra(LocationSimulationService.EXTRA_COORD_OFFSET, 0),
    ),
)

private fun Intent.routePoints(): List<MapPoint> {
    val latitudes = getDoubleArrayExtra(LocationSimulationService.EXTRA_LATITUDES) ?: return emptyList()
    val longitudes = getDoubleArrayExtra(LocationSimulationService.EXTRA_LONGITUDES) ?: return emptyList()
    return latitudes.zip(longitudes).map { (latitude, longitude) -> MapPoint(latitude, longitude) }
}

private fun Intent.routeAltitudes(): List<Double> =
    getDoubleArrayExtra(LocationSimulationService.EXTRA_ROUTE_ALTITUDES)?.toList().orEmpty()

private fun List<Double>.withFallback(fallback: Double, expectedSize: Int): List<Double> =
    if (size == expectedSize) map { it.coerceIn(-500.0, 20_000.0) } else List(expectedSize) { fallback }

private fun routeAltitude(altitudes: List<Double>, segmentIndex: Int, fraction: Double): Double {
    val start = altitudes.getOrElse(segmentIndex) { altitudes.lastOrNull() ?: 0.0 }
    val end = altitudes.getOrElse(segmentIndex + 1) { start }
    return start + (end - start) * fraction.coerceIn(0.0, 1.0)
}

package dev.aclaniakea.atlasmock.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import dev.aclaniakea.atlasmock.MainActivity
import dev.aclaniakea.atlasmock.model.MapPoint
import dev.aclaniakea.atlasmock.model.MockProfile
import dev.aclaniakea.atlasmock.overlay.RouteOverlayController
import dev.aclaniakea.atlasmock.root.RootBridge
import dev.aclaniakea.atlasmock.util.AppLanguageResolver
import dev.aclaniakea.atlasmock.route.RouteInterpolator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.atan2
import kotlin.math.hypot

class LocationSimulationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var simulationJob: Job? = null
    private var overlay: RouteOverlayController? = null
    @Volatile private var routePaused = false
    @Volatile private var routeAtEnd = false
    @Volatile private var routeRestartRequested = false
    @Volatile private var joystickX = 0f
    @Volatile private var joystickY = 0f
    @Volatile private var completedSteps = 0f
    @Volatile private var routePrepared = false
    private var activeRouteProfile: MockProfile? = null
    @Volatile private var runtimeRouteProfile: MockProfile? = null
    private var activeRoutePoints: List<MapPoint> = emptyList()
    private var activeRouteAltitudes: List<Double> = emptyList()
    private var activeRouteLoop = false
    private var routeWakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, localized("虚拟定位运行状态", "Mock location status"), NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.refreshTheme()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopSimulation()
            ACTION_OVERLAY_SHOW -> {
                if (activeRouteProfile != null && activeRoutePoints.size >= 2) showRouteOverlay()
                else stopSelf(startId)
            }
            ACTION_OVERLAY_HIDE -> {
                dismissOverlay()
                if (simulationJob?.isActive != true) stopSelf(startId)
            }
            ACTION_FIXED -> startFixed(intent.profile())
            ACTION_ROUTE_PREPARE -> prepareRoute(
                intent.profile(),
                intent.routePoints(),
                intent.routeAltitudes(),
                intent.getBooleanExtra(EXTRA_LOOP, false),
            )
            ACTION_ROUTE -> startRoute(
                intent.profile(),
                intent.routePoints(),
                intent.routeAltitudes(),
                intent.getBooleanExtra(EXTRA_LOOP, false),
                intent.getBooleanExtra(EXTRA_ROUTE_OVERLAY, false),
            )
            ACTION_ROUTE_PROFILE_UPDATE -> updatePausedRouteProfile(intent.profile())
            null -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startFixed(profile: MockProfile) {
        simulationJob?.cancel()
        releaseRouteWakeLock()
        activeRouteProfile = null
        runtimeRouteProfile = null
        activeRoutePoints = emptyList()
        activeRouteAltitudes = emptyList()
        routePrepared = false
        SimulationRuntime.routePaused.value = false
        dismissOverlay()
        startForeground(NOTIFICATION_ID, notification((if (isEnglish()) "Fixed location · %.5f, %.5f" else "固定位置 · %.5f, %.5f").format(profile.point.latitude, profile.point.longitude)))
        SimulationRuntime.mode.value = dev.aclaniakea.atlasmock.model.SimulationMode.FIXED
        simulationJob = scope.launch {
            RootBridge.enable(profile).onFailure { stopSelf() }
        }
    }

    private fun prepareRoute(profile: MockProfile, points: List<MapPoint>, altitudes: List<Double>, loop: Boolean) {
        if (points.size < 2) return
        if (simulationJob?.isActive == true) {
            showRouteOverlay()
            return
        }
        activeRouteProfile = profile
        runtimeRouteProfile = profile
        activeRoutePoints = points
        activeRouteAltitudes = altitudes.withFallback(profile.altitudeMeters, points.size)
        activeRouteLoop = loop
        routePrepared = false
        routePaused = true
        SimulationRuntime.routePaused.value = true
        routeAtEnd = false
        routeRestartRequested = false
        startForeground(NOTIFICATION_ID, notification(localized("路线已就绪", "Route ready")))
        showRouteOverlay()
        overlay?.setState(RouteOverlayController.State.READY)
    }

    private fun startRoute(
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
        simulationJob?.cancel()
        activeRouteProfile = profile
        runtimeRouteProfile = profile
        activeRoutePoints = points
        activeRouteAltitudes = routeAltitudes
        activeRouteLoop = loop
        routePrepared = true
        routePaused = false
        SimulationRuntime.routePaused.value = false
        routeAtEnd = false
        routeRestartRequested = false
        joystickX = 0f
        joystickY = 0f
        completedSteps = 0f
        startForeground(NOTIFICATION_ID, notification(localized("路线模拟中", "Route simulation running")))
        acquireRouteWakeLock()
        SimulationRuntime.mode.value = dev.aclaniakea.atlasmock.model.SimulationMode.ROUTE
        if (showOverlay) showRouteOverlay() else dismissOverlay()
        simulationJob = scope.launch {
            var segmentIndex = 0
            var distanceInSegment = 0.0
            var currentPoint = points.first()
            var latitudeOffset = 0.0
            var longitudeOffset = 0.0
            var lastTick = SystemClock.elapsedRealtime()
            RootBridge.enable(profile.copy(
                point = currentPoint,
                altitudeMeters = traversalAltitudes.first(),
                bearingDegrees = RouteInterpolator.bearingDegrees(traversalPoints[0], traversalPoints[1]),
            ))
            while (isActive) {
                val routeProfile = runtimeRouteProfile ?: profile
                delay(routeProfile.routeUpdateIntervalMillis.toLong())
                val now = SystemClock.elapsedRealtime()
                val elapsedSeconds = ((now - lastTick).coerceIn(0L, 1_000L)) / 1_000.0
                lastTick = now

                if (routeRestartRequested) {
                    routeRestartRequested = false
                    routeAtEnd = false
                    segmentIndex = 0
                    distanceInSegment = 0.0
                    currentPoint = traversalPoints.first()
                    latitudeOffset = 0.0
                    longitudeOffset = 0.0
                    completedSteps = 0f
                    RootBridge.enable(profile.copy(point = currentPoint, altitudeMeters = traversalAltitudes.first()))
                }
                if (routePaused) continue

                // 0 km/h is a valid general-simulation value: keep the prepared location
                // stable instead of silently advancing at a minimum walking speed.
                if (routeProfile.speedMetersPerSecond <= 0.0) continue

                if (routeProfile.synthesizeSteps) {
                    completedSteps += (elapsedSeconds * routeProfile.cadenceStepsPerMinute / 60.0).toFloat()
                }
                val x = joystickX
                val y = joystickY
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
                    RootBridge.update(routeProfile.copy(
                        point = currentPoint,
                        altitudeMeters = routeAltitude(traversalAltitudes, segmentIndex, 0.0),
                        bearingDegrees = bearing,
                    ))
                    continue
                }

                var remaining = routeProfile.speedMetersPerSecond * elapsedSeconds
                while (remaining > 0.0 && !routeAtEnd) {
                    val start = traversalPoints[segmentIndex]
                    val end = traversalPoints[segmentIndex + 1]
                    val segmentDistance = RouteInterpolator.distanceMeters(start, end)
                    if (segmentDistance <= 0.01) {
                        segmentIndex++
                    } else {
                        val available = segmentDistance - distanceInSegment
                        if (remaining < available) {
                            distanceInSegment += remaining
                            remaining = 0.0
                        } else {
                            remaining -= available
                            segmentIndex++
                            distanceInSegment = 0.0
                        }
                    }
                    if (segmentIndex >= traversalPoints.lastIndex) {
                        if (loop) {
                            segmentIndex = 0
                            distanceInSegment = 0.0
                        } else {
                            routeAtEnd = true
                            currentPoint = offsetPoint(traversalPoints.last(), latitudeOffset, longitudeOffset)
                        }
                    }
                }
                if (routeAtEnd) {
                    RootBridge.update(routeProfile.copy(
                        point = currentPoint,
                        altitudeMeters = traversalAltitudes.last(),
                        speedMetersPerSecond = 0.0,
                    ))
                    routePaused = true
                    SimulationRuntime.routePaused.value = true
                    RootBridge.setPaused(true, profile, completedSteps)
                    overlay?.setState(RouteOverlayController.State.FINISHED)
                    getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION_ID, notification(localized("已到达终点", "Reached destination")))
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
                val bearing = RouteInterpolator.bearingDegrees(segmentStart, segmentEnd)
                RootBridge.update(routeProfile.copy(
                    point = currentPoint,
                    altitudeMeters = routeAltitude(traversalAltitudes, segmentIndex, distanceInSegment / segmentDistance),
                    bearingDegrees = bearing,
                ))
            }
        }
        overlay?.setState(RouteOverlayController.State.RUNNING)
    }

    private fun showRouteOverlay() {
        dismissOverlay()
        overlay = RouteOverlayController(this, object : RouteOverlayController.Callbacks {
            override fun onPrepare() {
                if (simulationJob?.isActive == true) return
                val profile = activeRouteProfile ?: return
                val points = activeRoutePoints
                if (points.size < 2) return
                scope.launch {
                    val startProfile = profile.copy(
                        point = points.first(),
                        speedMetersPerSecond = 0.0,
                        bearingDegrees = RouteInterpolator.bearingDegrees(points[0], points[1]),
                    )
                    RootBridge.enable(startProfile).onSuccess {
                        RootBridge.setPaused(true, profile, 0f)
                        routePrepared = true
                        SimulationRuntime.mode.value = dev.aclaniakea.atlasmock.model.SimulationMode.ROUTE
                        SimulationRuntime.routePaused.value = true
                        overlay?.setState(RouteOverlayController.State.PREPARED)
                        getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION_ID, notification(localized("已到路线起点", "At route start")))
                    }.onFailure {
                        overlay?.setState(RouteOverlayController.State.READY)
                    }
                }
            }

            override fun onResume() {
                if (simulationJob?.isActive != true) {
                    if (!routePrepared) return
                    val profile = activeRouteProfile ?: return
                    val points = activeRoutePoints
                    if (points.size >= 2) startRoute(profile, points, activeRouteAltitudes, activeRouteLoop, true)
                    return
                }
                if (routeAtEnd) routeRestartRequested = true
                routePaused = false
                SimulationRuntime.routePaused.value = false
                overlay?.setState(RouteOverlayController.State.RUNNING)
                activeRouteProfile?.let { profile ->
                    scope.launch { RootBridge.setPaused(false, profile, completedSteps) }
                }
            }

            override fun onPause() {
                routePaused = true
                SimulationRuntime.routePaused.value = true
                joystickX = 0f
                joystickY = 0f
                overlay?.setState(RouteOverlayController.State.PAUSED)
                activeRouteProfile?.let { profile ->
                    scope.launch { RootBridge.setPaused(true, profile, completedSteps) }
                }
            }

            override fun onStop() = stopSimulation()

            override fun onClose() {
                dismissOverlay()
                if (simulationJob?.isActive != true) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }

            override fun onOpenApp() {
                startActivity(
                    Intent(this@LocationSimulationService, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                )
            }

            override fun onJoystick(x: Float, y: Float) {
                joystickX = x
                joystickY = y
            }
        }).also { controller ->
            if (controller.show()) {
                controller.setState(
                    when {
                        routeAtEnd -> RouteOverlayController.State.FINISHED
                        simulationJob?.isActive != true && routePrepared -> RouteOverlayController.State.PREPARED
                        simulationJob?.isActive != true -> RouteOverlayController.State.READY
                        routePaused -> RouteOverlayController.State.PAUSED
                        else -> RouteOverlayController.State.RUNNING
                    }
                )
            }
        }
    }

    private fun offsetPoint(point: MapPoint, latitudeOffset: Double, longitudeOffset: Double): MapPoint =
        point.copy(
            latitude = (point.latitude + latitudeOffset).coerceIn(-90.0, 90.0),
            longitude = ((point.longitude + longitudeOffset + 540.0) % 360.0) - 180.0,
        )

    private fun updatePausedRouteProfile(profile: MockProfile) {
        if (activeRouteProfile == null || !routePaused) return
        activeRouteProfile = profile
        runtimeRouteProfile = profile
    }

    private fun dismissOverlay() {
        overlay?.dismiss()
        overlay = null
    }

    private fun acquireRouteWakeLock() {
        val lock = routeWakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:route-simulation")
            .also { routeWakeLock = it }
        if (!lock.isHeld) lock.acquire()
    }

    private fun releaseRouteWakeLock() {
        routeWakeLock?.let { lock -> if (lock.isHeld) lock.release() }
    }

    private fun stopSimulation() {
        simulationJob?.cancel()
        dismissOverlay()
        activeRouteProfile = null
        runtimeRouteProfile = null
        activeRoutePoints = emptyList()
        routePrepared = false
        SimulationRuntime.routePaused.value = false
        releaseRouteWakeLock()
        scope.launch {
            RootBridge.disable()
            SimulationRuntime.mode.value = dev.aclaniakea.atlasmock.model.SimulationMode.STOPPED
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun notification(text: String) = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_menu_mylocation)
        .setContentTitle("Atlas Mock")
        .setContentText(text)
        .setOngoing(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        )
        .addAction(0, localized("停止", "Stop"), PendingIntent.getService(
            this, 1, Intent(this, LocationSimulationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        ))
        .build()

    private fun isEnglish() = AppLanguageResolver.isEnglish(this)
    private fun localized(chinese: String, english: String) = AppLanguageResolver.text(this, chinese, english)

    override fun onDestroy() {
        dismissOverlay()
        releaseRouteWakeLock()
        RootBridge.disableBlocking()
        SimulationRuntime.mode.value = dev.aclaniakea.atlasmock.model.SimulationMode.STOPPED
        SimulationRuntime.routePaused.value = false
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_FIXED = "dev.aclaniakea.atlasmock.FIXED"
        const val ACTION_ROUTE_PREPARE = "dev.aclaniakea.atlasmock.ROUTE_PREPARE"
        const val ACTION_ROUTE = "dev.aclaniakea.atlasmock.ROUTE"
        const val ACTION_ROUTE_PROFILE_UPDATE = "dev.aclaniakea.atlasmock.ROUTE_PROFILE_UPDATE"
        const val ACTION_STOP = "dev.aclaniakea.atlasmock.STOP"
        const val ACTION_OVERLAY_SHOW = "dev.aclaniakea.atlasmock.OVERLAY_SHOW"
        const val ACTION_OVERLAY_HIDE = "dev.aclaniakea.atlasmock.OVERLAY_HIDE"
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
        const val EXTRA_LOOP = "loop"
        const val EXTRA_ROUTE_OVERLAY = "route_overlay"
        const val EXTRA_ROUTE_ALTITUDES = "route_altitudes"
        private const val CHANNEL_ID = "atlas_mock_running"
        private const val NOTIFICATION_ID = 2207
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
    routeUpdateIntervalMillis = getIntExtra(LocationSimulationService.EXTRA_ROUTE_UPDATE_INTERVAL, 100).coerceIn(50, 1_000),
    loggingEnabled = getBooleanExtra(LocationSimulationService.EXTRA_LOGGING, false),
)

private fun Intent.routePoints(): List<MapPoint> {
    val latitudes = getDoubleArrayExtra(LocationSimulationService.EXTRA_LATITUDES) ?: return emptyList()
    val longitudes = getDoubleArrayExtra(LocationSimulationService.EXTRA_LONGITUDES) ?: return emptyList()
    return latitudes.zip(longitudes).map { (latitude, longitude) -> MapPoint(latitude, longitude) }
}

private fun Intent.routeAltitudes(): List<Double> = getDoubleArrayExtra(LocationSimulationService.EXTRA_ROUTE_ALTITUDES)?.toList().orEmpty()

private fun List<Double>.withFallback(fallback: Double, expectedSize: Int): List<Double> =
    if (size == expectedSize) map { it.coerceIn(-500.0, 20_000.0) } else List(expectedSize) { fallback }

private fun routeAltitude(altitudes: List<Double>, segmentIndex: Int, fraction: Double): Double {
    val start = altitudes.getOrElse(segmentIndex) { altitudes.lastOrNull() ?: 0.0 }
    val end = altitudes.getOrElse(segmentIndex + 1) { start }
    return start + (end - start) * fraction.coerceIn(0.0, 1.0)
}

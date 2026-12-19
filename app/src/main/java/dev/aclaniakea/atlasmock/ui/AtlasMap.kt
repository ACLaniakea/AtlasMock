package dev.aclaniakea.atlasmock.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.BitmapDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import android.os.CancellationSignal
import android.os.Looper
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import dev.aclaniakea.atlasmock.model.MapPoint
import dev.aclaniakea.atlasmock.model.MapStyle
import dev.aclaniakea.atlasmock.util.AppLanguageResolver
import dev.aclaniakea.atlasmock.util.IpLocationLookup
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.hypot

@Composable
fun AtlasMap(
    selected: MapPoint,
    route: List<MapPoint>,
    closeRoute: Boolean = false,
    style: MapStyle = MapStyle.STREET,
    onTap: (MapPoint) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val density = context.resources.displayMetrics.density
    val tapLabel = AppLanguageResolver.text(context, "地图选点", "Map pin")
    val realLocationTitle = AppLanguageResolver.text(context, "真实位置", "Real location")
    val realLocationDesc = AppLanguageResolver.text(context, "设备定位", "Device location")
    val locateDesc = AppLanguageResolver.text(context, "回到真实位置", "Locate real position")
    val latestTapLabel by rememberUpdatedState(tapLabel)
    val latestTap by rememberUpdatedState(onTap)

    val markerIcon = remember(colors.primary, colors.onPrimary, density) {
        mapMarker(context, colors.primary.toArgb(), colors.onPrimary.toArgb(), pin = true)
    }
    val deviceIcon = remember(colors.tertiary, colors.onTertiary, density) {
        mapMarker(context, colors.tertiary.toArgb(), colors.onTertiary.toArgb(), pin = false)
    }

    var mapView by remember { mutableStateOf<MapView?>(null) }
    var lastSelected by remember { mutableStateOf<MapPoint?>(null) }
    var lastStyle by remember { mutableStateOf<MapStyle?>(null) }
    var lastOverlayKey by remember { mutableStateOf<Any?>(null) }
    var realLocation by remember { mutableStateOf<Location?>(null) }
    var locating by remember { mutableStateOf(false) }
    var activeCancel by remember { mutableStateOf<(() -> Unit)?>(null) }

    LaunchedEffect(Unit) { realLocation = latestKnownLocation(context) }

    fun triggerLocate() {
        val map = mapView ?: return
        activeCancel?.invoke()
        activeCancel = centerOnDevice(
            context = context,
            map = map,
            onLocatingChanged = { locating = it },
            onLocation = { location -> realLocation = location },
        )
    }

    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            granted[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        ) {
            triggerLocate()
        } else {
            Toast.makeText(
                context,
                AppLanguageResolver.text(
                    context,
                    "需要定位权限才能获取真实位置",
                    "Location permission is required to locate device",
                ),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    Box(modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = {
                MapView(context).apply {
                    setTileSource(tileSource(style))
                    lastStyle = style
                    setMultiTouchControls(true)
                    minZoomLevel = 3.0
                    maxZoomLevel = 20.0
                    controller.setZoom(15.0)
                    controller.setCenter(GeoPoint(selected.latitude, selected.longitude))
                    var downX = 0f
                    var downY = 0f
                    setOnTouchListener { view, event ->
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y }
                            MotionEvent.ACTION_UP -> if (hypot(event.x - downX, event.y - downY) < 20f) {
                                view.performClick()
                                val point = projection.fromPixels(event.x.toInt(), event.y.toInt()) as GeoPoint
                                latestTap(MapPoint(point.latitude, point.longitude, latestTapLabel))
                            }
                        }
                        false
                    }
                    mapView = this
                }
            },
            update = { map ->
                if (lastStyle != style) {
                    map.setTileSource(tileSource(style))
                    lastStyle = style
                }
                if (lastSelected?.latitude != selected.latitude || lastSelected?.longitude != selected.longitude) {
                    map.controller.animateTo(GeoPoint(selected.latitude, selected.longitude))
                    lastSelected = selected
                }
                val primaryArgb = colors.primary.toArgb()
                val realLat = realLocation?.latitude
                val realLon = realLocation?.longitude
                val overlayKey = listOf(selected.latitude, selected.longitude, selected.name, route, closeRoute, realLat, realLon, primaryArgb)
                if (overlayKey != lastOverlayKey) {
                    lastOverlayKey = overlayKey
                    map.overlays.removeAll { it is Marker || it is Polyline }
                    route.takeIf { it.size >= 2 }?.let { points ->
                        map.overlays.add(Polyline().apply {
                            val displayPoints = if (closeRoute) points + points.first() else points
                            setPoints(displayPoints.map { GeoPoint(it.latitude, it.longitude) })
                            outlinePaint.color = primaryArgb
                            outlinePaint.strokeWidth = 4f * density
                        })
                    }
                    val markers = if (route.isEmpty()) listOf(selected) else route
                    markers.forEachIndexed { index, point ->
                        map.overlays.add(Marker(map).apply {
                            position = GeoPoint(point.latitude, point.longitude)
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                            title = if (route.isEmpty()) point.name else "路线点 ${index + 1}"
                            icon = markerIcon
                        })
                    }
                    realLocation?.let { location ->
                        map.overlays.add(Marker(map).apply {
                            position = GeoPoint(location.latitude, location.longitude)
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                            title = realLocationTitle
                            subDescription = realLocationDesc
                            icon = deviceIcon
                        })
                    }
                    map.invalidate()
                }
            },
        )
        Surface(
            modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
            color = colors.surfaceContainerHigh,
            contentColor = colors.onSurface,
            shape = MaterialTheme.shapes.medium,
            shadowElevation = 2.dp,
        ) {
            IconButton(
                enabled = !locating,
                onClick = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        triggerLocate()
                    } else {
                        locationPermission.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            ),
                        )
                    }
                },
            ) {
                if (locating) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Outlined.MyLocation, contentDescription = locateDesc)
                }
            }
        }
        Surface(
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
            color = colors.surfaceContainerHigh,
            contentColor = colors.onSurfaceVariant,
            shape = MaterialTheme.shapes.extraSmall,
        ) {
            Text(
                if (style == MapStyle.SATELLITE) "© Esri World Imagery" else "© OpenStreetMap contributors",
                Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }

    DisposableEffect(Unit) {
        mapView?.onResume()
        onDispose {
            activeCancel?.invoke()
            activeCancel = null
            mapView?.onPause()
            mapView?.onDetach()
        }
    }
}

/** Theme-aware pins keep map UI consistent with both static and wallpaper colors. */
private fun mapMarker(context: Context, fill: Int, content: Int, pin: Boolean): BitmapDrawable {
    val density = context.resources.displayMetrics.density
    val width = if (pin) 36f else 24f
    val height = if (pin) 44f else 24f
    val bitmap = Bitmap.createBitmap((width * density).toInt(), (height * density).toInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap).apply { scale(density, density) }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    if (pin) {
        val shape = Path().apply {
            moveTo(18f, 43f)
            cubicTo(14f, 37f, 2f, 26f, 2f, 18f)
            cubicTo(2f, -3f, 34f, -3f, 34f, 18f)
            cubicTo(34f, 26f, 22f, 37f, 18f, 43f)
            close()
        }
        paint.color = fill
        canvas.drawPath(shape, paint)
        paint.color = content
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f
        canvas.drawPath(shape, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(18f, 17f, 6f, paint)
    } else {
        paint.color = content
        canvas.drawCircle(12f, 12f, 11f, paint)
        paint.color = fill
        canvas.drawCircle(12f, 12f, 8f, paint)
    }
    return BitmapDrawable(context.resources, bitmap)
}

private fun tileSource(style: MapStyle) = when (style) {
    MapStyle.STREET -> TileSourceFactory.MAPNIK
    MapStyle.SATELLITE -> EsriWorldImagery
}

private object EsriWorldImagery : OnlineTileSourceBase(
    "EsriWorldImagery",
    0,
    19,
    256,
    ".jpg",
    arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/"),
) {
    override fun getTileURLString(pMapTileIndex: Long): String =
        "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/" +
            "${MapTileIndex.getZoom(pMapTileIndex)}/${MapTileIndex.getY(pMapTileIndex)}/${MapTileIndex.getX(pMapTileIndex)}"
}

private fun supportedProviders(manager: LocationManager, includePassive: Boolean): List<String> = buildList {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
    add(LocationManager.NETWORK_PROVIDER)
    add(LocationManager.GPS_PROVIDER)
    if (includePassive) add(LocationManager.PASSIVE_PROVIDER)
}.filter { provider ->
    runCatching { manager.allProviders.contains(provider) }.getOrDefault(false)
}

private fun isAtlasMockLocation(location: Location): Boolean =
    runCatching { location.extras?.getBoolean("atlasmock.active", false) == true }.getOrDefault(false)

private fun centerOnDevice(
    context: Context,
    map: MapView,
    onLocatingChanged: (Boolean) -> Unit,
    onLocation: (Location) -> Unit,
): (() -> Unit)? {
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && !runCatching { manager.isLocationEnabled }.getOrDefault(true)) {
        Toast.makeText(
            context,
            AppLanguageResolver.text(
                context,
                "请先开启系统位置信息",
                "Enable system location services first",
            ),
            Toast.LENGTH_SHORT,
        ).show()
        return null
    }

    val hasFineLocation = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val fallback = supportedProviders(manager, includePassive = true)
        .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
        .filterNot(::isAtlasMockLocation)
        .maxByOrNull { it.time }

    var bestLocation: Location? = null
    val movedOnce = AtomicBoolean(false)
    val finished = AtomicBoolean(false)
    val cancelled = AtomicBoolean(false)

    fun applyLocation(location: Location) {
        if (cancelled.get() || isAtlasMockLocation(location)) return
        val currentBest = bestLocation
        val shouldApply = currentBest == null ||
            !movedOnce.get() ||
            location.accuracy < currentBest.accuracy
        if (!shouldApply) return
        bestLocation = location
        movedOnce.set(true)
        onLocation(location)
        map.post { map.controller.animateTo(GeoPoint(location.latitude, location.longitude)) }
    }

    fallback?.let(::applyLocation)

    fun tryIpFallback() {
        if (cancelled.get() || movedOnce.get()) {
            onLocatingChanged(false)
            return
        }
        thread(name = "AtlasMock-IpLocate", isDaemon = true) {
            val result = IpLocationLookup.lookup()
            map.post {
                onLocatingChanged(false)
                if (cancelled.get() || movedOnce.get()) return@post
                result.fold(
                    onSuccess = { (lat, lon) ->
                        val ipLocation = Location("ip").apply {
                            latitude = lat
                            longitude = lon
                            accuracy = 2500f
                            time = System.currentTimeMillis()
                        }
                        applyLocation(ipLocation)
                        Toast.makeText(
                            context,
                            AppLanguageResolver.text(
                                context,
                                "室内无 GPS/网络定位信号，已按 IP 粗略定位",
                                "No GPS/network fix indoors; centered via approximate IP location",
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                    onFailure = {
                        Toast.makeText(
                            context,
                            AppLanguageResolver.text(
                                context,
                                "暂时无法获取当前真实位置，请检查定位开关或网络",
                                "Could not determine real location; check location settings or network",
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                )
            }
        }
    }

    val candidateProviders = supportedProviders(manager, includePassive = false)
        .filter { provider -> hasFineLocation || provider != LocationManager.GPS_PROVIDER }
        .filter { provider -> runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false) }

    if (candidateProviders.isEmpty()) {
        if (!movedOnce.get()) {
            onLocatingChanged(true)
            tryIpFallback()
        }
        return { cancelled.set(true); onLocatingChanged(false) }
    }

    // Use a dedicated CancellationSignal per provider so listeners do not overwrite each other.
    val signals = candidateProviders.map { CancellationSignal() }
    val remaining = AtomicInteger(candidateProviders.size)

    fun cancelAllSignals() {
        signals.forEach { signal -> runCatching { signal.cancel() } }
    }

    lateinit var timeoutRunnable: Runnable

    fun finishProviders() {
        if (!finished.compareAndSet(false, true)) return
        map.removeCallbacks(timeoutRunnable)
        cancelAllSignals()
        if (!movedOnce.get() && !cancelled.get()) {
            tryIpFallback()
        } else {
            onLocatingChanged(false)
        }
    }

    onLocatingChanged(true)
    timeoutRunnable = Runnable { finishProviders() }
    map.postDelayed(timeoutRunnable, 6_000L)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        candidateProviders.forEachIndexed { index, provider ->
            val signal = signals[index]
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val request = LocationRequest.Builder(0L)
                        .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
                        .build()
                    manager.getCurrentLocation(provider, request, signal, context.mainExecutor) { location ->
                        if (location != null) applyLocation(location)
                        if (remaining.decrementAndGet() <= 0) finishProviders()
                    }
                } else {
                    manager.getCurrentLocation(provider, signal, context.mainExecutor) { location ->
                        if (location != null) applyLocation(location)
                        if (remaining.decrementAndGet() <= 0) finishProviders()
                    }
                }
            } catch (_: Throwable) {
                if (remaining.decrementAndGet() <= 0) finishProviders()
            }
        }
    } else {
        candidateProviders.forEach { provider ->
            try {
                @Suppress("DEPRECATION")
                manager.requestSingleUpdate(
                    provider,
                    object : LocationListener {
                        override fun onLocationChanged(location: Location) {
                            applyLocation(location)
                            if (remaining.decrementAndGet() <= 0) finishProviders()
                        }
                    },
                    Looper.getMainLooper(),
                )
            } catch (_: Throwable) {
                if (remaining.decrementAndGet() <= 0) finishProviders()
            }
        }
    }

    return {
        cancelled.set(true)
        map.removeCallbacks(timeoutRunnable)
        cancelAllSignals()
        onLocatingChanged(false)
    }
}

private fun latestKnownLocation(context: Context): Location? {
    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!granted) return null
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    return supportedProviders(manager, includePassive = true)
        .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
        .filterNot(::isAtlasMockLocation)
        .maxByOrNull { it.time }
}

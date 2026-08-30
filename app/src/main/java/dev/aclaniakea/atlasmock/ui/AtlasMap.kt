package dev.aclaniakea.atlasmock.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.view.MotionEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MyLocation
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import dev.aclaniakea.atlasmock.model.MapPoint
import dev.aclaniakea.atlasmock.model.MapStyle
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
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
    val latestTap by rememberUpdatedState(onTap)
    var mapView by remember { mutableStateOf<MapView?>(null) }
    var lastSelected by remember { mutableStateOf<MapPoint?>(null) }
    var realLocation by remember { mutableStateOf<Location?>(null) }
    LaunchedEffect(Unit) { realLocation = latestKnownLocation(context) }
    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true || granted[Manifest.permission.ACCESS_COARSE_LOCATION] == true) {
            mapView?.let { centerOnDevice(context, it) { location -> realLocation = location } }
        }
    }

    Box(modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = {
                MapView(context).apply {
                    setTileSource(tileSource(style))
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
                                latestTap(MapPoint(point.latitude, point.longitude, "地图选点"))
                            }
                        }
                        false
                    }
                    mapView = this
                }
            },
            update = { map ->
                map.setTileSource(tileSource(style))
                if (lastSelected?.latitude != selected.latitude || lastSelected?.longitude != selected.longitude) {
                    map.controller.animateTo(GeoPoint(selected.latitude, selected.longitude))
                    lastSelected = selected
                }
                map.overlays.removeAll { it is Marker || it is Polyline }
                route.takeIf { it.size >= 2 }?.let { points ->
                    map.overlays.add(Polyline().apply {
                        val displayPoints = if (closeRoute) points + points.first() else points
                        setPoints(displayPoints.map { GeoPoint(it.latitude, it.longitude) })
                        outlinePaint.color = Color.rgb(30, 100, 210)
                        outlinePaint.strokeWidth = 8f
                    })
                }
                val markers = if (route.isEmpty()) listOf(selected) else route
                markers.forEachIndexed { index, point ->
                    map.overlays.add(Marker(map).apply {
                        position = GeoPoint(point.latitude, point.longitude)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                        title = if (route.isEmpty()) point.name else "路线点 ${index + 1}"
                    })
                }
                realLocation?.let { location ->
                    map.overlays.add(Marker(map).apply {
                        position = GeoPoint(location.latitude, location.longitude)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        title = "真实位置"
                        subDescription = "设备定位"
                        icon = context.getDrawable(android.R.drawable.ic_menu_mylocation)
                    })
                }
                map.invalidate()
            },
        )
        Surface(
            modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            shape = MaterialTheme.shapes.medium,
            shadowElevation = 2.dp,
        ) {
            IconButton(onClick = {
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                if (granted) mapView?.let { centerOnDevice(context, it) { location -> realLocation = location } }
                else locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }) {
                Icon(Icons.Outlined.MyLocation, contentDescription = "回到真实位置")
            }
        }
        Surface(
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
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
        onDispose { mapView?.onPause(); mapView?.onDetach() }
    }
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

private fun centerOnDevice(context: android.content.Context, map: MapView, onLocation: (Location) -> Unit) {
    val manager = context.getSystemService(LocationManager::class.java) ?: return
    val hasFineLocation = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val fallback = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull { it.time }
    fun move(location: Location?) {
        location?.let {
            onLocation(it)
            map.post { map.controller.setCenter(GeoPoint(it.latitude, it.longitude)) }
        }
    }
    // A cached network/passive fix is generally available immediately. Center on it first,
    // then replace it with a fresher fix when the provider responds.
    move(fallback)
    try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val cancellation = CancellationSignal()
            val provider = if (hasFineLocation) LocationManager.GPS_PROVIDER else LocationManager.NETWORK_PROVIDER
            manager.getCurrentLocation(provider, cancellation, context.mainExecutor) { move(it ?: fallback) }
        } else {
            move(fallback)
        }
    } catch (_: SecurityException) {
        move(fallback)
    } catch (_: IllegalArgumentException) {
        move(fallback)
    }
}

private fun latestKnownLocation(context: android.content.Context): Location? {
    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!granted) return null
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull { it.time }
}

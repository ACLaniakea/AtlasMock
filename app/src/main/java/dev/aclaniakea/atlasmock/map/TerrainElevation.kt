package dev.aclaniakea.atlasmock.map

import dev.aclaniakea.atlasmock.model.MapPoint
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale

/** Terrain height above mean sea level for virtual coordinates. */
object TerrainElevation {
    private const val MAX_POINTS_PER_REQUEST = 100

    fun elevations(points: List<MapPoint>): Result<List<Double>> = runCatching {
        points.chunked(MAX_POINTS_PER_REQUEST).flatMap(::request)
    }

    private fun request(points: List<MapPoint>): List<Double> {
        val latitudes = points.joinToString(",") { "%.6f".format(Locale.US, it.latitude) }
        val longitudes = points.joinToString(",") { "%.6f".format(Locale.US, it.longitude) }
        val connection = URI("https://api.open-meteo.com/v1/elevation?latitude=$latitudes&longitude=$longitudes")
            .toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        connection.setRequestProperty("User-Agent", "AtlasMock/1.0 (terrain elevation)")
        check(connection.responseCode in 200..299) { "地形高程服务返回 ${connection.responseCode}" }
        val body = connection.inputStream.bufferedReader().use { it.readText() }
        val elevations = JSONObject(body).getJSONArray("elevation")
        check(elevations.length() == points.size) { "地形高程数据不完整" }
        return List(elevations.length()) { elevations.getDouble(it) }
    }
}

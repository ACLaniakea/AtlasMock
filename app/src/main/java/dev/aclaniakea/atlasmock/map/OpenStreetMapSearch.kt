package dev.aclaniakea.atlasmock.map

import dev.aclaniakea.atlasmock.model.MapPoint
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

object OpenStreetMapSearch {
    fun search(query: String): Result<List<MapPoint>> = runCatching {
        val encoded = URLEncoder.encode(query.trim(), Charsets.UTF_8.name())
        val connection = URI("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=6&q=$encoded")
            .toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        connection.setRequestProperty("User-Agent", "AtlasMock/1.0 (github.com/ACLaniakea/AtlasMock)")
        connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.5")
        check(connection.responseCode in 200..299) { "地图搜索服务返回 ${connection.responseCode}" }
        val body = connection.inputStream.bufferedReader().use { it.readText() }
        val array = JSONArray(body)
        buildList {
            repeat(array.length()) { index ->
                val item = array.getJSONObject(index)
                add(MapPoint(
                    latitude = item.getString("lat").toDouble(),
                    longitude = item.getString("lon").toDouble(),
                    name = item.optString("name").ifBlank { item.optString("display_name").substringBefore(',') },
                    address = item.optString("display_name"),
                ))
            }
        }
    }
}

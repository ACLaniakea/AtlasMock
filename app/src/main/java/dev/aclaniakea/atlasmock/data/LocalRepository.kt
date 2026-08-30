package dev.aclaniakea.atlasmock.data

import android.content.Context
import dev.aclaniakea.atlasmock.model.MapPoint
import dev.aclaniakea.atlasmock.model.SavedRoute
import org.json.JSONArray
import org.json.JSONObject

class LocalRepository(context: Context) {
    private val preferences = context.getSharedPreferences("atlas_mock_data", Context.MODE_PRIVATE)

    fun history(): List<MapPoint> = decodePoints(preferences.getString(KEY_HISTORY, null)).take(30)

    fun addHistory(point: MapPoint) {
        val updated = (listOf(point) + history())
            .distinctBy { "%.6f,%.6f".format(it.latitude, it.longitude) }
            .take(30)
        writeHistory(updated)
    }

    fun deleteHistory(point: MapPoint) = writeHistory(
        history().filterNot { it.latitude == point.latitude && it.longitude == point.longitude }
    )

    fun renameHistory(point: MapPoint, name: String) = writeHistory(
        history().map {
            if (it.latitude == point.latitude && it.longitude == point.longitude) it.copy(name = name) else it
        }
    )

    fun clearHistory() = writeHistory(emptyList())

    fun routes(): List<SavedRoute> = runCatching {
        val array = JSONArray(preferences.getString(KEY_ROUTES, "[]"))
        buildList {
            repeat(array.length()) { index ->
                val item = array.getJSONObject(index)
                add(SavedRoute(
                    id = item.getLong("id"),
                    name = item.getString("name"),
                    points = decodePoints(item.getJSONArray("points").toString()),
                ))
            }
        }
    }.getOrDefault(emptyList())

    fun saveRoute(route: SavedRoute) {
        val updated = (listOf(route) + routes()).distinctBy { it.id }.take(20)
        val array = JSONArray()
        updated.forEach { item ->
            array.put(JSONObject()
                .put("id", item.id)
                .put("name", item.name)
                .put("points", encodePoints(item.points)))
        }
        preferences.edit().putString(KEY_ROUTES, array.toString()).apply()
    }

    fun deleteRoute(id: Long) {
        val updated = routes().filterNot { it.id == id }
        val array = JSONArray()
        updated.forEach { item ->
            array.put(JSONObject().put("id", item.id).put("name", item.name).put("points", encodePoints(item.points)))
        }
        preferences.edit().putString(KEY_ROUTES, array.toString()).apply()
    }

    fun renameRoute(id: Long, name: String) {
        val route = routes().firstOrNull { it.id == id } ?: return
        saveRoute(route.copy(name = name))
    }

    private fun encodePoints(points: List<MapPoint>) = JSONArray().apply {
        points.forEach { point ->
            put(JSONObject()
                .put("latitude", point.latitude)
                .put("longitude", point.longitude)
                .put("name", point.name)
                .put("address", point.address))
        }
    }

    private fun writeHistory(points: List<MapPoint>) {
        preferences.edit().putString(KEY_HISTORY, encodePoints(points).toString()).apply()
    }

    private fun decodePoints(raw: String?): List<MapPoint> = runCatching {
        val array = JSONArray(raw ?: "[]")
        buildList {
            repeat(array.length()) { index ->
                val item = array.getJSONObject(index)
                add(MapPoint(
                    latitude = item.getDouble("latitude"),
                    longitude = item.getDouble("longitude"),
                    name = item.optString("name", "所选位置"),
                    address = item.optString("address", ""),
                ))
            }
        }
    }.getOrDefault(emptyList())

    private companion object {
        const val KEY_HISTORY = "history"
        const val KEY_ROUTES = "routes"
    }
}

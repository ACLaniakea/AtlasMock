package dev.aclaniakea.atlasmock.data

import android.content.Context
import dev.aclaniakea.atlasmock.model.AppMockMode
import dev.aclaniakea.atlasmock.model.AppMockRule
import dev.aclaniakea.atlasmock.model.MapPoint
import dev.aclaniakea.atlasmock.model.RouteBehavior
import dev.aclaniakea.atlasmock.model.SavedRoute
import dev.aclaniakea.atlasmock.security.LocalCryptoVault
import dev.aclaniakea.atlasmock.security.SecurityPreferences
import dev.aclaniakea.atlasmock.util.CoordinateOffsetMode
import org.json.JSONArray
import org.json.JSONObject

class LocalRepository(context: Context) {
    private val preferences = context.getSharedPreferences("atlas_mock_data", Context.MODE_PRIVATE)
    private val securityPreferences = SecurityPreferences(context)

    fun history(): List<MapPoint> = decodePoints(readString(KEY_HISTORY)).take(30)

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
        val array = JSONArray(readString(KEY_ROUTES) ?: "[]")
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
        writeRoutes(updated)
    }

    fun deleteRoute(id: Long) {
        writeRoutes(routes().filterNot { it.id == id })
    }

    fun renameRoute(id: Long, name: String) {
        val route = routes().firstOrNull { it.id == id } ?: return
        saveRoute(route.copy(name = name))
    }

    fun appRules(): List<AppMockRule> = runCatching {
        val array = JSONArray(readString(KEY_APP_RULES) ?: "[]")
        buildList {
            repeat(array.length()) { index ->
                decodeAppRule(array.getJSONObject(index))?.let(::add)
            }
        }
    }.getOrDefault(emptyList())

    fun appRule(packageName: String): AppMockRule? =
        appRules().firstOrNull { it.packageName == packageName }

    fun saveAppRule(rule: AppMockRule) {
        val updated = (listOf(rule) + appRules().filterNot { it.packageName == rule.packageName })
        writeAppRules(updated)
    }

    fun deleteAppRule(packageName: String) {
        writeAppRules(appRules().filterNot { it.packageName == packageName })
    }

    fun replaceAll(history: List<MapPoint>, routes: List<SavedRoute>, appRules: List<AppMockRule>) {
        writeHistory(history.take(30))
        writeRoutes(routes.take(20))
        writeAppRules(appRules)
    }

    fun rewriteStorageEncryption(encrypt: Boolean): Boolean {
        val editor = preferences.edit()
        var anyEncrypted = false
        var hadAnyValue = false
        listOf(KEY_HISTORY, KEY_ROUTES, KEY_APP_RULES).forEach { key ->
            val raw = preferences.getString(key, null) ?: return@forEach
            val plain = LocalCryptoVault.decryptOrPlaintext(raw) ?: return@forEach
            hadAnyValue = true
            val encoded = if (encrypt) {
                LocalCryptoVault.encrypt(plain).getOrDefault(plain)
            } else {
                plain
            }
            if (LocalCryptoVault.isEncrypted(encoded)) anyEncrypted = true
            editor.putString(key, encoded)
        }
        editor.commit()
        return if (hadAnyValue) anyEncrypted else encrypt && LocalCryptoVault.isKeystoreAvailable()
    }

    fun isDataEncryptedOnDisk(): Boolean {
        val values = listOf(KEY_HISTORY, KEY_ROUTES, KEY_APP_RULES).mapNotNull { preferences.getString(it, null) }
        if (values.isEmpty()) return securityPreferences.localEncryptionEnabled && LocalCryptoVault.isKeystoreAvailable()
        return values.all(LocalCryptoVault::isEncrypted)
    }

    private fun readString(key: String): String? =
        LocalCryptoVault.decryptOrPlaintext(preferences.getString(key, null))

    private fun writeString(key: String, value: String) {
        val stored = if (securityPreferences.localEncryptionEnabled) {
            LocalCryptoVault.encrypt(value).getOrDefault(value)
        } else {
            value
        }
        preferences.edit().putString(key, stored).apply()
    }

    private fun writeRoutes(routes: List<SavedRoute>) {
        val array = JSONArray()
        routes.forEach { item ->
            array.put(JSONObject()
                .put("id", item.id)
                .put("name", item.name)
                .put("points", encodePoints(item.points)))
        }
        writeString(KEY_ROUTES, array.toString())
    }

    private fun writeAppRules(rules: List<AppMockRule>) {
        val array = JSONArray()
        rules.forEach { array.put(encodeAppRule(it)) }
        writeString(KEY_APP_RULES, array.toString())
    }

    private fun encodeAppRule(rule: AppMockRule): JSONObject = JSONObject().apply {
        put("packageName", rule.packageName)
        put("appLabel", rule.appLabel)
        put("enabled", rule.enabled)
        put("mode", rule.mode.name)
        rule.fixedPoint?.let { put("fixedPoint", encodePoint(it)) }
        rule.routeId?.let { put("routeId", it) }
        put("routeName", rule.routeName)
        put("routePoints", encodePoints(rule.routePoints))
        put("routeBehavior", rule.routeBehavior.name)
        put("speedMetersPerSecond", rule.speedMetersPerSecond)
        put("cadenceStepsPerMinute", rule.cadenceStepsPerMinute.toDouble())
        put("routeLoop", rule.routeLoop)
        put("popupOnOpen", rule.popupOnOpen)
        rule.coordOffsetMode?.let { put("coordOffsetMode", it.name) }
        put("useCustomParameters", rule.useCustomParameters)
        rule.altitudeMeters?.let { put("altitudeMeters", it) }
        rule.accuracyMeters?.let { put("accuracyMeters", it.toDouble()) }
        rule.naturalVariationEnabled?.let { put("naturalVariationEnabled", it) }
        rule.jitterMeters?.let { put("jitterMeters", it.toDouble()) }
        rule.rewriteNetworkSources?.let { put("rewriteNetworkSources", it) }
        rule.blockWifiSignals?.let { put("blockWifiSignals", it) }
        rule.blockCellSignals?.let { put("blockCellSignals", it) }
        rule.forgeGnssStatus?.let { put("forgeGnssStatus", it) }
        rule.satelliteCount?.let { put("satelliteCount", it) }
        rule.synthesizeSteps?.let { put("synthesizeSteps", it) }
        rule.routeUpdateIntervalMillis?.let { put("routeUpdateIntervalMillis", it) }
    }

    private fun decodeAppRule(json: JSONObject): AppMockRule? = runCatching {
        val packageName = json.getString("packageName").trim()
        if (packageName.isEmpty()) return null
        val mode = runCatching {
            AppMockMode.valueOf(json.optString("mode", AppMockMode.FIXED.name))
        }.getOrDefault(AppMockMode.FIXED)
        val behavior = runCatching {
            RouteBehavior.valueOf(json.optString("routeBehavior", RouteBehavior.GENERAL.name))
        }.getOrDefault(RouteBehavior.GENERAL)
        val offsetMode = if (json.has("coordOffsetMode")) {
            runCatching { CoordinateOffsetMode.valueOf(json.getString("coordOffsetMode")) }.getOrNull()
        } else null
        AppMockRule(
            packageName = packageName,
            appLabel = json.optString("appLabel", packageName),
            enabled = json.optBoolean("enabled", true),
            mode = mode,
            fixedPoint = json.optJSONObject("fixedPoint")?.let(::decodePoint),
            routeId = if (json.has("routeId")) json.getLong("routeId") else null,
            routeName = json.optString("routeName", ""),
            routePoints = json.optJSONArray("routePoints")?.let { decodePoints(it.toString()) }.orEmpty(),
            routeBehavior = behavior,
            speedMetersPerSecond = json.optDouble("speedMetersPerSecond", 1.4),
            cadenceStepsPerMinute = json.optDouble("cadenceStepsPerMinute", 108.0).toFloat(),
            routeLoop = json.optBoolean("routeLoop", false),
            popupOnOpen = json.optBoolean("popupOnOpen", mode == AppMockMode.ROUTE),
            coordOffsetMode = offsetMode,
            useCustomParameters = json.optBoolean("useCustomParameters", false),
            altitudeMeters = if (json.has("altitudeMeters")) json.getDouble("altitudeMeters") else null,
            accuracyMeters = if (json.has("accuracyMeters")) json.getDouble("accuracyMeters").toFloat() else null,
            naturalVariationEnabled = if (json.has("naturalVariationEnabled")) json.getBoolean("naturalVariationEnabled") else null,
            jitterMeters = if (json.has("jitterMeters")) json.getDouble("jitterMeters").toFloat() else null,
            rewriteNetworkSources = if (json.has("rewriteNetworkSources")) json.getBoolean("rewriteNetworkSources") else null,
            blockWifiSignals = if (json.has("blockWifiSignals")) json.getBoolean("blockWifiSignals") else null,
            blockCellSignals = if (json.has("blockCellSignals")) json.getBoolean("blockCellSignals") else null,
            forgeGnssStatus = if (json.has("forgeGnssStatus")) json.getBoolean("forgeGnssStatus") else null,
            satelliteCount = if (json.has("satelliteCount")) json.getInt("satelliteCount") else null,
            synthesizeSteps = if (json.has("synthesizeSteps")) json.getBoolean("synthesizeSteps") else null,
            routeUpdateIntervalMillis = if (json.has("routeUpdateIntervalMillis")) json.getInt("routeUpdateIntervalMillis") else null,
        )
    }.getOrNull()

    private fun encodePoint(point: MapPoint): JSONObject = JSONObject()
        .put("latitude", point.latitude)
        .put("longitude", point.longitude)
        .put("name", point.name)
        .put("address", point.address)

    private fun decodePoint(item: JSONObject): MapPoint = MapPoint(
        latitude = item.getDouble("latitude"),
        longitude = item.getDouble("longitude"),
        name = item.optString("name", "所选位置"),
        address = item.optString("address", ""),
    )

    private fun encodePoints(points: List<MapPoint>) = JSONArray().apply {
        points.forEach { put(encodePoint(it)) }
    }

    private fun writeHistory(points: List<MapPoint>) {
        writeString(KEY_HISTORY, encodePoints(points).toString())
    }

    private fun decodePoints(raw: String?): List<MapPoint> = runCatching {
        val array = JSONArray(raw ?: "[]")
        buildList {
            repeat(array.length()) { index ->
                add(decodePoint(array.getJSONObject(index)))
            }
        }
    }.getOrDefault(emptyList())

    private companion object {
        const val KEY_HISTORY = "history"
        const val KEY_ROUTES = "routes"
        const val KEY_APP_RULES = "app_rules"
    }
}

package dev.aclaniakea.atlasmock.sync

import dev.aclaniakea.atlasmock.model.AppLanguage
import dev.aclaniakea.atlasmock.model.AppMockMode
import dev.aclaniakea.atlasmock.model.AppMockRule
import dev.aclaniakea.atlasmock.model.MapPoint
import dev.aclaniakea.atlasmock.model.MapStyle
import dev.aclaniakea.atlasmock.model.RouteBehavior
import dev.aclaniakea.atlasmock.model.SavedRoute
import dev.aclaniakea.atlasmock.model.ThemeMode
import dev.aclaniakea.atlasmock.util.CoordinateOffsetMode
import org.json.JSONArray
import org.json.JSONObject

data class SyncedSettings(
    val speed: Double,
    val altitude: Double,
    val accuracy: Float,
    val naturalVariationEnabled: Boolean,
    val jitter: Float,
    val rewriteNetworkSources: Boolean,
    val blockWifiSignals: Boolean,
    val blockCellSignals: Boolean,
    val forgeGnssStatus: Boolean,
    val satelliteCount: Int,
    val synthesizeSteps: Boolean,
    val cadenceStepsPerMinute: Float,
    val routeUpdateIntervalMillis: Int,
    val routeBehavior: RouteBehavior,
    val coordOffsetMode: CoordinateOffsetMode,
    val overlayStartCollapsed: Boolean,
    val loggingEnabled: Boolean,
    val monetEnabled: Boolean,
    val themeMode: ThemeMode,
    val mapStyle: MapStyle,
    val language: AppLanguage,
)

data class SyncSnapshot(
    val schemaVersion: Int = SCHEMA_VERSION,
    val appVersion: String,
    val exportedAt: Long,
    val deviceName: String,
    val history: List<MapPoint>,
    val routes: List<SavedRoute>,
    val appRules: List<AppMockRule>,
    val settings: SyncedSettings? = null,
) {
    companion object {
        const val SCHEMA_VERSION = 1
    }
}

object SyncSnapshotCodec {
    private const val MAX_HISTORY = 30
    private const val MAX_ROUTES = 20

    fun encode(snapshot: SyncSnapshot): String = JSONObject().apply {
        put("schemaVersion", snapshot.schemaVersion)
        put("appVersion", snapshot.appVersion)
        put("exportedAt", snapshot.exportedAt)
        put("deviceName", snapshot.deviceName)
        put("history", encodePoints(snapshot.history))
        put("routes", JSONArray().apply {
            snapshot.routes.forEach { route ->
                put(JSONObject()
                    .put("id", route.id)
                    .put("name", route.name)
                    .put("points", encodePoints(route.points)))
            }
        })
        put("appRules", JSONArray().apply {
            snapshot.appRules.forEach { put(encodeAppRule(it)) }
        })
        snapshot.settings?.let { put("settings", encodeSettings(it)) }
    }.toString()

    fun decode(raw: String): Result<SyncSnapshot> = runCatching {
        val json = JSONObject(raw)
        val version = json.optInt("schemaVersion", 0)
        require(version in 1..SyncSnapshot.SCHEMA_VERSION) { "Unsupported snapshot schemaVersion: $version" }
        val history = json.optJSONArray("history")?.let(::decodePoints).orEmpty().take(MAX_HISTORY)
        val routes = json.optJSONArray("routes")?.let { array ->
            buildList {
                repeat(array.length()) { index ->
                    val item = array.getJSONObject(index)
                    add(
                        SavedRoute(
                            id = item.getLong("id"),
                            name = item.getString("name"),
                            points = item.optJSONArray("points")?.let(::decodePoints).orEmpty(),
                        ),
                    )
                }
            }
        }.orEmpty().take(MAX_ROUTES)
        val appRules = json.optJSONArray("appRules")?.let { array ->
            buildList {
                repeat(array.length()) { index ->
                    decodeAppRule(array.getJSONObject(index))?.let(::add)
                }
            }
        }.orEmpty()
        val settings = json.optJSONObject("settings")?.let(::decodeSettings)
        SyncSnapshot(
            schemaVersion = version,
            appVersion = json.optString("appVersion", ""),
            exportedAt = json.optLong("exportedAt", 0L),
            deviceName = json.optString("deviceName", ""),
            history = history,
            routes = routes,
            appRules = appRules,
            settings = settings,
        )
    }

    /**
     * Merges remote snapshot into local snapshot: remote entries win on colliding keys while
     * non-overlapping local history points, saved routes, and per-app rules are preserved.
     */
    fun merge(local: SyncSnapshot, remote: SyncSnapshot): SyncSnapshot {
        val history = (remote.history + local.history)
            .distinctBy { "%.6f,%.6f".format(it.latitude, it.longitude) }
            .take(MAX_HISTORY)
        val routes = (remote.routes + local.routes)
            .distinctBy { it.id }
            .take(MAX_ROUTES)
        val appRules = (remote.appRules + local.appRules)
            .distinctBy { it.packageName }
        return SyncSnapshot(
            schemaVersion = SyncSnapshot.SCHEMA_VERSION,
            appVersion = remote.appVersion.ifBlank { local.appVersion },
            exportedAt = maxOf(remote.exportedAt, local.exportedAt),
            deviceName = remote.deviceName.ifBlank { local.deviceName },
            history = history,
            routes = routes,
            appRules = appRules,
            settings = remote.settings ?: local.settings,
        )
    }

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

    private fun encodePoints(points: List<MapPoint>): JSONArray = JSONArray().apply {
        points.forEach { put(encodePoint(it)) }
    }

    private fun decodePoints(array: JSONArray): List<MapPoint> = buildList {
        repeat(array.length()) { index ->
            add(decodePoint(array.getJSONObject(index)))
        }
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
            routePoints = json.optJSONArray("routePoints")?.let(::decodePoints).orEmpty(),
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

    private fun encodeSettings(settings: SyncedSettings): JSONObject = JSONObject().apply {
        put("speed", settings.speed)
        put("altitude", settings.altitude)
        put("accuracy", settings.accuracy.toDouble())
        put("naturalVariationEnabled", settings.naturalVariationEnabled)
        put("jitter", settings.jitter.toDouble())
        put("rewriteNetworkSources", settings.rewriteNetworkSources)
        put("blockWifiSignals", settings.blockWifiSignals)
        put("blockCellSignals", settings.blockCellSignals)
        put("forgeGnssStatus", settings.forgeGnssStatus)
        put("satelliteCount", settings.satelliteCount)
        put("synthesizeSteps", settings.synthesizeSteps)
        put("cadenceStepsPerMinute", settings.cadenceStepsPerMinute.toDouble())
        put("routeUpdateIntervalMillis", settings.routeUpdateIntervalMillis)
        put("routeBehavior", settings.routeBehavior.name)
        put("coordOffsetMode", settings.coordOffsetMode.name)
        put("overlayStartCollapsed", settings.overlayStartCollapsed)
        put("loggingEnabled", settings.loggingEnabled)
        put("monetEnabled", settings.monetEnabled)
        put("themeMode", settings.themeMode.name)
        put("mapStyle", settings.mapStyle.name)
        put("language", settings.language.name)
    }

    private fun decodeSettings(json: JSONObject): SyncedSettings = SyncedSettings(
        speed = json.optDouble("speed", 1.4).coerceIn(0.0, 1000.0 / 3.6),
        altitude = json.optDouble("altitude", 80.0).coerceIn(-100.0, 5000.0),
        accuracy = json.optDouble("accuracy", 8.0).toFloat().coerceIn(1f, 100f),
        naturalVariationEnabled = json.optBoolean("naturalVariationEnabled", true),
        jitter = json.optDouble("jitter", 3.0).toFloat().coerceIn(0f, 20f),
        rewriteNetworkSources = json.optBoolean("rewriteNetworkSources", true),
        blockWifiSignals = json.optBoolean("blockWifiSignals", true),
        blockCellSignals = json.optBoolean("blockCellSignals", true),
        forgeGnssStatus = json.optBoolean("forgeGnssStatus", true),
        satelliteCount = json.optInt("satelliteCount", 24).coerceIn(8, 40),
        synthesizeSteps = json.optBoolean("synthesizeSteps", true),
        cadenceStepsPerMinute = json.optDouble("cadenceStepsPerMinute", 108.0).toFloat().coerceIn(60f, 240f),
        routeUpdateIntervalMillis = json.optInt("routeUpdateIntervalMillis", 500).coerceIn(200, 2_000),
        routeBehavior = runCatching {
            RouteBehavior.valueOf(json.optString("routeBehavior", RouteBehavior.GENERAL.name))
        }.getOrDefault(RouteBehavior.GENERAL),
        coordOffsetMode = runCatching {
            CoordinateOffsetMode.valueOf(json.optString("coordOffsetMode", CoordinateOffsetMode.NONE.name))
        }.getOrDefault(CoordinateOffsetMode.NONE),
        overlayStartCollapsed = json.optBoolean("overlayStartCollapsed", true),
        loggingEnabled = json.optBoolean("loggingEnabled", false),
        monetEnabled = json.optBoolean("monetEnabled", true),
        themeMode = runCatching {
            ThemeMode.valueOf(json.optString("themeMode", ThemeMode.SYSTEM.name))
        }.getOrDefault(ThemeMode.SYSTEM),
        mapStyle = runCatching {
            MapStyle.valueOf(json.optString("mapStyle", MapStyle.STREET.name))
        }.getOrDefault(MapStyle.STREET),
        language = runCatching {
            AppLanguage.valueOf(json.optString("language", AppLanguage.SYSTEM.name))
        }.getOrDefault(AppLanguage.SYSTEM),
    )
}

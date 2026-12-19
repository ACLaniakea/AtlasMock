package dev.aclaniakea.atlasmock.util

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Coarse IP geolocation fallback used only inside AtlasMock's own map picker when
 * all Android LocationManager providers return null indoors (e.g. Wi-Fi off, no GNSS fix).
 */
object IpLocationLookup {
    private const val TIMEOUT_MS = 5_000

    fun lookup(): Result<Pair<Double, Double>> =
        queryIpWhoIs().recoverCatching { queryIpApi() }

    private fun queryIpWhoIs(): Result<Pair<Double, Double>> = runCatching {
        val body = httpGet("https://ipwho.is/")
        val json = JSONObject(body)
        check(json.optBoolean("success", false)) { "ipwho.is lookup unsuccessful" }
        val lat = json.getDouble("latitude")
        val lon = json.getDouble("longitude")
        validate(lat, lon)
    }

    private fun queryIpApi(): Pair<Double, Double> {
        val body = httpGet("https://ipapi.co/json/")
        val json = JSONObject(body)
        val lat = json.getDouble("latitude")
        val lon = json.getDouble("longitude")
        return validate(lat, lon)
    }

    private fun validate(latitude: Double, longitude: Double): Pair<Double, Double> {
        check(latitude in -90.0..90.0 && longitude in -180.0..180.0) { "Invalid coordinates" }
        return latitude to longitude
    }

    private fun httpGet(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", "AtlasMock")
        }
        return try {
            val code = connection.responseCode
            check(code in 200..299) { "HTTP $code" }
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}

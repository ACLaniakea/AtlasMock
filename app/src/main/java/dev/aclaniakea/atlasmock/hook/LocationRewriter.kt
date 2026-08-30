package dev.aclaniakea.atlasmock.hook

import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import android.os.SystemClock
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.XposedBridge
import java.util.function.Function

internal object LocationRewriter {
    @Volatile private var lastLogElapsedMs = 0L
    fun rewrite(source: Location?): Location? {
        val state = MockStateReader.read() ?: return source
        val location = source?.let(::Location) ?: Location(LocationManager.GPS_PROVIDER)
        val (latitude, longitude) = state.coordinate()
        if (state.rewriteNetworkSources) location.provider = LocationManager.GPS_PROVIDER
        location.latitude = latitude
        location.longitude = longitude
        location.altitude = state.altitude
        location.speed = state.speed
        location.accuracy = state.accuracy
        location.bearing = state.bearing
        location.time = System.currentTimeMillis()
        location.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        location.extras = Bundle(location.extras ?: Bundle()).apply {
            putBoolean("atlasmock.active", true)
            putInt("satellites", state.satelliteCount)
        }
        runCatching { XposedHelpers.callMethod(location, "makeComplete") }
        val now = SystemClock.elapsedRealtime()
        if (MockStateReader.loggingEnabled() && now - lastLogElapsedMs >= 5_000L) {
            lastLogElapsedMs = now
            XposedBridge.log("AtlasMock: rewrote ${source?.provider ?: "null"} to gps at %.5f,%.5f".format(latitude, longitude))
        }
        return location
    }

    fun rewriteArgument(value: Any?): Any? = when (value) {
        is Location -> rewrite(value)
        is List<*> -> value.map { if (it is Location) rewrite(it) else it }
        else -> rewriteLocationResult(value)
    }

    private fun rewriteLocationResult(value: Any?): Any? {
        if (value == null || value.javaClass.name != "android.location.LocationResult") return value
        return runCatching {
            XposedHelpers.callMethod(value, "map", Function<Location, Location> { original ->
                rewrite(original) ?: original
            })
        }.getOrDefault(value)
    }
}

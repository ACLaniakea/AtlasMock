package dev.aclaniakea.atlasmock.hook

import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.util.function.Function

internal object LocationRewriter {
    @Volatile private var lastLogElapsedMs = 0L

    fun rewrite(source: Location?, packageName: String? = null): Location? {
        val state = MockStateReader.readForPackage(packageName) ?: return source
        val location = source?.let(::Location) ?: Location(LocationManager.GPS_PROVIDER)
        val (latitude, longitude) = state.coordinate()
        val altitude = state.effectiveAltitude()
        val speed = state.effectiveSpeed()
        if (state.rewriteNetworkSources) location.provider = LocationManager.GPS_PROVIDER
        location.latitude = latitude
        location.longitude = longitude
        location.altitude = altitude
        location.speed = speed
        location.accuracy = state.accuracy
        location.bearing = state.bearing
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            location.verticalAccuracyMeters = (state.accuracy * 1.5f).coerceIn(1f, 500f)
            location.speedAccuracyMetersPerSecond = if (speed <= 0f) 0.1f else (speed * 0.08f).coerceIn(0.1f, 10f)
            location.bearingAccuracyDegrees = if (speed <= 0.1f) 15f else 5f
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                location.mslAltitudeMeters = altitude
                location.mslAltitudeAccuracyMeters = (state.accuracy * 1.5f).coerceIn(1f, 500f)
            }
        }
        location.time = System.currentTimeMillis()
        location.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        location.extras = runCatching {
            Bundle(location.extras ?: Bundle()).apply {
                putBoolean("atlasmock.active", true)
                putInt("satellites", state.satelliteCount)
            }
        }.getOrElse {
            Bundle().apply {
                putBoolean("atlasmock.active", true)
                putInt("satellites", state.satelliteCount)
            }
        }
        runCatching { XposedHelpers.callMethod(location, "makeComplete") }
        val now = SystemClock.elapsedRealtime()
        if (MockStateReader.loggingEnabled() && now - lastLogElapsedMs >= 5_000L) {
            lastLogElapsedMs = now
            val target = packageName ?: "global"
            XposedBridge.log("AtlasMock: rewrote ${source?.provider ?: "null"} for $target at %.5f,%.5f".format(latitude, longitude))
        }
        return location
    }

    fun rewriteArgument(value: Any?, packageName: String? = null): Any? = when (value) {
        is Location -> rewrite(value, packageName)
        is List<*> -> value.map { if (it is Location) rewrite(it, packageName) else it }
        else -> rewriteLocationResult(value, packageName)
    }

    fun isAlreadyRewritten(value: Any?): Boolean = runCatching {
        when (value) {
            is Location -> value.extras?.getBoolean("atlasmock.active", false) == true
            is List<*> -> value.any { isAlreadyRewritten(it) }
            null -> false
            else -> if (value.javaClass.name == "android.location.LocationResult") {
                val last = XposedHelpers.callMethod(value, "getLastLocation") as? Location
                last?.extras?.getBoolean("atlasmock.active", false) == true
            } else {
                false
            }
        }
    }.getOrDefault(false)

    private fun rewriteLocationResult(value: Any?, packageName: String?): Any? {
        if (value == null || value.javaClass.name != "android.location.LocationResult") return value
        return runCatching {
            XposedHelpers.callMethod(value, "map", Function<Location, Location> { original ->
                rewrite(original, packageName) ?: original
            })
        }.getOrDefault(value)
    }
}

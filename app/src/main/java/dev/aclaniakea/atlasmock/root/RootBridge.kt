package dev.aclaniakea.atlasmock.root

import dev.aclaniakea.atlasmock.model.MockProfile
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Small, auditable root boundary. Only validated numeric values are passed to setprop.
 * debug.* properties deliberately disappear after reboot so a stale mock cannot persist.
 */
object RootBridge {
    private const val PREFIX = "debug.atlasmock"
    private val sessionLock = Any()
    private var rootSession: Process? = null
    private var rootWriter: java.io.BufferedWriter? = null

    suspend fun isAvailable(): Boolean = withContext(Dispatchers.IO) {
        runRoot("id").getOrNull()?.contains("uid=0") == true
    }

    suspend fun isEnabled(): Boolean = withContext(Dispatchers.IO) {
        runRoot("getprop $PREFIX.enabled").getOrNull()?.trim() == "1"
    }

    suspend fun enable(profile: MockProfile): Result<Unit> = withContext(Dispatchers.IO) {
        closeFastSession()
        writeProfile(profile, resetMotionClock = true)
    }

    suspend fun update(profile: MockProfile): Result<Unit> = withContext(Dispatchers.IO) {
        val point = profile.point
        if (point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0) {
            return@withContext Result.failure(IllegalArgumentException("坐标超出范围"))
        }
        val commands = listOf(
            "setprop $PREFIX.latitude ${point.latitude}",
            "setprop $PREFIX.longitude ${point.longitude}",
            "setprop $PREFIX.altitude ${profile.altitudeMeters.coerceIn(-500.0, 20_000.0)}",
            "setprop $PREFIX.speed ${profile.speedMetersPerSecond.coerceIn(0.0, 1000.0 / 3.6)}",
            "setprop $PREFIX.interval_ms ${profile.routeUpdateIntervalMillis.coerceIn(50, 1_000)}",
            "setprop $PREFIX.bearing ${normalizeBearing(profile.bearingDegrees)}",
            "setprop $PREFIX.natural_variation ${profile.naturalVariationEnabled.asProperty()}",
            "setprop $PREFIX.jitter ${profile.jitterMeters.coerceIn(0f, 100f)}",
            "setprop $PREFIX.cadence ${profile.cadenceStepsPerMinute.coerceIn(1f, 300f)}",
        ).joinToString("; ")
        runFast(commands)
    }

    private fun writeProfile(profile: MockProfile, resetMotionClock: Boolean): Result<Unit> {
        val point = profile.point
        if (point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0) {
            return Result.failure(IllegalArgumentException("坐标超出范围"))
        }
        val commands = buildList {
            add("setprop $PREFIX.latitude ${point.latitude}")
            add("setprop $PREFIX.longitude ${point.longitude}")
            add("setprop $PREFIX.altitude ${profile.altitudeMeters.coerceIn(-500.0, 20_000.0)}")
            add("setprop $PREFIX.speed ${profile.speedMetersPerSecond.coerceIn(0.0, 1000.0 / 3.6)}")
            add("setprop $PREFIX.interval_ms ${profile.routeUpdateIntervalMillis.coerceIn(50, 1_000)}")
            add("setprop $PREFIX.accuracy ${profile.accuracyMeters.coerceIn(1f, 500f)}")
            add("setprop $PREFIX.bearing ${normalizeBearing(profile.bearingDegrees)}")
            add("setprop $PREFIX.natural_variation ${profile.naturalVariationEnabled.asProperty()}")
            add("setprop $PREFIX.jitter ${profile.jitterMeters.coerceIn(0f, 100f)}")
            add("setprop $PREFIX.rewrite_network ${profile.rewriteNetworkSources.asProperty()}")
            add("setprop $PREFIX.block_wifi ${profile.blockWifiSignals.asProperty()}")
            add("setprop $PREFIX.block_cell ${profile.blockCellSignals.asProperty()}")
            add("setprop $PREFIX.gnss ${profile.forgeGnssStatus.asProperty()}")
            add("setprop $PREFIX.satellites ${profile.satelliteCount.coerceIn(8, 40)}")
            add("setprop $PREFIX.motion ${profile.synthesizeSteps.asProperty()}")
            add("setprop $PREFIX.cadence ${profile.cadenceStepsPerMinute.coerceIn(1f, 300f)}")
            add("setprop $PREFIX.logging ${profile.loggingEnabled.asProperty()}")
            if (resetMotionClock) {
                add("setprop $PREFIX.motion_start_ms ${SystemClock.elapsedRealtime()}")
                add("setprop $PREFIX.motion_base 0")
                add("setprop $PREFIX.motion_paused 0")
            }
            add("setprop $PREFIX.enabled 1")
        }.joinToString("; ")
        return runRoot(commands).map { Unit }
    }

    suspend fun disable(): Result<Unit> = withContext(Dispatchers.IO) {
        disableBlocking()
    }

    fun disableBlocking(): Result<Unit> {
        closeFastSession()
        return runRoot(
            "setprop $PREFIX.enabled 0; " +
                "setprop $PREFIX.speed 0; " +
                "setprop $PREFIX.motion_paused 1"
        ).map { Unit }
    }

    suspend fun setLogging(enabled: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        runRoot("setprop $PREFIX.logging ${enabled.asProperty()}").map { Unit }
    }

    suspend fun setPaused(paused: Boolean, profile: MockProfile, completedSteps: Float): Result<Unit> =
        withContext(Dispatchers.IO) {
            val commands = listOf(
                "setprop $PREFIX.speed ${if (paused) 0.0 else profile.speedMetersPerSecond.coerceIn(0.0, 1000.0 / 3.6)}",
                "setprop $PREFIX.motion_base ${completedSteps.coerceAtLeast(0f)}",
                "setprop $PREFIX.motion_start_ms ${SystemClock.elapsedRealtime()}",
                "setprop $PREFIX.motion_paused ${paused.asProperty()}",
            ).joinToString("; ")
            runFast(commands)
        }

    private fun normalizeBearing(value: Float): Float = ((value % 360f) + 360f) % 360f
    private fun Boolean.asProperty() = if (this) 1 else 0

    private fun runFast(command: String): Result<Unit> = runCatching {
        synchronized(sessionLock) {
            var process = rootSession
            var writer = rootWriter
            if (process?.isAlive != true || writer == null) {
                process = ProcessBuilder("su").redirectErrorStream(true).start()
                writer = process.outputStream.bufferedWriter()
                rootSession = process
                rootWriter = writer
            }
            writer.write(command)
            writer.newLine()
            writer.flush()
        }
    }.recoverCatching {
        closeFastSession()
        runRoot(command).getOrThrow()
        Unit
    }

    private fun closeFastSession() {
        synchronized(sessionLock) {
            runCatching {
                rootWriter?.apply { write("exit"); newLine(); flush(); close() }
            }
            rootSession?.destroy()
            rootWriter = null
            rootSession = null
        }
    }

    private fun runRoot(command: String): Result<String> = runCatching {
        val process = ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        val code = process.waitFor()
        check(code == 0) { output.ifBlank { "Root 命令失败（退出码 $code）" } }
        output
    }
}

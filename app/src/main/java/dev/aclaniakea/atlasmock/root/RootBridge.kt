package dev.aclaniakea.atlasmock.root

import android.os.SystemClock
import dev.aclaniakea.atlasmock.hook.MockSlotCodec
import dev.aclaniakea.atlasmock.hook.SlotMode
import dev.aclaniakea.atlasmock.model.MockProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal data class ActiveAppSlotSpec(
    val packageName: String,
    val mode: SlotMode,
    val profile: MockProfile,
    val motionStartElapsedMs: Long = 0L,
    val motionBase: Float = 0f,
    val motionPaused: Boolean = false,
)

/**
 * Small, auditable root boundary. Only validated numeric/identifier values are passed to setprop.
 * debug.* properties deliberately disappear after reboot so a stale mock cannot persist.
 */
object RootBridge {
    private const val PREFIX = "debug.atlasmock"
    private const val APP_PREFIX = "$PREFIX.app"
    private const val POPUP_PREFIX = "$PREFIX.popup"
    private val PACKAGE_REGEX = Regex("^[a-zA-Z0-9._-]+$")

    private val sessionLock = Any()
    private var rootSession: Process? = null
    private var rootWriter: java.io.BufferedWriter? = null

    private val slotIndexByPackage = ConcurrentHashMap<String, Int>()
    private val appRevision = AtomicInteger(0)
    private val popupRevision = AtomicInteger(0)
    private var lastAppSlotCount = 0
    private var lastPopupCount = 0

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
        val pos = MockSlotCodec.encodePosition(
            latitude = point.latitude,
            longitude = point.longitude,
            altitude = profile.altitudeMeters,
            speed = profile.speedMetersPerSecond,
            accuracy = profile.accuracyMeters,
            bearing = profile.bearingDegrees,
        )
        runFast("setprop $PREFIX.pos '$pos'")
    }

    private fun writeProfile(profile: MockProfile, resetMotionClock: Boolean): Result<Unit> {
        val point = profile.point
        if (point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0) {
            return Result.failure(IllegalArgumentException("坐标超出范围"))
        }
        val pos = MockSlotCodec.encodePosition(
            latitude = point.latitude,
            longitude = point.longitude,
            altitude = profile.altitudeMeters,
            speed = profile.speedMetersPerSecond,
            accuracy = profile.accuracyMeters,
            bearing = profile.bearingDegrees,
        )
        val commands = buildList {
            add("setprop $PREFIX.pos '$pos'")
            add("setprop $PREFIX.latitude ${point.latitude}")
            add("setprop $PREFIX.longitude ${point.longitude}")
            add("setprop $PREFIX.altitude ${profile.altitudeMeters.coerceIn(-500.0, 20_000.0)}")
            add("setprop $PREFIX.speed ${profile.speedMetersPerSecond.coerceIn(0.0, 1000.0 / 3.6)}")
            add("setprop $PREFIX.interval_ms ${profile.routeUpdateIntervalMillis.coerceIn(50, 2_000)}")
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
            add("setprop $PREFIX.coord_offset ${profile.coordOffsetMode.wireValue}")
            if (resetMotionClock) {
                add("setprop $PREFIX.motion_start_ms ${SystemClock.elapsedRealtime()}")
                add("setprop $PREFIX.motion_base 0")
                add("setprop $PREFIX.motion_paused 0")
            }
            add("setprop $PREFIX.enabled 1")
        }.joinToString("; ")
        return runRoot(commands).map { Unit }
    }

    internal suspend fun syncAppSlots(
        slots: List<ActiveAppSlotSpec>,
        popupPackages: List<String>,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val validSlots = slots
            .filter { isSafePackageName(it.packageName) && it.profile.point.latitude in -90.0..90.0 && it.profile.point.longitude in -180.0..180.0 }
            .distinctBy { it.packageName }
        val validPopups = popupPackages
            .filter(::isSafePackageName)
            .distinct()

        val nextAppRev = nextRevision(appRevision, "$APP_PREFIX.rev")
        val nextPopupRev = nextRevision(popupRevision, "$POPUP_PREFIX.rev")

        val commands = buildList {
            validSlots.forEachIndexed { index, spec ->
                val p = spec.profile
                val pos = MockSlotCodec.encodePosition(
                    latitude = p.point.latitude,
                    longitude = p.point.longitude,
                    altitude = p.altitudeMeters,
                    speed = p.speedMetersPerSecond,
                    accuracy = p.accuracyMeters,
                    bearing = p.bearingDegrees,
                )
                val cfg = MockSlotCodec.encodeConfig(
                    mode = spec.mode,
                    naturalVariationEnabled = p.naturalVariationEnabled,
                    jitter = p.jitterMeters,
                    rewriteNetworkSources = p.rewriteNetworkSources,
                    blockWifiSignals = p.blockWifiSignals,
                    blockCellSignals = p.blockCellSignals,
                    forgeGnssStatus = p.forgeGnssStatus,
                    satelliteCount = p.satelliteCount,
                    synthesizeSteps = p.synthesizeSteps,
                    cadenceStepsPerMinute = p.cadenceStepsPerMinute,
                    updateIntervalMillis = p.routeUpdateIntervalMillis.toLong(),
                    coordOffsetMode = p.coordOffsetMode,
                )
                val mot = MockSlotCodec.encodeMotion(
                    motionStartElapsedMs = spec.motionStartElapsedMs,
                    motionBase = spec.motionBase,
                    motionPaused = spec.motionPaused,
                )
                add("setprop $APP_PREFIX.$index.pkg '${spec.packageName}'")
                add("setprop $APP_PREFIX.$index.pos '$pos'")
                add("setprop $APP_PREFIX.$index.cfg '$cfg'")
                add("setprop $APP_PREFIX.$index.mot '$mot'")
            }
            for (index in validSlots.size until lastAppSlotCount) {
                add("setprop $APP_PREFIX.$index.pkg ''")
                add("setprop $APP_PREFIX.$index.pos ''")
                add("setprop $APP_PREFIX.$index.cfg ''")
                add("setprop $APP_PREFIX.$index.mot ''")
            }
            add("setprop $APP_PREFIX.count ${validSlots.size}")
            // Bump revision LAST so hook readers observe a consistent snapshot.
            add("setprop $APP_PREFIX.rev $nextAppRev")

            validPopups.forEachIndexed { index, pkg ->
                add("setprop $POPUP_PREFIX.$index '$pkg'")
            }
            for (index in validPopups.size until lastPopupCount) {
                add("setprop $POPUP_PREFIX.$index ''")
            }
            add("setprop $POPUP_PREFIX.count ${validPopups.size}")
            add("setprop $POPUP_PREFIX.rev $nextPopupRev")
        }.joinToString("; ")

        runRoot(commands).map {
            slotIndexByPackage.clear()
            validSlots.forEachIndexed { index, spec ->
                slotIndexByPackage[spec.packageName] = index
            }
            lastAppSlotCount = validSlots.size
            lastPopupCount = validPopups.size
        }
    }

    suspend fun updateAppPosition(packageName: String, profile: MockProfile): Result<Unit> =
        withContext(Dispatchers.IO) {
            val slot = slotIndexByPackage[packageName]
                ?: return@withContext Result.failure(IllegalStateException("App slot missing for $packageName"))
            val p = profile.point
            if (p.latitude !in -90.0..90.0 || p.longitude !in -180.0..180.0) {
                return@withContext Result.failure(IllegalArgumentException("坐标超出范围"))
            }
            val pos = MockSlotCodec.encodePosition(
                latitude = p.latitude,
                longitude = p.longitude,
                altitude = profile.altitudeMeters,
                speed = profile.speedMetersPerSecond,
                accuracy = profile.accuracyMeters,
                bearing = profile.bearingDegrees,
            )
            runFast("setprop $APP_PREFIX.$slot.pos '$pos'")
        }

    suspend fun setAppPaused(
        packageName: String,
        paused: Boolean,
        profile: MockProfile,
        completedSteps: Float,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val slot = slotIndexByPackage[packageName]
            ?: return@withContext Result.failure(IllegalStateException("App slot missing for $packageName"))
        val pos = MockSlotCodec.encodePosition(
            latitude = profile.point.latitude,
            longitude = profile.point.longitude,
            altitude = profile.altitudeMeters,
            speed = if (paused) 0.0 else profile.speedMetersPerSecond,
            accuracy = profile.accuracyMeters,
            bearing = profile.bearingDegrees,
        )
        val mot = MockSlotCodec.encodeMotion(
            motionStartElapsedMs = SystemClock.elapsedRealtime(),
            motionBase = completedSteps,
            motionPaused = paused,
        )
        runFast("setprop $APP_PREFIX.$slot.pos '$pos'; setprop $APP_PREFIX.$slot.mot '$mot'")
    }

    suspend fun clearAppSlots(): Result<Unit> = syncAppSlots(emptyList(), emptyList())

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

    fun disableAllBlocking(): Result<Unit> {
        closeFastSession()
        val nextAppRev = appRevision.incrementAndGet()
        val nextPopupRev = popupRevision.incrementAndGet()
        val commands = buildList {
            add("setprop $PREFIX.enabled 0")
            add("setprop $PREFIX.speed 0")
            add("setprop $PREFIX.motion_paused 1")
            for (index in 0 until lastAppSlotCount) {
                add("setprop $APP_PREFIX.$index.pkg ''")
                add("setprop $APP_PREFIX.$index.pos ''")
                add("setprop $APP_PREFIX.$index.cfg ''")
                add("setprop $APP_PREFIX.$index.mot ''")
            }
            add("setprop $APP_PREFIX.count 0")
            add("setprop $APP_PREFIX.rev $nextAppRev")
            for (index in 0 until lastPopupCount) {
                add("setprop $POPUP_PREFIX.$index ''")
            }
            add("setprop $POPUP_PREFIX.count 0")
            add("setprop $POPUP_PREFIX.rev $nextPopupRev")
        }.joinToString("; ")
        slotIndexByPackage.clear()
        lastAppSlotCount = 0
        lastPopupCount = 0
        return runRoot(commands).map { Unit }
    }

    suspend fun setLogging(enabled: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        runRoot("setprop $PREFIX.logging ${enabled.asProperty()}").map { Unit }
    }

    suspend fun setPaused(paused: Boolean, profile: MockProfile, completedSteps: Float): Result<Unit> =
        withContext(Dispatchers.IO) {
            val speed = if (paused) 0.0 else profile.speedMetersPerSecond.coerceIn(0.0, 1000.0 / 3.6)
            val pos = MockSlotCodec.encodePosition(
                latitude = profile.point.latitude,
                longitude = profile.point.longitude,
                altitude = profile.altitudeMeters,
                speed = speed,
                accuracy = profile.accuracyMeters,
                bearing = profile.bearingDegrees,
            )
            val commands = listOf(
                "setprop $PREFIX.pos '$pos'",
                "setprop $PREFIX.speed $speed",
                "setprop $PREFIX.motion_base ${completedSteps.coerceAtLeast(0f)}",
                "setprop $PREFIX.motion_start_ms ${SystemClock.elapsedRealtime()}",
                "setprop $PREFIX.motion_paused ${paused.asProperty()}",
            ).joinToString("; ")
            runFast(commands)
        }

    fun releaseIdleSession() {
        closeFastSession()
    }

    private fun nextRevision(counter: AtomicInteger, propertyKey: String): Int {
        if (counter.get() == 0) {
            val current = runRoot("getprop $propertyKey").getOrNull()?.trim()?.toIntOrNull() ?: 0
            counter.set(current)
        }
        return counter.incrementAndGet()
    }

    private fun isSafePackageName(name: String): Boolean =
        name.length in 1..MockSlotCodec.MAX_PROPERTY_LENGTH && PACKAGE_REGEX.matches(name)

    private fun normalizeBearing(value: Float): Float = ((value % 360f) + 360f) % 360f
    private fun Boolean.asProperty() = if (this) 1 else 0

    private fun runFast(command: String): Result<Unit> = runCatching {
        synchronized(sessionLock) {
            var process = rootSession
            var writer = rootWriter
            if (process?.isAlive != true || writer == null) {
                process = ProcessBuilder("su")
                    .redirectErrorStream(true)
                    .redirectOutput(java.io.File("/dev/null"))
                    .start()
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

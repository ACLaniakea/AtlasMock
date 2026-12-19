package dev.aclaniakea.atlasmock.hook.motion

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import dev.aclaniakea.atlasmock.hook.HookState
import dev.aclaniakea.atlasmock.hook.MockStateReader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

internal object StepSensorHook {
    private const val DISPATCH_CACHE_TTL_MS = 150L
    private val handleTypes = ConcurrentHashMap<Int, Int>()
    private val registrations = ConcurrentHashMap<ListenerKey, Runnable>()
    private val dispatchHookInstalled = AtomicBoolean(false)

    @Volatile private var targetPackageName: String? = null
    @Volatile private var cachedClassLoader: ClassLoader? = null
    @Volatile private var lastDispatchCheckMs: Long = 0L
    @Volatile private var cachedDispatchState: HookState? = null

    fun install(classLoader: ClassLoader, packageName: String) {
        targetPackageName = packageName
        cachedClassLoader = classLoader
        val manager = XposedHelpers.findClassIfExists("android.hardware.SystemSensorManager", classLoader) ?: return
        runCatching { XposedBridge.hookAllMethods(manager, "registerListenerImpl", registerHook) }
        runCatching { XposedBridge.hookAllMethods(manager, "unregisterListenerImpl", unregisterHook) }
    }

    private fun ensureDispatchHookInstalled() {
        if (!dispatchHookInstalled.compareAndSet(false, true)) return
        val classLoader = cachedClassLoader ?: return
        runCatching {
            val queue = XposedHelpers.findClassIfExists(
                "android.hardware.SystemSensorManager\$SensorEventQueue",
                classLoader,
            ) ?: return
            XposedBridge.hookAllMethods(queue, "dispatchSensorEvent", dispatchHook)
        }.onFailure {
            dispatchHookInstalled.set(false)
        }
    }

    private val registerHook = object : XC_MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            if (param.hasThrowable() || param.result != true) return
            val listener = param.args.filterIsInstance<SensorEventListener>().firstOrNull() ?: return
            val sensor = param.args.filterIsInstance<Sensor>().firstOrNull() ?: return
            if (!sensor.isRelevantSensor()) return
            // Only hook the high-frequency dispatchSensorEvent path once a motion/step sensor is actually registered.
            ensureDispatchHookInstalled()
            val handle = runCatching { XposedHelpers.callMethod(sensor, "getHandle") as Int }.getOrNull()
            if (handle != null) handleTypes[handle] = sensor.type
            if (!sensor.isStepSensor()) return
            val handler = param.args.filterIsInstance<Handler>().firstOrNull()
                ?: runCatching { Looper.getMainLooper()?.let(::Handler) }.getOrNull()
                ?: return
            schedule(listener, sensor, handler)
        }
    }

    private val unregisterHook = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            val listener = param.args.filterIsInstance<SensorEventListener>().firstOrNull() ?: return
            val sensor = param.args.filterIsInstance<Sensor>().firstOrNull()
            registrations.keys
                .filter { it.listener === listener && (sensor == null || it.sensorType == sensor.type) }
                .forEach { registrations.remove(it) }
        }
    }

    private val dispatchHook = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            val handle = param.args.firstOrNull() as? Int ?: return
            val type = handleTypes[handle] ?: return
            val state = cachedStateForDispatch() ?: return
            if (!state.synthesizeSteps) return
            when (type) {
                Sensor.TYPE_STEP_COUNTER, Sensor.TYPE_STEP_DETECTOR -> param.result = null
                Sensor.TYPE_ACCELEROMETER,
                Sensor.TYPE_LINEAR_ACCELERATION,
                Sensor.TYPE_GYROSCOPE -> {
                    val values = param.args.getOrNull(1) as? FloatArray ?: return
                    rewriteMotionValues(
                        type,
                        values,
                        state.speed,
                        state.cadenceStepsPerMinute,
                        state.motionPaused,
                        state.naturalVariationEnabled,
                    )
                    if (param.args.size > 3) param.args[3] = SystemClock.elapsedRealtimeNanos()
                }
            }
        }
    }

    private fun cachedStateForDispatch(): HookState? {
        val now = SystemClock.elapsedRealtime()
        if (now - lastDispatchCheckMs < DISPATCH_CACHE_TTL_MS) {
            return cachedDispatchState
        }
        val state = MockStateReader.readForPackage(targetPackageName)
        cachedDispatchState = state
        lastDispatchCheckMs = now
        return state
    }

    private fun schedule(listener: SensorEventListener, sensor: Sensor, handler: Handler) {
        val key = ListenerKey(listener, sensor.type)
        if (registrations.containsKey(key)) return
        lateinit var task: Runnable
        task = Runnable {
            if (registrations[key] !== task) return@Runnable
            val state = MockStateReader.readForPackage(targetPackageName)
            if (state != null && state.synthesizeSteps) {
                val elapsedMinutes = (SystemClock.elapsedRealtime() - state.motionStartElapsedMs)
                    .coerceAtLeast(0L) / 60_000.0
                val stepValue = floor(
                    state.motionBase + if (state.motionPaused) 0.0 else accumulatedSteps(
                        elapsedMinutes,
                        state.cadenceStepsPerMinute,
                        state.naturalVariationEnabled,
                    ),
                ).toFloat()
                if (!state.motionPaused || sensor.type == Sensor.TYPE_STEP_COUNTER) {
                    runCatching {
                        createEvent(sensor, if (sensor.type == Sensor.TYPE_STEP_DETECTOR) 1f else stepValue)
                            ?.let(listener::onSensorChanged)
                    }
                }
            }
            val delayMs = if (state != null && state.synthesizeSteps) {
                val cadence = effectiveCadence(state.cadenceStepsPerMinute, state.naturalVariationEnabled)
                (60_000f / cadence).toLong().coerceAtLeast(150L)
            } else {
                3_000L
            }
            handler.postDelayed(task, delayMs)
        }
        registrations[key] = task
        handler.post(task)
    }

    private fun createEvent(sensor: Sensor, value: Float): SensorEvent? = runCatching {
        val event = XposedHelpers.newInstance(SensorEvent::class.java, 1) as SensorEvent
        event.values[0] = value
        XposedHelpers.setObjectField(event, "sensor", sensor)
        XposedHelpers.setIntField(event, "accuracy", 3)
        XposedHelpers.setLongField(event, "timestamp", SystemClock.elapsedRealtimeNanos())
        event
    }.getOrNull()

    private fun Sensor.isStepSensor() =
        type == Sensor.TYPE_STEP_COUNTER || type == Sensor.TYPE_STEP_DETECTOR

    private fun Sensor.isRelevantSensor() =
        type == Sensor.TYPE_STEP_COUNTER ||
            type == Sensor.TYPE_STEP_DETECTOR ||
            type == Sensor.TYPE_ACCELEROMETER ||
            type == Sensor.TYPE_LINEAR_ACCELERATION ||
            type == Sensor.TYPE_GYROSCOPE

    private fun rewriteMotionValues(
        type: Int,
        values: FloatArray,
        speed: Float,
        cadence: Float,
        paused: Boolean,
        variationEnabled: Boolean,
    ) {
        if (values.size < 3) return
        if (paused) {
            values[0] = 0f
            values[1] = 0f
            values[2] = if (type == Sensor.TYPE_ACCELEROMETER) 9.80665f else 0f
            return
        }
        val seconds = SystemClock.elapsedRealtimeNanos() / 1_000_000_000.0
        val phase = seconds * (effectiveCadence(cadence, variationEnabled) / 60.0) * 2.0 * PI
        val runningScale = if (speed >= 2.5f) 1.85f else 1f
        val lateral = (0.22 * runningScale * sin(phase)).toFloat()
        val forward = (0.34 * runningScale * sin(phase * 2.0 + 0.4)).toFloat()
        val vertical = (1.15 * runningScale * sin(phase - 0.2) +
            0.38 * runningScale * sin(phase * 2.0)).toFloat()
        when (type) {
            Sensor.TYPE_ACCELEROMETER -> {
                values[0] = lateral
                values[1] = forward
                values[2] = 9.80665f + vertical
            }
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                values[0] = lateral
                values[1] = forward
                values[2] = vertical
            }
            Sensor.TYPE_GYROSCOPE -> {
                values[0] = (0.08 * runningScale * sin(phase)).toFloat()
                values[1] = (0.05 * runningScale * sin(phase * 2.0)).toFloat()
                values[2] = (0.11 * runningScale * cos(phase)).toFloat()
            }
        }
    }

    private fun effectiveCadence(baseCadence: Float, variationEnabled: Boolean): Float {
        if (!variationEnabled) return baseCadence.coerceIn(1f, 300f)
        val seconds = SystemClock.elapsedRealtime() / 1_000.0
        val scale = 1.0 + 0.032 * sin(seconds * 0.62) + 0.014 * sin(seconds * 1.71 + 0.9)
        return (baseCadence * scale).toFloat().coerceIn(1f, 300f)
    }

    private fun accumulatedSteps(minutes: Double, baseCadence: Float, variationEnabled: Boolean): Double {
        if (!variationEnabled) return minutes * baseCadence
        val seconds = minutes * 60.0
        val first = 0.032 * (1.0 - cos(seconds * 0.62)) / 0.62
        val second = 0.014 * (cos(0.9) - cos(seconds * 1.71 + 0.9)) / 1.71
        return baseCadence * (seconds + first + second) / 60.0
    }

    private class ListenerKey(val listener: SensorEventListener, val sensorType: Int) {
        override fun equals(other: Any?) =
            other is ListenerKey && listener === other.listener && sensorType == other.sensorType
        override fun hashCode() = System.identityHashCode(listener) * 31 + sensorType
    }
}

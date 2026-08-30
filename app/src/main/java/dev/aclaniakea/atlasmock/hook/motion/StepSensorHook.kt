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
import dev.aclaniakea.atlasmock.hook.MockStateReader
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

internal object StepSensorHook {
    private val handleTypes = ConcurrentHashMap<Int, Int>()
    private val registrations = ConcurrentHashMap<ListenerKey, Runnable>()

    fun install(classLoader: ClassLoader) {
        XposedHelpers.findClassIfExists("android.hardware.SystemSensorManager", classLoader)
            ?.let { manager ->
                XposedBridge.hookAllMethods(manager, "registerListenerImpl", registerHook)
                XposedBridge.hookAllMethods(manager, "unregisterListenerImpl", unregisterHook)
            }
        XposedHelpers.findClassIfExists(
            "android.hardware.SystemSensorManager\$SensorEventQueue",
            classLoader,
        )?.let { queue ->
            XposedBridge.hookAllMethods(queue, "dispatchSensorEvent", dispatchHook)
        }
    }

    private val registerHook = object : XC_MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            if (param.hasThrowable() || param.result != true) return
            val listener = param.args.filterIsInstance<SensorEventListener>().firstOrNull() ?: return
            val sensor = param.args.filterIsInstance<Sensor>().firstOrNull() ?: return
            val handle = runCatching { XposedHelpers.callMethod(sensor, "getHandle") as Int }.getOrNull()
            if (handle != null) handleTypes[handle] = sensor.type
            if (!sensor.isStepSensor()) return
            val handler = param.args.filterIsInstance<Handler>().firstOrNull()
                ?: Handler(Looper.getMainLooper())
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
            val state = MockStateReader.read() ?: return
            if (!state.synthesizeSteps) return
            when (type) {
                Sensor.TYPE_STEP_COUNTER, Sensor.TYPE_STEP_DETECTOR -> param.result = null
                Sensor.TYPE_ACCELEROMETER,
                Sensor.TYPE_LINEAR_ACCELERATION,
                Sensor.TYPE_GYROSCOPE -> {
                    val values = param.args.getOrNull(1) as? FloatArray ?: return
                    rewriteMotionValues(type, values, state.speed, state.cadenceStepsPerMinute, state.motionPaused)
                    if (param.args.size > 3) param.args[3] = SystemClock.elapsedRealtimeNanos()
                }
            }
        }
    }

    private fun schedule(listener: SensorEventListener, sensor: Sensor, handler: Handler) {
        val key = ListenerKey(listener, sensor.type)
        if (registrations.containsKey(key)) return
        lateinit var task: Runnable
        task = Runnable {
            if (registrations[key] !== task) return@Runnable
            val state = MockStateReader.read()
            if (state != null && state.synthesizeSteps) {
                val elapsedMinutes = (SystemClock.elapsedRealtime() - state.motionStartElapsedMs)
                    .coerceAtLeast(0L) / 60_000.0
                val stepValue = floor(state.motionBase + if (state.motionPaused) 0.0 else accumulatedSteps(elapsedMinutes, state.cadenceStepsPerMinute, state.naturalVariationEnabled)).toFloat()
                if (!state.motionPaused || sensor.type == Sensor.TYPE_STEP_COUNTER) {
                    createEvent(sensor, if (sensor.type == Sensor.TYPE_STEP_DETECTOR) 1f else stepValue)
                        ?.let(listener::onSensorChanged)
                }
            }
            val cadence = state?.let { effectiveCadence(it.cadenceStepsPerMinute, it.naturalVariationEnabled) } ?: 60f
            handler.postDelayed(task, (60_000f / cadence).toLong().coerceAtLeast(100L))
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

    private fun rewriteMotionValues(type: Int, values: FloatArray, speed: Float, cadence: Float, paused: Boolean) {
        if (values.size < 3) return
        if (paused) {
            values[0] = 0f
            values[1] = 0f
            values[2] = if (type == Sensor.TYPE_ACCELEROMETER) 9.80665f else 0f
            return
        }
        val seconds = SystemClock.elapsedRealtimeNanos() / 1_000_000_000.0
        val variationEnabled = MockStateReader.read()?.naturalVariationEnabled == true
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

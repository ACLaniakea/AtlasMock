package dev.aclaniakea.atlasmock.hook

import android.os.Handler
import android.os.Looper
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Supplies LocationManager listeners when the physical GNSS provider has no fix.
 * Android otherwise never calls a listener to which LocationRewriter could apply.
 */
internal object SyntheticLocationDeliveryHook {
    private val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "AtlasMock-Location").apply { isDaemon = true }
    }
    private val callbacks = ConcurrentHashMap<Int, ScheduledFuture<*>>()
    private val lastDelivered = ConcurrentHashMap<Int, Long>()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun install(classLoader: ClassLoader) {
        val manager = XposedHelpers.findClassIfExists("android.location.LocationManager", classLoader) ?: return
        val listenerClass = XposedHelpers.findClassIfExists("android.location.LocationListener", classLoader) ?: return
        XposedBridge.hookAllMethods(manager, "requestLocationUpdates", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val listener = param.args.firstOrNull { listenerClass.isInstance(it) }
                    ?: return
                register(listener, param.args.firstOrNull { it is java.util.concurrent.Executor } as? java.util.concurrent.Executor)
            }
        })
        XposedBridge.hookAllMethods(manager, "removeUpdates", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                param.args.firstOrNull()?.let {
                    val key = System.identityHashCode(it)
                    callbacks.remove(key)?.cancel(false)
                    lastDelivered.remove(key)
                }
            }
        })
    }

    private fun register(listener: Any, executor: java.util.concurrent.Executor?) {
        val key = System.identityHashCode(listener)
        callbacks.remove(key)?.cancel(false)
        lastDelivered.remove(key)
        val reference = WeakReference(listener)
        callbacks[key] = scheduler.scheduleWithFixedDelay({
            val target = reference.get() ?: run {
                callbacks.remove(key)?.cancel(false)
                return@scheduleWithFixedDelay
            }
            val state = MockStateReader.read() ?: return@scheduleWithFixedDelay
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - (lastDelivered[key] ?: 0L) < state.updateIntervalMillis) return@scheduleWithFixedDelay
            lastDelivered[key] = now
            val location = LocationRewriter.rewrite(null) ?: return@scheduleWithFixedDelay
            val deliver = Runnable {
                runCatching { XposedHelpers.callMethod(target, "onLocationChanged", location) }
                    .onFailure { error ->
                        if (MockStateReader.loggingEnabled()) XposedBridge.log("AtlasMock: synthetic delivery failed: $error")
                    }
            }
            if (executor != null) executor.execute(deliver) else mainHandler.post(deliver)
        }, 0, 50, TimeUnit.MILLISECONDS)
    }
}

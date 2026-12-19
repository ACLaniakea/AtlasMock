package dev.aclaniakea.atlasmock.hook

import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Supplies LocationManager listeners when the physical GNSS provider has no fix.
 * Uses adaptive self-rescheduling to minimize CPU wakeups when idle or stationary.
 */
internal object SyntheticLocationDeliveryHook {
    private const val INACTIVE_DELAY_MS = 1_500L
    private const val STATIONARY_MIN_DELAY_MS = 1_500L
    private const val STATIONARY_MAX_DELAY_MS = 3_000L
    private const val MOVING_MIN_DELAY_MS = 250L

    private val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "AtlasMock-Location").apply { isDaemon = true }
    }
    private val callbacks = ConcurrentHashMap<Int, ScheduledFuture<*>>()
    private val listenerMethods = ConcurrentHashMap<Class<*>, Pair<Method?, Method?>>()
    @Volatile private var mainHandler: Handler? = null

    private fun mainHandlerOrNull(): Handler? {
        mainHandler?.let { return it }
        return runCatching {
            Looper.getMainLooper()?.let(::Handler)
        }.getOrNull()?.also { mainHandler = it }
    }

    fun install(classLoader: ClassLoader, packageName: String) {
        val manager = XposedHelpers.findClassIfExists("android.location.LocationManager", classLoader) ?: return
        val listenerClass = XposedHelpers.findClassIfExists("android.location.LocationListener", classLoader) ?: return
        HookSupport.hookConcreteMethods(manager, "requestLocationUpdates", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (param.hasThrowable()) return
                if (param.args.firstOrNull() == LocationManager.PASSIVE_PROVIDER) return
                val listener = param.args.firstOrNull { listenerClass.isInstance(it) } ?: return
                val executor = param.args.firstOrNull { it is Executor } as? Executor
                val looper = param.args.firstOrNull { it is Looper } as? Looper
                val requestedInterval = extractRequestedIntervalMs(param.args)
                register(
                    listener = listener,
                    executor = executor,
                    looper = looper,
                    requestedIntervalMs = requestedInterval,
                    packageName = packageName,
                )
            }
        })
        HookSupport.hookConcreteMethods(manager, "removeUpdates", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                param.args.firstOrNull()?.let {
                    callbacks.remove(System.identityHashCode(it))?.cancel(false)
                }
            }
        })
    }

    private fun extractRequestedIntervalMs(args: Array<Any?>): Long {
        args.firstOrNull { it != null && it.javaClass.name == "android.location.LocationRequest" }?.let { req ->
            runCatching { XposedHelpers.callMethod(req, "getIntervalMillis") as Long }
                .getOrNull()?.let { return it }
        }
        args.firstOrNull { it is Long }?.let { return it as Long }
        return STATIONARY_MIN_DELAY_MS
    }

    private fun register(
        listener: Any,
        executor: Executor?,
        looper: Looper?,
        requestedIntervalMs: Long,
        packageName: String,
    ) {
        val key = System.identityHashCode(listener)
        callbacks.remove(key)?.cancel(false)
        val reference = WeakReference(listener)
        val callerHandler = looper?.let { runCatching { Handler(it) }.getOrNull() }
        scheduleStep(key, reference, executor, callerHandler, requestedIntervalMs, packageName, 0L)
    }

    private fun scheduleStep(
        key: Int,
        reference: WeakReference<Any>,
        executor: Executor?,
        callerHandler: Handler?,
        requestedIntervalMs: Long,
        packageName: String,
        delayMs: Long,
    ) {
        val future = scheduler.schedule({
            val nextDelay = runCatching {
                val target = reference.get() ?: run {
                    callbacks.remove(key)
                    return@runCatching -1L
                }
                val state = MockStateReader.readForPackage(packageName) ?: return@runCatching INACTIVE_DELAY_MS
                val location = LocationRewriter.rewrite(null, packageName) ?: return@runCatching INACTIVE_DELAY_MS
                val handler = callerHandler ?: mainHandlerOrNull()
                if (executor == null && handler == null) return@runCatching INACTIVE_DELAY_MS
                val deliver = Runnable { dispatchLocation(target, location) }
                if (executor != null) {
                    runCatching { executor.execute(deliver) }
                } else {
                    runCatching { handler?.post(deliver) }
                }
                if (state.speed > 0f) {
                    maxOf(state.updateIntervalMillis, MOVING_MIN_DELAY_MS)
                } else {
                    maxOf(requestedIntervalMs, STATIONARY_MIN_DELAY_MS)
                        .coerceAtMost(STATIONARY_MAX_DELAY_MS)
                }
            }.getOrDefault(INACTIVE_DELAY_MS)

            if (nextDelay > 0L && callbacks.containsKey(key)) {
                scheduleStep(key, reference, executor, callerHandler, requestedIntervalMs, packageName, nextDelay)
            }
        }, delayMs, TimeUnit.MILLISECONDS)
        callbacks[key] = future
    }

    private fun dispatchLocation(target: Any, location: Location) {
        val (singleMethod, listMethod) = listenerMethods.getOrPut(target.javaClass) {
            val single = runCatching {
                target.javaClass.getMethod("onLocationChanged", Location::class.java)
            }.getOrNull()
            val list = runCatching {
                target.javaClass.getMethod("onLocationChanged", List::class.java)
            }.getOrNull()
            single to list
        }
        val singleOk = singleMethod != null && runCatching { singleMethod.invoke(target, location) }.isSuccess
        if (singleOk) return
        if (listMethod != null) {
            runCatching { listMethod.invoke(target, listOf(location)) }.onFailure { error ->
                if (MockStateReader.loggingEnabled()) {
                    XposedBridge.log("AtlasMock: synthetic delivery failed: $error")
                }
            }
        }
    }
}

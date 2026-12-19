package dev.aclaniakea.atlasmock.hook

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.PowerManager
import android.os.SystemClock
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

internal object SystemLocationDeliveryHook {
    private const val MAX_TRACKED_REGISTRATIONS = 128
    private const val MOVING_MIN_INTERVAL_MS = 500L
    private const val STATIONARY_MIN_INTERVAL_MS = 2_000L
    private const val STATIONARY_MAX_INTERVAL_MS = 3_000L
    private const val IDLE_TICK_MS = 1_500L
    private const val STATIONARY_TICK_MS = 1_000L
    private const val MOVING_TICK_MS = 500L

    // Track original Location / LocationResult objects intentionally bypassed for BYPASS apps
    // so downstream transport fallback hooks do not rewrite them globally.
    private val bypassedLock = Any()
    private val bypassedObjects: MutableSet<Any> =
        Collections.newSetFromMap(WeakHashMap())

    private class TrackedRegistration(
        val reference: WeakReference<Any>,
        val packageName: String?,
        val requestedIntervalMs: Long,
        val transportRef: WeakReference<Any>?,
        val deliverMethod: Method?,
        @Volatile var lastDeliveredMs: Long = 0L,
    )

    private val trackedRegistrations = ConcurrentHashMap<Int, TrackedRegistration>()
    private val schedulerLock = Any()
    private var scheduledTask: ScheduledFuture<*>? = null
    private val syntheticScheduler by lazy {
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "AtlasMock-SysLoc").apply { isDaemon = true }
        }
    }

    @Volatile private var locationResultClass: Class<*>? = null
    @Volatile private var powerManager: PowerManager? = null

    fun install(classLoader: ClassLoader) {
        locationResultClass = XposedHelpers.findClassIfExists("android.location.LocationResult", classLoader)

        val registrationClasses = listOf(
            "com.android.server.location.provider.LocationProviderManager\$Registration",
            "com.android.server.location.provider.LocationProviderManager\$LocationRegistration",
            "com.android.server.location.provider.LocationProviderManager\$LocationListenerRegistration",
            "com.android.server.location.provider.LocationProviderManager\$LocationPendingIntentRegistration",
            "com.android.server.location.provider.LocationProviderManager\$GetCurrentLocationListenerRegistration",
            "com.android.server.location.LocationProviderManager\$Registration",
            "com.android.server.location.LocationProviderManager\$LocationRegistration",
            "com.android.server.location.LocationProviderManager\$LocationListenerRegistration",
            "com.android.server.location.LocationProviderManager\$LocationPendingIntentRegistration",
            "com.android.server.location.LocationProviderManager\$GetCurrentLocationListenerRegistration",
        )
        registrationClasses.forEach { name ->
            XposedHelpers.findClassIfExists(name, classLoader)?.let { regClass ->
                HookSupport.hookConcreteMethods(regClass, "acceptLocationChange", registrationRewriter)
                HookSupport.hookConcreteMethods(regClass, "onRegister", registerTracker)
                HookSupport.hookConcreteMethods(regClass, "onUnregister", unregisterTracker)
            }
        }

        // Legacy AOSP 8-11 system_server delivery path.
        XposedHelpers.findClassIfExists("com.android.server.location.LocationManagerService\$Receiver", classLoader)
            ?.let { receiverClass ->
                HookSupport.hookConcreteMethods(receiverClass, "callLocationChangedLocked", registrationRewriter)
            }

        val transports = listOf(
            "com.android.server.location.provider.LocationProviderManager\$LocationListenerTransport",
            "com.android.server.location.provider.LocationProviderManager\$LocationPendingIntentTransport",
            "com.android.server.location.provider.LocationProviderManager\$GetCurrentLocationTransport",
            "com.android.server.location.LocationProviderManager\$LocationListenerTransport",
            "com.android.server.location.LocationProviderManager\$LocationPendingIntentTransport",
            "com.android.server.location.LocationProviderManager\$GetCurrentLocationTransport",
        )
        transports.forEach { name ->
            XposedHelpers.findClassIfExists(name, classLoader)?.let { transport ->
                HookSupport.hookConcreteMethods(transport, "deliverOnLocationChanged", deliveryRewriter)
            }
        }
    }

    fun installFusedClient(classLoader: ClassLoader, packageName: String) {
        XposedHelpers.findClassIfExists("com.google.android.gms.location.LocationResult", classLoader)
            ?.let { resultClass ->
                listOf("getLastLocation", "getLocations").forEach { methodName ->
                    HookSupport.hookConcreteMethods(resultClass, methodName, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            if (!param.hasThrowable()) {
                                runCatching {
                                    param.result = LocationRewriter.rewriteArgument(param.result, packageName)
                                }
                            }
                        }
                    })
                }
            }
    }

    private val registerTracker = object : XC_MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            if (param.hasThrowable()) return
            val reg = param.thisObject ?: return
            if (isPassiveRegistration(reg)) return
            val transport = findTransport(reg) ?: return
            val deliverMethod = findDeliverMethod(transport) ?: return
            if (trackedRegistrations.size >= MAX_TRACKED_REGISTRATIONS) {
                pruneStaleRegistrations()
                if (trackedRegistrations.size >= MAX_TRACKED_REGISTRATIONS) return
            }
            val pkg = CallerIdentityResolver.fromRegistration(reg)
            val interval = resolveRequestedIntervalMs(reg)
            val key = System.identityHashCode(reg)
            trackedRegistrations[key] = TrackedRegistration(
                reference = WeakReference(reg),
                packageName = pkg,
                requestedIntervalMs = interval,
                transportRef = WeakReference(transport),
                deliverMethod = deliverMethod,
                lastDeliveredMs = 0L,
            )
            scheduleNextTick(MOVING_TICK_MS)
        }
    }

    private val unregisterTracker = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            val reg = param.thisObject ?: return
            trackedRegistrations.remove(System.identityHashCode(reg))
            if (trackedRegistrations.isEmpty()) cancelScheduler()
        }
    }

    private val registrationRewriter = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            if (param.args.isEmpty()) return
            val original = param.args[0] ?: return
            val reg = param.thisObject ?: return
            trackedRegistrations[System.identityHashCode(reg)]?.lastDeliveredMs = SystemClock.elapsedRealtime()
            val pkg = CallerIdentityResolver.fromRegistration(reg)
            if (MockStateReader.isBypassed(pkg)) {
                markBypassed(original)
                return
            }
            if (LocationRewriter.isAlreadyRewritten(original)) return
            param.args[0] = LocationRewriter.rewriteArgument(original, pkg)
        }
    }

    private val deliveryRewriter = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            if (param.args.isEmpty()) return
            val original = param.args[0] ?: return
            if (isMarkedBypassed(original) || LocationRewriter.isAlreadyRewritten(original)) return
            val pkg = CallerIdentityResolver.fromPendingIntentTransport(param.thisObject)
            if (MockStateReader.isBypassed(pkg)) {
                markBypassed(original)
                return
            }
            param.args[0] = LocationRewriter.rewriteArgument(original, pkg)
        }
    }

    private fun scheduleNextTick(delayMs: Long) {
        synchronized(schedulerLock) {
            if (trackedRegistrations.isEmpty()) {
                scheduledTask?.cancel(false)
                scheduledTask = null
                return
            }
            if (scheduledTask?.isDone == false) return
            scheduledTask = syntheticScheduler.schedule({
                val nextDelay = runCatching { tickSyntheticRegistrations() }.getOrDefault(IDLE_TICK_MS)
                synchronized(schedulerLock) {
                    scheduledTask = null
                }
                if (nextDelay > 0L && trackedRegistrations.isNotEmpty()) {
                    scheduleNextTick(nextDelay)
                }
            }, delayMs, TimeUnit.MILLISECONDS)
        }
    }

    private fun cancelScheduler() {
        synchronized(schedulerLock) {
            scheduledTask?.cancel(false)
            scheduledTask = null
        }
    }

    private fun tickSyntheticRegistrations(): Long {
        if (trackedRegistrations.isEmpty()) return 0L
        if (!MockStateReader.hasAnyActiveMock()) return IDLE_TICK_MS

        val now = SystemClock.elapsedRealtime()
        val interactive = isScreenInteractive()
        var anyMoving = false
        val iterator = trackedRegistrations.entries.iterator()
        while (iterator.hasNext()) {
            val tracked = iterator.next().value
            val reg = tracked.reference.get()
            if (reg == null) {
                iterator.remove()
                continue
            }
            val isRegistered = runCatching {
                XposedHelpers.callMethod(reg, "isRegistered") as? Boolean
            }.getOrNull()
            if (isRegistered == false) {
                iterator.remove()
                continue
            }
            if (isRegistered != true) continue
            val isActive = runCatching {
                XposedHelpers.callMethod(reg, "isActive") as? Boolean
            }.getOrNull()
            if (isActive == false) continue

            val pkg = tracked.packageName
            if (MockStateReader.isBypassed(pkg)) continue
            val state = MockStateReader.readForPackage(pkg) ?: continue
            val moving = state.speed > 0f
            if (moving) anyMoving = true
            if (!interactive && !moving) continue

            val interval = if (moving) {
                maxOf(state.updateIntervalMillis, MOVING_MIN_INTERVAL_MS)
            } else {
                maxOf(tracked.requestedIntervalMs, STATIONARY_MIN_INTERVAL_MS)
                    .coerceAtMost(STATIONARY_MAX_INTERVAL_MS)
            }
            if (now - tracked.lastDeliveredMs < interval) continue
            val delivered = deliverSynthetic(tracked, pkg)
            if (delivered) {
                tracked.lastDeliveredMs = now
            } else {
                iterator.remove()
            }
        }
        if (trackedRegistrations.isEmpty()) return 0L
        return if (anyMoving) MOVING_TICK_MS else STATIONARY_TICK_MS
    }

    private fun deliverSynthetic(tracked: TrackedRegistration, pkg: String?): Boolean {
        val transport = tracked.transportRef?.get() ?: return false
        val method = tracked.deliverMethod ?: return false
        val location = LocationRewriter.rewrite(null, pkg) ?: return false
        val locationResult = createLocationResult(location) ?: return false
        return runCatching {
            if (method.parameterTypes.size == 2) {
                method.invoke(transport, locationResult, null)
            } else {
                method.invoke(transport, locationResult)
            }
            true
        }.getOrElse {
            if (MockStateReader.loggingEnabled()) {
                XposedBridge.log("AtlasMock: system synthetic delivery failed for ${pkg ?: "global"}: $it")
            }
            false
        }
    }

    private fun isPassiveRegistration(reg: Any): Boolean {
        val provider = runCatching { XposedHelpers.callMethod(reg, "getProvider") as? String }.getOrNull()
            ?: runCatching { XposedHelpers.getObjectField(reg, "mProvider") as? String }.getOrNull()
        if (provider == LocationManager.PASSIVE_PROVIDER) return true
        val interval = resolveRequestedIntervalMs(reg)
        return interval == Long.MAX_VALUE
    }

    private fun resolveRequestedIntervalMs(reg: Any): Long {
        val request = runCatching { XposedHelpers.callMethod(reg, "getRequest") }.getOrNull()
            ?: runCatching { XposedHelpers.getObjectField(reg, "mRequest") }.getOrNull()
            ?: return STATIONARY_MIN_INTERVAL_MS
        return runCatching {
            XposedHelpers.callMethod(request, "getIntervalMillis") as Long
        }.getOrDefault(STATIONARY_MIN_INTERVAL_MS)
    }

    private fun isScreenInteractive(): Boolean {
        val pm = powerManager ?: runCatching {
            val activityThread = Class.forName("android.app.ActivityThread")
            val context = activityThread.getDeclaredMethod("currentApplication").invoke(null) as? Context
            context?.getSystemService(PowerManager::class.java)
        }.getOrNull()?.also { powerManager = it }
        return pm?.isInteractive ?: true
    }

    private fun findTransport(reg: Any): Any? {
        runCatching { XposedHelpers.callMethod(reg, "getListener") }.getOrNull()?.let { return it }
        runCatching { XposedHelpers.callMethod(reg, "getTransport") }.getOrNull()?.let { return it }
        listOf("mTransport", "mListener").forEach { field ->
            val value = runCatching { XposedHelpers.getObjectField(reg, field) }.getOrNull()
            if (value != null) return value
        }
        return null
    }

    private fun findDeliverMethod(transport: Any): Method? {
        val methods = transport.javaClass.methods.filter { it.name == "deliverOnLocationChanged" }
        val chosen = methods.firstOrNull { it.parameterTypes.size == 2 }
            ?: methods.firstOrNull { it.parameterTypes.size == 1 }
            ?: return null
        return chosen.apply { isAccessible = true }
    }

    private fun createLocationResult(location: Location): Any? {
        val clazz = locationResultClass ?: return null
        return runCatching {
            XposedHelpers.callStaticMethod(clazz, "create", listOf(location))
        }.getOrNull() ?: runCatching {
            XposedHelpers.callStaticMethod(clazz, "create", arrayOf(location))
        }.getOrNull()
    }

    private fun pruneStaleRegistrations() {
        val iterator = trackedRegistrations.entries.iterator()
        while (iterator.hasNext()) {
            val reg = iterator.next().value.reference.get()
            if (reg == null) {
                iterator.remove()
                continue
            }
            val active = runCatching { XposedHelpers.callMethod(reg, "isRegistered") as? Boolean }.getOrNull()
            if (active == false) iterator.remove()
        }
    }

    private fun markBypassed(value: Any) {
        synchronized(bypassedLock) {
            if (bypassedObjects.size > 512) bypassedObjects.clear()
            bypassedObjects.add(value)
        }
    }

    private fun isMarkedBypassed(value: Any): Boolean =
        synchronized(bypassedLock) {
            value in bypassedObjects
        }
}

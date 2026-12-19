package dev.aclaniakea.atlasmock.hook

import android.app.PendingIntent
import android.os.Binder
import android.os.WorkSource
import de.robv.android.xposed.XposedHelpers
import java.util.concurrent.ConcurrentHashMap

/**
 * Best-effort resolution of the recipient/caller package inside system_server.
 */
internal object CallerIdentityResolver {
    private val ignoredStrings = setOf("gps", "network", "fused", "passive", "gnss", "test")
    private val proxyPackages = setOf(
        "com.google.android.gms",
        "com.android.location.fused",
        "com.oplus.location",
        "com.qualcomm.location",
    )

    @Volatile private var packageManagerBinder: Any? = null
    private val uidPackagesCache = ConcurrentHashMap<Int, Array<String>>()

    fun fromRegistration(target: Any?): String? {
        target ?: return null
        val direct = extractIdentityObject(target)?.let(::packageFromIdentity)
        if (direct != null) {
            if (direct in proxyPackages) {
                resolveWorkSourcePackage(target)?.let { return it }
            }
            return direct
        }
        extractPendingIntent(target)?.let { pendingIntent ->
            runCatching { pendingIntent.creatorPackage }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        }
        runCatching { XposedHelpers.getObjectField(target, "mPackageName") as? String }
            .getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        return null
    }

    private fun resolveWorkSourcePackage(target: Any): String? {
        val request = runCatching { XposedHelpers.callMethod(target, "getRequest") }.getOrNull()
            ?: runCatching { XposedHelpers.getObjectField(target, "mRequest") }.getOrNull()
            ?: return null
        val workSource = runCatching { XposedHelpers.callMethod(request, "getWorkSource") as? WorkSource }.getOrNull()
            ?: return null
        val configured = MockStateReader.activeAppPackages()
        if (configured.isEmpty()) return null
        val count = runCatching { XposedHelpers.callMethod(workSource, "size") as Int }.getOrDefault(0)
        for (index in 0 until count) {
            val pkg = runCatching {
                XposedHelpers.callMethod(workSource, "getPackageName", index) as? String
            }.getOrNull()
            if (pkg != null && pkg in configured) return pkg
            val uid = runCatching {
                XposedHelpers.callMethod(workSource, "getUid", index) as? Int
            }.getOrNull() ?: continue
            val matched = packagesForUid(uid)?.firstOrNull { it in configured }
            if (matched != null) return matched
        }
        return null
    }

    fun fromMethodArgs(args: Array<Any?>): String? {
        for (arg in args) {
            if (arg == null) continue
            val className = arg.javaClass.name
            if (className.endsWith("CallerIdentity") || className.endsWith("Identity")) {
                packageFromIdentity(arg)?.let { return it }
            }
            if (arg is PendingIntent) {
                runCatching { arg.creatorPackage }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        // Check packageName-like string args (ignoring provider names).
        for (arg in args) {
            val value = arg as? String ?: continue
            if (value.isNotBlank() && value.contains('.') && value.lowercase() !in ignoredStrings) {
                return value
            }
        }
        return fromCallingUid()
    }

    fun fromPendingIntentTransport(target: Any?): String? {
        val pendingIntent = extractPendingIntent(target) ?: return null
        return runCatching { pendingIntent.creatorPackage }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun extractIdentityObject(target: Any): Any? {
        runCatching { XposedHelpers.callMethod(target, "getIdentity") }.getOrNull()?.let { return it }
        listOf("mIdentity", "mCallerIdentity", "identity").forEach { field ->
            runCatching { XposedHelpers.getObjectField(target, field) }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun packageFromIdentity(identity: Any): String? {
        runCatching { XposedHelpers.callMethod(identity, "getPackageName") as? String }
            .getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        listOf("mPackageName", "packageName").forEach { field ->
            runCatching { XposedHelpers.getObjectField(identity, field) as? String }
                .getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    private fun extractPendingIntent(target: Any?): PendingIntent? {
        target ?: return null
        listOf("mPendingIntent", "pendingIntent", "mIntent").forEach { field ->
            val value = runCatching { XposedHelpers.getObjectField(target, field) }.getOrNull()
            if (value is PendingIntent) return value
        }
        return null
    }

    private fun fromCallingUid(): String? {
        val uid = runCatching { Binder.getCallingUid() }.getOrNull() ?: return null
        if (uid < 10_000) return null
        val packages = packagesForUid(uid) ?: return null
        if (packages.isEmpty()) return null
        val configured = MockStateReader.activeAppPackages()
        return packages.firstOrNull { it in configured } ?: packages.first()
    }

    private fun packagesForUid(uid: Int): Array<String>? {
        uidPackagesCache[uid]?.let { return it }
        val resolved = runCatching {
            val pm = packageManagerBinder ?: run {
                val activityThread = Class.forName("android.app.ActivityThread")
                activityThread.getDeclaredMethod("getPackageManager").invoke(null).also {
                    packageManagerBinder = it
                }
            }
            val userId = uid / 100_000
            @Suppress("UNCHECKED_CAST")
            runCatching {
                XposedHelpers.callMethod(pm, "getPackagesForUid", uid) as? Array<String>
            }.getOrElse {
                XposedHelpers.callMethod(pm, "getPackagesForUidForUser", uid, userId) as? Array<String>
            }
        }.getOrNull()
        if (resolved != null && resolved.isNotEmpty()) {
            if (uidPackagesCache.size >= 256) uidPackagesCache.clear()
            uidPackagesCache[uid] = resolved
        }
        return resolved
    }
}

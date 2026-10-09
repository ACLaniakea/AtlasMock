package dev.aclaniakea.atlasmock.environment

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

enum class LsposedStatus { CHECKING, RUNNING, NOT_RUNNING, NOT_INSTALLED, UNKNOWN }

/** Checks the framework daemon; module activation and scope remain managed by LSPosed. */
object LsposedBridge {
    suspend fun status(rootAvailable: Boolean): LsposedStatus = withContext(Dispatchers.IO) {
        if (!rootAvailable) return@withContext LsposedStatus.UNKNOWN
        runRoot(
            "if pidof lspd >/dev/null 2>&1; then echo RUNNING; " +
                "elif [ -d /data/adb/lspd ] || " +
                "[ -f /data/adb/modules/zygisk_lsposed/module.prop ] || " +
                "[ -f /data/adb/modules/riru_lsposed/module.prop ]; then echo NOT_RUNNING; " +
                "else echo NOT_INSTALLED; fi"
        ).getOrNull()?.lineSequence()?.lastOrNull()?.let { value ->
            when (value.trim()) {
                "RUNNING" -> LsposedStatus.RUNNING
                "NOT_RUNNING" -> LsposedStatus.NOT_RUNNING
                "NOT_INSTALLED" -> LsposedStatus.NOT_INSTALLED
                else -> LsposedStatus.UNKNOWN
            }
        } ?: LsposedStatus.UNKNOWN
    }

    suspend fun openModuleScope(context: Context): Result<Unit> {
        val uri = Uri.parse("module://${context.packageName}:${Process.myUid() / 100_000}")
        // Standalone managers can be launched without root. Hidden managers live in Shell.
        val managerIntent = context.packageManager.getLaunchIntentForPackage("org.lsposed.manager")
        if (managerIntent != null) {
            val launched = runCatching {
                context.startActivity(managerIntent.setData(uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            if (launched.isSuccess) return Result.success(Unit)
        }
        return withContext(Dispatchers.IO) {
            val filters = runRoot("dumpsys activity broadcasts | grep -B 8 -A 2 'Scheme: \"module\"'")
            val action = filters.getOrNull()?.let(FrameworkBroadcastParser::openManagerAction)
                ?: return@withContext Result.failure(IllegalStateException("LSPosed manager entry unavailable"))
            // The framework owns this protected, boot-specific action and opens its hidden manager.
            runRoot("am broadcast -a '$action' -d '$uri' -p android").mapCatching { output ->
                check(!output.contains("Error:") && !output.contains("Exception")) { output }
            }
        }
    }

    private fun runRoot(command: String): Result<String> = runCatching {
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        try {
            check(process.waitFor(8, TimeUnit.SECONDS)) { "LSPosed command timed out" }
            val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
            check(process.exitValue() == 0) { output }
            output
        } finally {
            process.destroy()
        }
    }
}

package dev.aclaniakea.atlasmock.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import dev.aclaniakea.atlasmock.data.LocalRepository
import dev.aclaniakea.atlasmock.hook.ForegroundAppHook

/**
 * Receives foreground-app notifications from system_server for packages configured with popupOnOpen.
 */
class ForegroundAppReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.getStringExtra(ForegroundAppHook.EXTRA_PACKAGE_NAME)?.trim().orEmpty()
        if (pkg.isEmpty() || pkg == context.packageName) return
        when (intent.action) {
            ForegroundAppHook.ACTION_FOREGROUND_APP -> {
                val rule = LocalRepository(context).appRule(pkg) ?: return
                if (!rule.enabled || !rule.popupOnOpen) return
                if (LocationSimulationService.dispatchForegroundIfRunning(pkg)) return

                val serviceIntent = Intent(context, LocationSimulationService::class.java)
                    .setAction(LocationSimulationService.ACTION_APP_FOREGROUND)
                    .putExtra(LocationSimulationService.EXTRA_PACKAGE_NAME, pkg)

                runCatching {
                    ContextCompat.startForegroundService(context, serviceIntent)
                }.onFailure { fgsError ->
                    runCatching {
                        context.startService(serviceIntent)
                    }.onFailure { bgError ->
                        Log.w("AtlasMockFgReceiver", "Failed to start LocationSimulationService for $pkg (fgs=$fgsError, bg=$bgError)")
                    }
                }
            }
            ForegroundAppHook.ACTION_BACKGROUND_APP -> {
                LocationSimulationService.dispatchBackgroundIfRunning(pkg)
            }
            ForegroundAppHook.ACTION_APP_DIED -> {
                LocationSimulationService.dispatchAppDiedIfRunning(pkg)
            }
        }
    }
}

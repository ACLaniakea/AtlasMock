package dev.aclaniakea.atlasmock.service

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import dev.aclaniakea.atlasmock.data.LocalRepository

/**
 * Unexported synchronous control channel called by system_server (UID 1000) to avoid OEM
 * broadcast deferral (e.g., ColorOS Hans) when target apps enter, leave, or terminate.
 */
class AtlasControlProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return Bundle()
        return when (method) {
            METHOD_PING -> Bundle().apply {
                putBoolean(KEY_OK, true)
                putBoolean(KEY_SERVICE_RUNNING, LocationSimulationService.isRunning())
            }
            METHOD_APP_FOREGROUND -> {
                val pkg = arg?.trim().orEmpty()
                if (pkg.isEmpty() || pkg == ctx.packageName) {
                    return Bundle().apply { putBoolean(KEY_HANDLED, true) }
                }
                val rule = LocalRepository(ctx).appRule(pkg)
                if (rule == null || !rule.enabled || !rule.popupOnOpen) {
                    return Bundle().apply { putBoolean(KEY_HANDLED, true) }
                }
                if (LocationSimulationService.dispatchForegroundIfRunning(pkg)) {
                    Bundle().apply { putBoolean(KEY_HANDLED, true) }
                } else {
                    Bundle().apply { putBoolean(KEY_NEED_SERVICE, true) }
                }
            }
            METHOD_APP_BACKGROUND -> {
                val pkg = arg?.trim().orEmpty()
                if (pkg.isNotEmpty()) {
                    LocationSimulationService.dispatchBackgroundIfRunning(pkg)
                }
                Bundle().apply { putBoolean(KEY_HANDLED, true) }
            }
            METHOD_APP_DIED -> {
                val pkg = arg?.trim().orEmpty()
                if (pkg.isNotEmpty()) {
                    LocationSimulationService.dispatchAppDiedIfRunning(pkg)
                }
                Bundle().apply { putBoolean(KEY_HANDLED, true) }
            }
            else -> Bundle()
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        const val AUTHORITY = "dev.aclaniakea.atlasmock.control"
        const val METHOD_PING = "ping"
        const val METHOD_APP_FOREGROUND = "app_foreground"
        const val METHOD_APP_BACKGROUND = "app_background"
        const val METHOD_APP_DIED = "app_died"
        const val KEY_OK = "ok"
        const val KEY_HANDLED = "handled"
        const val KEY_NEED_SERVICE = "need_service"
        const val KEY_SERVICE_RUNNING = "service_running"
    }
}

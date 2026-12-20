package dev.aclaniakea.atlasmock.sync

import android.content.Context
import dev.aclaniakea.atlasmock.security.LocalCryptoVault

data class WebDavConfig(
    val serverUrl: String = "",
    val remoteDir: String = "/AtlasMock/",
    val username: String = "",
    val password: String = "",
    val syncPassphrase: String = "",
    val autoUpload: Boolean = false,
    val allowLanHttp: Boolean = false,
    val lastSyncAt: Long = 0L,
    val lastSyncSummary: String = "",
) {
    val isConfigured: Boolean
        get() = serverUrl.isNotBlank() && username.isNotBlank() && password.isNotBlank()
}

class WebDavConfigStore(context: Context) {
    private val preferences = context.getSharedPreferences("atlas_mock_webdav", Context.MODE_PRIVATE)

    fun load(): WebDavConfig = WebDavConfig(
        serverUrl = preferences.getString(KEY_SERVER_URL, "").orEmpty(),
        remoteDir = preferences.getString(KEY_REMOTE_DIR, "/AtlasMock/").orEmpty().ifBlank { "/AtlasMock/" },
        username = preferences.getString(KEY_USERNAME, "").orEmpty(),
        password = LocalCryptoVault.decryptOrPlaintext(preferences.getString(KEY_PASSWORD, null)).orEmpty(),
        syncPassphrase = LocalCryptoVault.decryptOrPlaintext(preferences.getString(KEY_SYNC_PASSPHRASE, null)).orEmpty(),
        autoUpload = preferences.getBoolean(KEY_AUTO_UPLOAD, false),
        allowLanHttp = preferences.getBoolean(KEY_ALLOW_LAN_HTTP, false),
        lastSyncAt = preferences.getLong(KEY_LAST_SYNC_AT, 0L),
        lastSyncSummary = preferences.getString(KEY_LAST_SYNC_SUMMARY, "").orEmpty(),
    )

    fun save(config: WebDavConfig) {
        val encryptedPassword = if (config.password.isEmpty()) {
            ""
        } else {
            LocalCryptoVault.encrypt(config.password).getOrDefault(config.password)
        }
        val encryptedPassphrase = if (config.syncPassphrase.isEmpty()) {
            ""
        } else {
            LocalCryptoVault.encrypt(config.syncPassphrase).getOrDefault(config.syncPassphrase)
        }
        preferences.edit()
            .putString(KEY_SERVER_URL, config.serverUrl.trim())
            .putString(KEY_REMOTE_DIR, config.remoteDir.trim().ifBlank { "/AtlasMock/" })
            .putString(KEY_USERNAME, config.username.trim())
            .putString(KEY_PASSWORD, encryptedPassword)
            .putString(KEY_SYNC_PASSPHRASE, encryptedPassphrase)
            .putBoolean(KEY_AUTO_UPLOAD, config.autoUpload)
            .putBoolean(KEY_ALLOW_LAN_HTTP, config.allowLanHttp)
            .putLong(KEY_LAST_SYNC_AT, config.lastSyncAt)
            .putString(KEY_LAST_SYNC_SUMMARY, config.lastSyncSummary)
            .apply()
    }

    fun updateLastSync(timestamp: Long, summary: String) {
        preferences.edit()
            .putLong(KEY_LAST_SYNC_AT, timestamp)
            .putString(KEY_LAST_SYNC_SUMMARY, summary)
            .apply()
    }

    private companion object {
        const val KEY_SERVER_URL = "server_url"
        const val KEY_REMOTE_DIR = "remote_dir"
        const val KEY_USERNAME = "username"
        const val KEY_PASSWORD = "password"
        const val KEY_SYNC_PASSPHRASE = "sync_passphrase"
        const val KEY_AUTO_UPLOAD = "auto_upload"
        const val KEY_ALLOW_LAN_HTTP = "allow_lan_http"
        const val KEY_LAST_SYNC_AT = "last_sync_at"
        const val KEY_LAST_SYNC_SUMMARY = "last_sync_summary"
    }
}

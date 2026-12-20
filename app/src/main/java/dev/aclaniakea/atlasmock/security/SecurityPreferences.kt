package dev.aclaniakea.atlasmock.security

import android.content.Context

class SecurityPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("atlas_mock_security", Context.MODE_PRIVATE)

    var localEncryptionEnabled: Boolean
        get() = preferences.getBoolean(KEY_LOCAL_ENCRYPTION, true)
        set(value) = preferences.edit().putBoolean(KEY_LOCAL_ENCRYPTION, value).apply()

    var biometricLockEnabled: Boolean
        get() = preferences.getBoolean(KEY_BIOMETRIC_LOCK, false)
        set(value) = preferences.edit().putBoolean(KEY_BIOMETRIC_LOCK, value).apply()

    var lockTimeoutSeconds: Int
        get() = preferences.getInt(KEY_LOCK_TIMEOUT_SECONDS, 60)
        set(value) = preferences.edit().putInt(KEY_LOCK_TIMEOUT_SECONDS, value.coerceIn(0, 3600)).apply()

    var blockScreenshots: Boolean
        get() = preferences.getBoolean(KEY_BLOCK_SCREENSHOTS, false)
        set(value) = preferences.edit().putBoolean(KEY_BLOCK_SCREENSHOTS, value).apply()

    private companion object {
        const val KEY_LOCAL_ENCRYPTION = "local_encryption_enabled"
        const val KEY_BIOMETRIC_LOCK = "biometric_lock_enabled"
        const val KEY_LOCK_TIMEOUT_SECONDS = "lock_timeout_seconds"
        const val KEY_BLOCK_SCREENSHOTS = "block_screenshots"
    }
}

package dev.aclaniakea.atlasmock.security

import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

sealed class SyncCryptoException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class MissingPassphrase : SyncCryptoException("Cloud backup is encrypted; please enter the sync passphrase")
    class WrongPassphrase(cause: Throwable? = null) : SyncCryptoException("Incorrect sync passphrase or corrupted backup", cause)
    class InvalidEnvelope(detail: String, cause: Throwable? = null) : SyncCryptoException(detail, cause)
}

/**
 * Pure-JVM end-to-end encryption envelope for WebDAV cloud sync snapshots.
 * Uses PBKDF2WithHmacSHA256 (120,000 iterations) + AES-256-GCM.
 */
object SyncCrypto {
    const val FORMAT = "atlasmock-e2ee-v1"
    const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    const val DEFAULT_ITERATIONS = 120_000

    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private const val MIN_ITERATIONS = 10_000
    private const val MAX_ITERATIONS = 1_000_000
    private const val PASSPHRASE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    private val secureRandom = SecureRandom()

    fun isEncryptedEnvelope(raw: String): Boolean = runCatching {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{")) return false
        JSONObject(trimmed).optString("format") == FORMAT
    }.getOrDefault(false)

    fun encrypt(plainJson: String, passphrase: String, iterations: Int = DEFAULT_ITERATIONS): String {
        require(passphrase.isNotBlank()) { "Sync passphrase must not be blank" }
        val salt = ByteArray(SALT_BYTES).also(secureRandom::nextBytes)
        val iv = ByteArray(IV_BYTES).also(secureRandom::nextBytes)
        val key = deriveKey(passphrase, salt, iterations)
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        val encoder = Base64.getEncoder()
        return JSONObject()
            .put("format", FORMAT)
            .put("kdf", KDF_ALGORITHM)
            .put("iterations", iterations)
            .put("salt", encoder.encodeToString(salt))
            .put("iv", encoder.encodeToString(iv))
            .put("ciphertext", encoder.encodeToString(ciphertext))
            .toString()
    }

    fun decrypt(envelopeJson: String, passphrase: String): Result<String> {
        if (passphrase.isBlank()) {
            return Result.failure(SyncCryptoException.MissingPassphrase())
        }
        return runCatching {
            val json = JSONObject(envelopeJson)
            if (json.optString("format") != FORMAT) {
                throw SyncCryptoException.InvalidEnvelope("Unsupported backup format")
            }
            val kdf = json.optString("kdf", KDF_ALGORITHM)
            if (kdf != KDF_ALGORITHM) {
                throw SyncCryptoException.InvalidEnvelope("Unsupported KDF: $kdf")
            }
            val iterations = json.optInt("iterations", DEFAULT_ITERATIONS)
            if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
                throw SyncCryptoException.InvalidEnvelope("Invalid KDF iterations: $iterations")
            }
            val decoder = Base64.getDecoder()
            val salt = decoder.decode(json.getString("salt"))
            val iv = decoder.decode(json.getString("iv"))
            val ciphertext = decoder.decode(json.getString("ciphertext"))
            if (salt.isEmpty() || iv.size != IV_BYTES || ciphertext.isEmpty()) {
                throw SyncCryptoException.InvalidEnvelope("Malformed encrypted backup payload")
            }
            val key = deriveKey(passphrase, salt, iterations)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            try {
                String(cipher.doFinal(ciphertext), Charsets.UTF_8)
            } catch (badTag: AEADBadTagException) {
                throw SyncCryptoException.WrongPassphrase(badTag)
            }
        }.recoverCatching { error ->
            when (error) {
                is SyncCryptoException -> throw error
                else -> throw SyncCryptoException.InvalidEnvelope("Failed to parse encrypted backup", error)
            }
        }
    }

    fun generatePassphrase(): String = buildString {
        repeat(4) { group ->
            if (group > 0) append('-')
            repeat(4) {
                append(PASSPHRASE_ALPHABET[secureRandom.nextInt(PASSPHRASE_ALPHABET.length)])
            }
        }
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_BITS)
        try {
            val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
            val bytes = factory.generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}

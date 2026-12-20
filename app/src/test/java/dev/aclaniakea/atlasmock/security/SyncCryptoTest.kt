package dev.aclaniakea.atlasmock.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncCryptoTest {
    @Test
    fun roundTripsEncryptedSnapshotWithCorrectPassphrase() {
        val plain = """{"schemaVersion":1,"history":[{"name":"Tokyo"}]}"""
        val envelope = SyncCrypto.encrypt(plain, "TEST-PASS-2026", iterations = 10_000)

        assertTrue(SyncCrypto.isEncryptedEnvelope(envelope))
        assertFalse(envelope.contains("Tokyo"))
        val decrypted = SyncCrypto.decrypt(envelope, "TEST-PASS-2026")
        assertTrue(decrypted.isSuccess)
        assertEquals(plain, decrypted.getOrThrow())
    }

    @Test
    fun rejectsMissingAndWrongPassphrase() {
        val envelope = SyncCrypto.encrypt("""{"hello":"world"}""", "RIGHT-KEY", iterations = 10_000)

        val missing = SyncCrypto.decrypt(envelope, "")
        assertTrue(missing.exceptionOrNull() is SyncCryptoException.MissingPassphrase)

        val wrong = SyncCrypto.decrypt(envelope, "WRONG-KEY")
        assertTrue(wrong.exceptionOrNull() is SyncCryptoException.WrongPassphrase)
    }

    @Test
    fun detectsPlainJsonAndInvalidEnvelope() {
        assertFalse(SyncCrypto.isEncryptedEnvelope("""{"schemaVersion":1}"""))
        assertFalse(SyncCrypto.isEncryptedEnvelope("not-json"))
        val invalid = SyncCrypto.decrypt("""{"format":"atlasmock-e2ee-v1","ciphertext":"bad"}""", "KEY")
        assertTrue(invalid.exceptionOrNull() is SyncCryptoException.InvalidEnvelope)
    }

    @Test
    fun generatesFormattedRandomPassphrases() {
        val a = SyncCrypto.generatePassphrase()
        val b = SyncCrypto.generatePassphrase()
        assertTrue(a.matches(Regex("[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}")))
        assertNotEquals(a, b)
    }
}

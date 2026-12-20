package dev.aclaniakea.atlasmock.sync

import dev.aclaniakea.atlasmock.security.SyncCrypto

enum class RestoreMode { MERGE, OVERWRITE }

data class RemotePreview(
    val snapshot: SyncSnapshot,
    val wasEncrypted: Boolean,
)

object WebDavSyncManager {
    fun testConnection(config: WebDavConfig): Result<Boolean> =
        WebDavClient.testConnection(config)

    fun upload(config: WebDavConfig, snapshot: SyncSnapshot): Result<Boolean> = runCatching {
        val plain = SyncSnapshotCodec.encode(snapshot)
        val encrypted = config.syncPassphrase.isNotBlank()
        val payload = if (encrypted) {
            SyncCrypto.encrypt(plain, config.syncPassphrase)
        } else {
            plain
        }
        WebDavClient.upload(config, payload).getOrThrow()
        encrypted
    }

    fun fetchRemote(config: WebDavConfig): Result<RemotePreview> = runCatching {
        val raw = WebDavClient.download(config).getOrThrow()
        val wasEncrypted = SyncCrypto.isEncryptedEnvelope(raw)
        val plain = if (wasEncrypted) {
            SyncCrypto.decrypt(raw, config.syncPassphrase).getOrThrow()
        } else {
            raw
        }
        val snapshot = SyncSnapshotCodec.decode(plain).getOrThrow()
        RemotePreview(snapshot = snapshot, wasEncrypted = wasEncrypted)
    }
}

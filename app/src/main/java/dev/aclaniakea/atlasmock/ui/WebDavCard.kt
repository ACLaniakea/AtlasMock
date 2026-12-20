package dev.aclaniakea.atlasmock.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.aclaniakea.atlasmock.AtlasUiState
import dev.aclaniakea.atlasmock.AtlasViewModel
import dev.aclaniakea.atlasmock.WebDavSyncStatus
import dev.aclaniakea.atlasmock.security.SyncCrypto
import dev.aclaniakea.atlasmock.sync.RestoreMode
import java.text.DateFormat
import java.util.Date

private enum class WebDavPreset(val url: String) {
    JIANGUOYUN("https://dav.jianguoyun.com/dav/"),
    NEXTCLOUD("https://your-host/remote.php/dav/files/user/"),
    CUSTOM(""),
}

@Composable
fun WebDavCard(
    state: AtlasUiState,
    viewModel: AtlasViewModel,
    english: Boolean,
) {
    fun t(zh: String, en: String) = if (english) en else zh
    val context = LocalContext.current
    val persisted = state.webDavConfig

    var serverUrl by remember { mutableStateOf(persisted.serverUrl) }
    var remoteDir by remember { mutableStateOf(persisted.remoteDir.ifBlank { "/AtlasMock/" }) }
    var username by remember { mutableStateOf(persisted.username) }
    var password by remember { mutableStateOf(persisted.password) }
    var syncPassphrase by remember { mutableStateOf(persisted.syncPassphrase) }
    var autoUpload by remember { mutableStateOf(persisted.autoUpload) }
    var allowLanHttp by remember { mutableStateOf(persisted.allowLanHttp) }
    var showPassword by remember { mutableStateOf(false) }
    var showPassphrase by remember { mutableStateOf(false) }

    LaunchedEffect(persisted.autoUpload, persisted.allowLanHttp) {
        autoUpload = persisted.autoUpload
        allowLanHttp = persisted.allowLanHttp
    }

    fun currentConfig() = persisted.copy(
        serverUrl = serverUrl.trim(),
        remoteDir = remoteDir.trim().ifBlank { "/AtlasMock/" },
        username = username.trim(),
        password = password,
        syncPassphrase = syncPassphrase,
        autoUpload = autoUpload,
        allowLanHttp = allowLanHttp,
    )

    val busy = state.webDavStatus is WebDavSyncStatus.Busy
    val e2eeEnabled = syncPassphrase.isNotBlank()

    AtlasCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.CloudUpload, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(t("WebDAV 云同步", "WebDAV cloud sync"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (e2eeEnabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        if (e2eeEnabled) t("E2EE 已启用", "E2EE on") else t("未加密传输", "Unencrypted JSON"),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (e2eeEnabled) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Text(
                t(
                    "同步收藏点、路线、分应用规则与常规/Hook/外观设置（不含 WebDAV 账号与密钥）。",
                    "Syncs saved points, routes, per-app rules, and app/Hook/theme settings (excludes credentials).",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    WebDavPreset.JIANGUOYUN to t("坚果云", "Jianguoyun"),
                    WebDavPreset.NEXTCLOUD to "Nextcloud",
                    WebDavPreset.CUSTOM to t("自定义", "Custom"),
                ).forEach { (preset, label) ->
                    FilterChip(
                        selected = when (preset) {
                            WebDavPreset.JIANGUOYUN -> serverUrl.contains("jianguoyun.com")
                            WebDavPreset.NEXTCLOUD -> serverUrl.contains("remote.php/dav")
                            WebDavPreset.CUSTOM -> serverUrl.isBlank() || (!serverUrl.contains("jianguoyun.com") && !serverUrl.contains("remote.php/dav"))
                        },
                        onClick = {
                            if (preset.url.isNotEmpty()) serverUrl = preset.url
                        },
                        label = { Text(label, maxLines = 1) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                label = { Text(t("服务器地址", "Server URL")) },
                placeholder = { Text("https://dav.jianguoyun.com/dav/") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = remoteDir,
                onValueChange = { remoteDir = it },
                label = { Text(t("远程目录", "Remote folder")) },
                placeholder = { Text("/AtlasMock/") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text(t("用户名 / 邮箱", "Username")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(t("应用密码 / 授权码", "Password / app token")) },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = t("显示或隐藏密码", "Toggle password visibility"),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = syncPassphrase,
                onValueChange = { syncPassphrase = it },
                label = { Text(t("云端同步密钥（可选 E2EE）", "Sync passphrase (optional E2EE)")) },
                supportingText = {
                    Text(
                        t(
                            "留空时仅依赖 HTTPS；填写后使用 PBKDF2 + AES-256-GCM 端到端加密上传。",
                            "Optional. When set, backups are E2EE-encrypted with PBKDF2 + AES-256-GCM.",
                        ),
                    )
                },
                singleLine = true,
                visualTransformation = if (showPassphrase) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            syncPassphrase = SyncCrypto.generatePassphrase()
                            showPassphrase = true
                        }) {
                            Icon(Icons.Outlined.Key, contentDescription = t("生成随机密钥", "Generate passphrase"))
                        }
                        IconButton(onClick = { showPassphrase = !showPassphrase }) {
                            Icon(
                                if (showPassphrase) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = t("显示或隐藏密钥", "Toggle passphrase visibility"),
                            )
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (syncPassphrase.isNotBlank()) {
                OutlinedButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("AtlasMock Sync Key", syncPassphrase))
                        Toast.makeText(context, t("同步密钥已复制", "Passphrase copied"), Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(t("复制同步密钥（请妥善保存）", "Copy sync passphrase"))
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t("修改后自动上传", "Auto-upload after changes"))
                    Text(
                        t("数据或设置变更 5 秒后自动同步至云端", "Uploads 5s after local changes"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = autoUpload,
                    onCheckedChange = { checked ->
                        autoUpload = checked
                        viewModel.saveWebDavConfig(currentConfig().copy(autoUpload = checked))
                    },
                )
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t("允许局域网 HTTP", "Allow LAN HTTP"))
                    Text(
                        t("仅对 192.168/10/172.16、.local 等内网地址放行", "Only for RFC1918 / .local / NAS hosts"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = allowLanHttp,
                    onCheckedChange = { checked ->
                        allowLanHttp = checked
                        viewModel.saveWebDavConfig(currentConfig().copy(allowLanHttp = checked))
                    },
                )
            }

            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { viewModel.testWebDavConnection(currentConfig()) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(t("测试连接并保存配置", "Test connection & save"))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { viewModel.uploadToWebDav(currentConfig()) },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(t("立即上传", "Upload now"))
                    }
                    FilledTonalButton(
                        onClick = { viewModel.fetchWebDavBackup(currentConfig()) },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(t("从云端恢复", "Restore"))
                    }
                }
            }

            when (val status = state.webDavStatus) {
                is WebDavSyncStatus.Busy -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(status.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                is WebDavSyncStatus.Success -> Text(
                    status.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                is WebDavSyncStatus.Error -> Text(
                    status.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                WebDavSyncStatus.Idle -> Unit
            }

            if (persisted.lastSyncAt > 0L) {
                val formattedTime = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    .format(Date(persisted.lastSyncAt))
                Text(
                    t("上次同步：$formattedTime · ${persisted.lastSyncSummary}", "Last sync: $formattedTime · ${persisted.lastSyncSummary}"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    state.pendingRemotePreview?.let { preview ->
        val snap = preview.snapshot
        val timeText = if (snap.exportedAt > 0L) {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(snap.exportedAt))
        } else {
            t("未知时间", "Unknown")
        }
        AlertDialog(
            onDismissRequest = viewModel::dismissRemotePreview,
            title = { Text(t("恢复云端备份", "Restore cloud backup"), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        t("来源设备：${snap.deviceName.ifBlank { "未知" }}", "Device: ${snap.deviceName.ifBlank { "Unknown" }}"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(t("备份时间：$timeText", "Backed up: $timeText"), style = MaterialTheme.typography.bodySmall)
                    Text(
                        t(
                            "加密状态：${if (preview.wasEncrypted) "端到端加密（已解密）" else "明文 JSON"}",
                            "Encryption: ${if (preview.wasEncrypted) "E2EE (decrypted)" else "Plaintext JSON"}",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        t(
                            "包含：${snap.history.size} 个收藏点、${snap.routes.size} 条路线、${snap.appRules.size} 条应用规则${if (snap.settings != null) " 及设置" else ""}",
                            "Contains: ${snap.history.size} points, ${snap.routes.size} routes, ${snap.appRules.size} rules${if (snap.settings != null) " + settings" else ""}",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            confirmButton = {
                Button(onClick = { viewModel.applyRemoteBackup(RestoreMode.MERGE) }) {
                    Text(t("智能合并", "Smart merge"))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = viewModel::dismissRemotePreview) {
                        Text(t("取消", "Cancel"))
                    }
                    OutlinedButton(onClick = { viewModel.applyRemoteBackup(RestoreMode.OVERWRITE) }) {
                        Text(t("覆盖本地", "Overwrite"))
                    }
                }
            },
        )
    }
}

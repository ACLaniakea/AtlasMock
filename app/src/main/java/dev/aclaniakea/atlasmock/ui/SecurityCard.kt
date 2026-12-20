package dev.aclaniakea.atlasmock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.aclaniakea.atlasmock.AtlasUiState
import dev.aclaniakea.atlasmock.AtlasViewModel

@Composable
fun SecurityCard(
    state: AtlasUiState,
    viewModel: AtlasViewModel,
    english: Boolean,
    onRequestBiometricAuth: (title: String, subtitle: String, onSuccess: () -> Unit, onError: (String) -> Unit) -> Unit,
) {
    fun t(zh: String, en: String) = if (english) en else zh
    val security = state.security

    AtlasCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Lock, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(t("本机安全与隐私", "Security & privacy"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (security.dataEncryptedOnDisk) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        if (security.dataEncryptedOnDisk) "AES-256-GCM" else t("明文", "Plain"),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (security.dataEncryptedOnDisk) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t("本机加密存储", "Local encrypted storage"))
                    Text(
                        t(
                            "使用 Android Keystore 加密收藏点、路线、分应用规则与 WebDAV 凭据",
                            "Encrypts points, routes, app rules, and WebDAV credentials via Android Keystore",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = security.localEncryptionEnabled,
                    onCheckedChange = viewModel::setLocalEncryptionEnabled,
                    enabled = security.keystoreAvailable,
                )
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t("生物识别应用锁", "Biometric app lock"))
                    Text(
                        if (security.biometricAvailable) {
                            t("打开或返回前台时使用指纹 / 面部 / 锁屏验证", "Require biometric or device credential on open")
                        } else {
                            t("请先在系统设置中启用指纹、面部或锁屏密码", "Enable biometric or screen lock in system settings first")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = security.biometricLockEnabled,
                    enabled = security.biometricAvailable,
                    onCheckedChange = { targetEnabled ->
                        onRequestBiometricAuth(
                            t("验证身份", "Verify identity"),
                            if (targetEnabled) {
                                t("验证后启用生物识别应用锁", "Confirm to enable biometric app lock")
                            } else {
                                t("验证后关闭生物识别应用锁", "Confirm to disable biometric app lock")
                            },
                            { viewModel.setBiometricLockEnabled(targetEnabled) },
                            { },
                        )
                    },
                )
            }

            if (security.biometricLockEnabled) {
                Text(t("后台自动锁定延时", "Auto-lock delay"), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        0 to t("立即", "Immediate"),
                        60 to t("1 分钟", "1 min"),
                        300 to t("5 分钟", "5 min"),
                    ).forEach { (seconds, label) ->
                        FilterChip(
                            selected = security.lockTimeoutSeconds == seconds,
                            onClick = { viewModel.setLockTimeoutSeconds(seconds) },
                            label = { Text(label, maxLines = 1) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t("禁止截屏与后台预览", "Block screenshots & recents preview"))
                    Text(
                        t("启用 FLAG_SECURE 保护坐标与密钥隐私", "Applies FLAG_SECURE to protect coordinates and keys"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = security.blockScreenshots,
                    onCheckedChange = viewModel::setBlockScreenshots,
                )
            }
        }
    }
}

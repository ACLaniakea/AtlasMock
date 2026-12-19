package dev.aclaniakea.atlasmock.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.aclaniakea.atlasmock.AtlasUiState
import dev.aclaniakea.atlasmock.AtlasViewModel
import dev.aclaniakea.atlasmock.BuildConfig
import dev.aclaniakea.atlasmock.util.UpdateCheckState
import dev.aclaniakea.atlasmock.util.UpdateChecker

@Composable
internal fun AboutCard(
    state: AtlasUiState,
    viewModel: AtlasViewModel,
    english: Boolean,
) {
    fun t(cn: String, en: String) = if (english) en else cn
    val context = LocalContext.current
    var showAboutDialog by remember { mutableStateOf(false) }

    val updateState = state.updateState
    val checking = updateState is UpdateCheckState.Checking
    val updateSubtitle = when (updateState) {
        is UpdateCheckState.Idle -> t("从 GitHub Releases 检查新版本", "Check GitHub Releases for updates")
        is UpdateCheckState.Checking -> t("正在连接 GitHub…", "Checking GitHub…")
        is UpdateCheckState.UpToDate -> {
            val tag = updateState.latestTag?.let { " ($it)" }.orEmpty()
            t("当前已是最新版本$tag", "Up to date$tag")
        }
        is UpdateCheckState.UpdateAvailable -> t(
            "发现新版本 ${updateState.release.tagName}",
            "Update available: ${updateState.release.tagName}",
        )
        is UpdateCheckState.Error -> t(
            "检查失败：${updateState.message}",
            "Check failed: ${updateState.message}",
        )
    }

    AtlasCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t("关于 Atlas Mock", "About Atlas Mock"), style = MaterialTheme.typography.titleMedium)
                    Text(
                        "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text(
                        "GPL-3.0-only",
                        Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            AboutActionRow(
                icon = Icons.Outlined.SystemUpdate,
                title = t("检查更新", "Check for updates"),
                subtitle = updateSubtitle,
                highlight = updateState is UpdateCheckState.UpdateAvailable,
                trailing = {
                    if (checking) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                onClick = { if (!checking) viewModel.checkForUpdates() },
            )

            AboutActionRow(
                icon = Icons.Outlined.Code,
                title = t("GitHub 仓库", "GitHub repository"),
                subtitle = "ACLaniakea/AtlasMock",
                onClick = { openExternalUrl(context, UpdateChecker.REPO_URL) },
            )

            AboutActionRow(
                icon = Icons.Outlined.BugReport,
                title = t("问题反馈与建议", "Report an issue"),
                subtitle = t("提交 Issue 或查看已知问题", "Open an issue on GitHub"),
                onClick = { openExternalUrl(context, UpdateChecker.ISSUES_URL) },
            )

            AboutActionRow(
                icon = Icons.Outlined.Info,
                title = t("关于与开源许可", "About & open-source notices"),
                subtitle = t("免责声明、依赖组件与诊断信息", "Disclaimer, notices, and diagnostics"),
                onClick = { showAboutDialog = true },
            )
        }
    }

    if (updateState is UpdateCheckState.UpdateAvailable) {
        val release = updateState.release
        AlertDialog(
            onDismissRequest = viewModel::dismissUpdateState,
            title = { Text(t("发现新版本 ${release.tagName}", "Update available: ${release.tagName}")) },
            text = {
                Column(
                    Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        t(
                            "当前版本：v${updateState.currentVersion} → 最新版本：${release.tagName}",
                            "Current: v${updateState.currentVersion} → Latest: ${release.tagName}",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (release.publishedAt.isNotBlank()) {
                        Text(
                            t("发布时间：${release.publishedAt}", "Published: ${release.publishedAt}"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (release.notes.isNotBlank()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(release.notes, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                if (release.downloadUrl != null) {
                    Button(onClick = {
                        openExternalUrl(context, release.downloadUrl)
                        viewModel.dismissUpdateState()
                    }) {
                        Text(t("下载 APK", "Download APK"))
                    }
                } else {
                    Button(onClick = {
                        openExternalUrl(context, release.htmlUrl)
                        viewModel.dismissUpdateState()
                    }) {
                        Text(t("打开发布页", "Open Releases"))
                    }
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (release.downloadUrl != null) {
                        TextButton(onClick = { openExternalUrl(context, release.htmlUrl) }) {
                            Text(t("发布页", "Notes"))
                        }
                    }
                    TextButton(onClick = viewModel::dismissUpdateState) {
                        Text(t("稍后", "Later"))
                    }
                }
            },
        )
    }

    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            title = { Text(t("关于与开源许可", "About & open-source notices")) },
            text = {
                Column(
                    Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "Atlas Mock v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "${BuildConfig.APPLICATION_ID} · GPL-3.0-only",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(t("仅限合法测试", "Testing-only notice"), style = MaterialTheme.typography.labelLarge)
                    Text(
                        t(
                            "本工具仅用于对你拥有或已获明确授权的设备、应用和服务进行合法调试与测试。模拟位置保留 atlasmock.active 标记，不提供隐藏模拟状态的功能。",
                            "For lawful, authorized debugging and testing only. Mock locations carry the atlasmock.active extra and the app does not conceal mock state.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(t("第三方组件与数据", "Third-party components & data"), style = MaterialTheme.typography.labelLarge)
                    Text(
                        "• AndroidX / Jetpack Compose / Material 3 (Apache-2.0)\n" +
                            "• Kotlin (Apache-2.0)\n" +
                            "• osmdroid 6.1.20 (Apache-2.0)\n" +
                            "• Xposed API 82 (Apache-2.0)\n" +
                            "• OpenStreetMap (ODbL) · Nominatim · Copernicus DEM / Open-Meteo · Esri World Imagery",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = { copyDiagnostics(context, state, english) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(t("复制诊断信息", "Copy diagnostics"))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) { Text(t("关闭", "Close")) }
            },
        )
    }
}

@Composable
private fun AboutActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    highlight: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

private fun openExternalUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun copyDiagnostics(context: Context, state: AtlasUiState, english: Boolean) {
    val text = buildString {
        appendLine("Atlas Mock v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("Package: ${BuildConfig.APPLICATION_ID}")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        appendLine("Root: ${state.rootAvailable}")
        appendLine("LSPosed: ${state.lsposedStatus}")
        appendLine("Battery Unrestricted: ${state.ignoringBatteryOptimizations}")
        appendLine("Overlay Granted: ${state.overlayPermissionGranted}")
        appendLine("Per-app Rules: ${state.appRules.count { it.enabled }} enabled / ${state.appRules.size} total")
    }
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard?.setPrimaryClip(ClipData.newPlainText("AtlasMock Diagnostics", text))
    Toast.makeText(
        context,
        if (english) "Diagnostics copied" else "诊断信息已复制",
        Toast.LENGTH_SHORT,
    ).show()
}

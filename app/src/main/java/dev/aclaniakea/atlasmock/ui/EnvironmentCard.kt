package dev.aclaniakea.atlasmock.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.aclaniakea.atlasmock.AtlasUiState
import dev.aclaniakea.atlasmock.environment.LsposedStatus

@Composable
internal fun EnvironmentCard(
    state: AtlasUiState,
    english: Boolean,
    onRefresh: () -> Unit,
    onOpenScope: () -> Unit,
) {
    fun label(chinese: String, englishText: String) = if (english) englishText else chinese
    val checking = state.lsposedStatus == LsposedStatus.CHECKING
    AtlasCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label("运行环境", "Environment"),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                IconButton(onClick = onRefresh, enabled = !checking) {
                    Icon(Icons.Outlined.Refresh, label("重新检测运行环境", "Refresh environment status"))
                }
            }
            EnvironmentStatusRow(
                icon = Icons.Outlined.AdminPanelSettings,
                title = "Root",
                status = when (state.rootAvailable) {
                    null -> label("正在检测", "Checking")
                    true -> label("已授予超级用户权限", "Superuser access granted")
                    false -> label("未获得超级用户权限", "Superuser access unavailable")
                },
                available = state.rootAvailable,
                checking = state.rootAvailable == null,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            EnvironmentStatusRow(
                icon = Icons.Outlined.Extension,
                title = "LSPosed",
                status = when (state.lsposedStatus) {
                    LsposedStatus.CHECKING -> label("正在检测框架", "Checking framework")
                    LsposedStatus.RUNNING -> label("框架已运行", "Framework running")
                    LsposedStatus.NOT_RUNNING -> label("框架未运行", "Framework not running")
                    LsposedStatus.NOT_INSTALLED -> label("未检测到框架", "Framework not found")
                    LsposedStatus.UNKNOWN -> label("无法确认框架状态", "Framework status unknown")
                },
                available = when (state.lsposedStatus) {
                    LsposedStatus.RUNNING -> true
                    LsposedStatus.NOT_RUNNING, LsposedStatus.NOT_INSTALLED -> false
                    else -> null
                },
                checking = checking,
            )
            Text(
                when (state.lsposedStatus) {
                    LsposedStatus.UNKNOWN -> if (state.rootAvailable == false) {
                        label("请授予 Root 权限后重新检测。", "Grant root access, then refresh the status.")
                    } else {
                        label("暂时无法读取框架状态，请重新检测或在 LSPosed 中确认。", "Refresh the status or check the framework in LSPosed.")
                    }
                    LsposedStatus.NOT_RUNNING -> label("请在 Root 管理器中启用 LSPosed 并重启设备。", "Enable LSPosed in your root manager and restart the device.")
                    LsposedStatus.NOT_INSTALLED -> label("安装并启用 LSPosed 后，重启设备再试。", "Install and enable LSPosed, then restart the device.")
                    else -> label("模块启用状态与作用域请在 LSPosed 中确认。", "Check module activation and scope in LSPosed.")
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                label(
                    "推荐作用域：系统框架、融合定位、Google Play 服务及厂商定位服务。运动传感器模拟还需勾选实际使用的目标应用。",
                    "Recommended scope: system framework, fused location, Google Play services, and vendor location services. For motion sensors, also select the target app.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(
                onClick = onOpenScope,
                enabled = !checking && !state.openingLsposed &&
                    state.lsposedStatus != LsposedStatus.NOT_INSTALLED &&
                    state.lsposedStatus != LsposedStatus.NOT_RUNNING,
                modifier = Modifier.align(Alignment.End),
            ) {
                if (state.openingLsposed) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                } else {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(ButtonDefaults.IconSize))
                }
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(if (state.openingLsposed) label("正在打开…", "Opening…") else label("打开作用域设置", "Open scope settings"))
            }
        }
    }
}

@Composable
private fun EnvironmentStatusRow(
    icon: ImageVector,
    title: String,
    status: String,
    available: Boolean?,
    checking: Boolean,
) {
    val statusColor = when (available) {
        true -> MaterialTheme.colorScheme.primary
        false -> MaterialTheme.colorScheme.error
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(status, style = MaterialTheme.typography.bodyMedium, color = statusColor)
        }
        if (checking) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        } else {
            Icon(
                imageVector = when (available) {
                    true -> Icons.Outlined.CheckCircle
                    false -> Icons.Outlined.ErrorOutline
                    null -> Icons.Outlined.Info
                },
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = statusColor,
            )
        }
    }
}

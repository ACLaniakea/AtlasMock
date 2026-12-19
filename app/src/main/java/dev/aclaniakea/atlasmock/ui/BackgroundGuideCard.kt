package dev.aclaniakea.atlasmock.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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

@Composable
internal fun BackgroundGuideCard(
    state: AtlasUiState,
    english: Boolean,
) {
    fun t(cn: String, en: String) = if (english) en else cn
    val context = LocalContext.current
    var showWizard by remember { mutableStateOf(false) }

    AtlasCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(t("后台运行与保活", "Background & keep-alive"), style = MaterialTheme.typography.titleMedium)
            Text(
                t(
                    "分应用固定位置与真实放行保存在系统属性中，被系统清理后仍可继续生效（重启失效）；但独立路线推进与打开应用自动弹窗需要 AtlasMock 保持后台运行。",
                    "Per-app fixed/bypass rules live in system properties and survive background cleanup (cleared on reboot). Route playback and auto-popup overlays require background operation.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            GuideStatusRow(
                icon = Icons.Outlined.BatteryChargingFull,
                title = t("忽略电池优化", "Ignore battery optimization"),
                ok = state.ignoringBatteryOptimizations,
                okText = t("已允许无限制", "Unrestricted"),
                pendingText = t("未允许（可能被冻结）", "Restricted (may freeze)"),
                actionText = t("设置", "Allow"),
                onAction = { requestIgnoreBatteryOptimization(context) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            GuideStatusRow(
                icon = Icons.Outlined.Layers,
                title = t("悬浮窗权限", "Display over other apps"),
                ok = state.overlayPermissionGranted,
                okText = t("已授权", "Granted"),
                pendingText = t("未授权（胶囊弹窗不可用）", "Denied (overlay unavailable)"),
                actionText = t("设置", "Grant"),
                onAction = { openOverlayPermission(context) },
            )
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { openOemBackgroundSettings(context) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(t("耗电与自启动设置", "OEM power & auto-launch"))
                }
                FilledTonalButton(
                    onClick = { showWizard = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Outlined.Lock, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(t("后台保活与锁定向导", "Background & lock guide"))
                }
            }
        }
    }

    if (showWizard) {
        BackgroundGuideDialog(
            state = state,
            english = english,
            onDismiss = { showWizard = false },
        )
    }
}

@Composable
internal fun BackgroundGuideDialog(
    state: AtlasUiState,
    english: Boolean,
    onDismiss: () -> Unit,
) {
    fun t(cn: String, en: String) = if (english) en else cn
    val context = LocalContext.current
    val oemName = remember { detectOemLabel() }
    val lockSteps = remember(english) { oemLockInstructions(english) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("后台保活与锁定向导", "Background & lock guide")) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    t(
                        "检测到设备系统：$oemName。建议按以下 3 步完成设置，避免路线模拟中断或胶囊浮窗失效：",
                        "Detected device: $oemName. Complete these 3 steps to keep routes and capsule overlays reliable:",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                WizardStepCard(
                    step = "1",
                    title = t("关闭电池优化", "Disable battery optimization"),
                    status = if (state.ignoringBatteryOptimizations) t("已完成", "Done") else t("待设置", "Pending"),
                    done = state.ignoringBatteryOptimizations,
                    actionLabel = t("去允许", "Open"),
                    onAction = { requestIgnoreBatteryOptimization(context) },
                )
                WizardStepCard(
                    step = "2",
                    title = t("允许后台耗电与自启动", "Allow background activity & auto-launch"),
                    status = t("在系统设置中勾选「允许完全后台行为 / 允许自启动」", "Enable unrestricted background & auto-launch"),
                    done = false,
                    actionLabel = t("打开设置", "Open settings"),
                    onAction = { openOemBackgroundSettings(context) },
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(t("3. 在多任务界面锁定后台", "3. Lock in Recent Apps"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Text(lockSteps, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!state.overlayPermissionGranted) {
                    OutlinedButton(
                        onClick = { openOverlayPermission(context) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(t("顺便开启悬浮窗权限", "Also grant overlay permission"))
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text(t("知道了", "Done")) }
        },
    )
}

@Composable
private fun GuideStatusRow(
    icon: ImageVector,
    title: String,
    ok: Boolean,
    okText: String,
    pendingText: String,
    actionText: String,
    onAction: () -> Unit,
) {
    val color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(if (ok) okText else pendingText, style = MaterialTheme.typography.bodySmall, color = color)
        }
        if (ok) {
            Icon(Icons.Outlined.CheckCircle, null, Modifier.size(20.dp), tint = color)
        } else {
            TextButton(onClick = onAction) { Text(actionText) }
        }
    }
}

@Composable
private fun WizardStepCard(
    step: String,
    title: String,
    status: String,
    done: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = if (done) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text("$step. $title", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!done) {
            TextButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

private fun requestIgnoreBatteryOptimization(context: Context) {
    val direct = Intent(
        AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { context.startActivity(direct) }.isSuccess) return
    val fallback = Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(fallback) }
        .onFailure { openAppDetails(context) }
}

private fun openOverlayPermission(context: Context) {
    val intent = Intent(
        AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
        .onFailure { openAppDetails(context) }
}

private fun openAppDetails(context: Context) {
    val intent = Intent(
        AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

private fun openOemBackgroundSettings(context: Context) {
    val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
    val candidates = buildList {
        when {
            manufacturer.contains("oppo") || manufacturer.contains("oneplus") || manufacturer.contains("realme") -> {
                add(ComponentName("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"))
                add(ComponentName("com.coloros.oppoguardelf", "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity"))
                add(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"))
                add(ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"))
            }
            manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco") -> {
                add(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
                add(ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"))
            }
            manufacturer.contains("huawei") || manufacturer.contains("honor") -> {
                add(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"))
                add(ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"))
            }
            manufacturer.contains("vivo") || manufacturer.contains("iqoo") -> {
                add(ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"))
                add(ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"))
            }
            manufacturer.contains("samsung") -> {
                add(ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"))
            }
        }
    }
    for (component in candidates) {
        val intent = Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
    openAppDetails(context)
}

private fun detectOemLabel(): String {
    val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
    return when {
        manufacturer.contains("oppo") || manufacturer.contains("oneplus") || manufacturer.contains("realme") -> "ColorOS / OxygenOS"
        manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco") -> "HyperOS / MIUI"
        manufacturer.contains("huawei") -> "HarmonyOS / EMUI"
        manufacturer.contains("honor") -> "MagicOS"
        manufacturer.contains("vivo") || manufacturer.contains("iqoo") -> "OriginOS / FuntouchOS"
        manufacturer.contains("samsung") -> "One UI"
        else -> Build.MANUFACTURER.ifBlank { "Android" }
    }
}

private fun oemLockInstructions(english: Boolean): String {
    val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
    return when {
        manufacturer.contains("oppo") || manufacturer.contains("oneplus") || manufacturer.contains("realme") -> if (english) {
            "Open Recent Apps, tap the menu icon on Atlas Mock card, and select Lock. In App Info → Battery usage, enable Allow background activity and Allow auto-launch."
        } else {
            "上滑进入多任务界面，点击 Atlas Mock 卡片右上角「⋮」选择「锁定」；同时在应用信息 → 耗电管理中开启「允许完全后台行为」与「允许自启动」。"
        }
        manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco") -> if (english) {
            "Open Recent Apps, long-press the Atlas Mock card and tap the padlock icon. In App Info → Battery saver, choose No restrictions."
        } else {
            "进入多任务界面，长按 Atlas Mock 卡片点击小锁图标；并在应用信息 → 省电策略中选择「无限制」。"
        }
        manufacturer.contains("huawei") || manufacturer.contains("honor") -> if (english) {
            "Open Recent Apps and swipe down on Atlas Mock card to lock it. In App launch settings, switch to Manage manually and keep all three toggles on."
        } else {
            "在多任务界面将 Atlas Mock 卡片下滑加锁；在「应用启动管理」中关闭自动管理，手动开启全部三项。"
        }
        manufacturer.contains("vivo") || manufacturer.contains("iqoo") -> if (english) {
            "Open Recent Apps, tap the dropdown arrow on Atlas Mock card and choose Lock. In Battery settings, select High background power usage."
        } else {
            "在多任务界面点击 Atlas Mock 卡片顶部菜单选择「锁定」；在电池设置中允许「后台高耗电」。"
        }
        else -> if (english) {
            "Open Recent Apps and lock/pin Atlas Mock if your launcher supports it, and set Battery usage to Unrestricted."
        } else {
            "在多任务界面锁定 Atlas Mock 卡片（若系统支持），并在应用信息 → 电池中设为「无限制」。"
        }
    }
}

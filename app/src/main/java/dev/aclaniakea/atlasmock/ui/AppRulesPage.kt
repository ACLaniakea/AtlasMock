package dev.aclaniakea.atlasmock.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.aclaniakea.atlasmock.AtlasUiState
import dev.aclaniakea.atlasmock.AtlasViewModel
import dev.aclaniakea.atlasmock.InstalledAppInfo
import dev.aclaniakea.atlasmock.model.AppMockMode
import dev.aclaniakea.atlasmock.model.AppMockRule
import dev.aclaniakea.atlasmock.model.AppRuntimeSnapshot
import dev.aclaniakea.atlasmock.model.AppSessionState
import dev.aclaniakea.atlasmock.model.MapPoint
import dev.aclaniakea.atlasmock.model.RouteBehavior
import dev.aclaniakea.atlasmock.util.CoordinateOffsetMode
import kotlin.math.roundToInt

@Composable
internal fun AppRulesPage(
    state: AtlasUiState,
    viewModel: AtlasViewModel,
    english: Boolean,
    onPickLocationOnMap: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    fun t(cn: String, en: String) = if (english) en else cn
    val context = LocalContext.current
    var showAppPicker by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<AppMockRule?>(null) }
    var pendingOverlayPackage by remember { mutableStateOf<String?>(null) }
    var showBgWizard by remember { mutableStateOf(false) }

    val overlayPermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val pkg = pendingOverlayPackage
        pendingOverlayPackage = null
        if (pkg != null && AndroidSettings.canDrawOverlays(context)) {
            viewModel.openAppOverlay(pkg)
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            AtlasCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val enabledCount = state.appRules.count { it.enabled }
                    val activeCount = state.activeAppStates.values.count {
                        it.state == AppSessionState.FIXED ||
                            it.state == AppSessionState.RUNNING ||
                            it.state == AppSessionState.PAUSED ||
                            it.state == AppSessionState.PREPARED ||
                            it.state == AppSessionState.BYPASS
                    }
                    Text(t("分应用独立模拟", "Per-app mock rules"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        t(
                            "为每个应用单独设置固定位置、独立路线或强制真实位置，互不影响。路线配置在打开目标应用时会自动弹出胶囊悬浮窗。",
                            "Set independent fixed locations, routes, or real-location bypasses per app without affecting others. Route rules automatically pop up the capsule overlay when opening the app.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        if (english) "$enabledCount enabled · $activeCount active" else "已启用 $enabledCount 项 · 运行中 $activeCount 项",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { showAppPicker = true }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(t("添加应用", "Add app"))
                        }
                        FilledTonalButton(onClick = viewModel::openLsposedScope) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(t("作用域", "Scope"))
                        }
                    }
                    if (enabledCount > 0) {
                        OutlinedButton(onClick = viewModel::stopAllAppRules, modifier = Modifier.fillMaxWidth()) {
                            Text(t("停用全部应用规则", "Disable all app rules"))
                        }
                    }
                }
            }
        }

        if (!state.ignoringBatteryOptimizations || !state.overlayPermissionGranted) {
            item {
                AtlasCard(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                t("建议开启后台保活与悬浮窗", "Keep-alive & overlay recommended"),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                t("固定位置被清理后仍有效；路线与自动弹窗需要后台保活", "Fixed rules persist; routes & popups need keep-alive"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(onClick = { showBgWizard = true }) {
                            Text(t("去设置", "Guide"))
                        }
                    }
                }
            }
        }

        if (state.appRules.isEmpty()) {
            item {
                AtlasCard(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Outlined.Apps, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(t("暂无分应用规则", "No per-app rules yet"), style = MaterialTheme.typography.titleSmall)
                        Text(
                            t("点击「添加应用」选择目标应用并配置位置或路线", "Tap Add app to configure a location or route for an app"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            items(state.appRules, key = { it.packageName }) { rule ->
                AppRuleCard(
                    rule = rule,
                    runtime = state.activeAppStates[rule.packageName],
                    english = english,
                    onToggle = { enabled -> viewModel.toggleAppRule(rule.packageName, enabled) },
                    onEdit = { editingRule = rule },
                    onDelete = { viewModel.deleteAppRule(rule.packageName) },
                    onOpenOverlay = {
                        if (AndroidSettings.canDrawOverlays(context)) {
                            viewModel.openAppOverlay(rule.packageName)
                        } else {
                            pendingOverlayPackage = rule.packageName
                            overlayPermission.launch(
                                Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
                            )
                        }
                    },
                    onPickMap = { onPickLocationOnMap(rule.packageName) },
                )
            }
        }
        item {
            Text(
                t(
                    "提示：系统框架作用域可隔离普通 LocationManager 定位；若目标应用使用 Google Play 服务、厂商定位 SDK 或需要运动传感器/Wi-Fi/基站模拟，请同时将该应用加入 LSPosed 作用域。",
                    "Tip: System framework scope isolates standard LocationManager apps. For Play services, vendor SDKs, motion sensors, or WLAN/cell simulation, also add the target app to LSPosed scope.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showAppPicker) {
        AppPickerDialog(
            state = state,
            viewModel = viewModel,
            english = english,
            existingPackages = state.appRules.map { it.packageName }.toSet(),
            onDismiss = { showAppPicker = false },
            onSelect = { app ->
                showAppPicker = false
                val existing = state.appRules.firstOrNull { it.packageName == app.packageName }
                editingRule = existing ?: AppMockRule(
                    packageName = app.packageName,
                    appLabel = app.label,
                    enabled = true,
                    mode = AppMockMode.FIXED,
                    fixedPoint = state.selectedPoint,
                    routePoints = if (state.routeDraft.size >= 2) state.routeDraft else emptyList(),
                    routeBehavior = state.routeBehavior,
                    speedMetersPerSecond = state.speed,
                    cadenceStepsPerMinute = state.cadenceStepsPerMinute,
                    routeLoop = state.routeLoop,
                    popupOnOpen = false,
                )
            },
        )
    }

    editingRule?.let { initial ->
        AppRuleEditorDialog(
            initial = initial,
            state = state,
            english = english,
            onDismiss = { editingRule = null },
            onPickMap = {
                viewModel.saveAppRule(it)
                editingRule = null
                onPickLocationOnMap(it.packageName)
            },
            onSave = { updated ->
                viewModel.saveAppRule(updated)
                editingRule = null
            },
        )
    }

    if (showBgWizard) {
        BackgroundGuideDialog(
            state = state,
            english = english,
            onDismiss = { showBgWizard = false },
        )
    }
}

@Composable
private fun AppRuleCard(
    rule: AppMockRule,
    runtime: AppRuntimeSnapshot?,
    english: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onOpenOverlay: () -> Unit,
    onPickMap: () -> Unit,
) {
    fun t(cn: String, en: String) = if (english) en else cn
    val colors = MaterialTheme.colorScheme
    val modeLabel = when (rule.mode) {
        AppMockMode.FIXED -> t("固定位置", "Fixed")
        AppMockMode.ROUTE -> t("独立路线", "Route")
        AppMockMode.BYPASS -> t("强制真实", "Bypass")
    }
    val statusText = when (runtime?.state) {
        AppSessionState.RUNNING -> t("运行中", "Running")
        AppSessionState.PAUSED -> t("已暂停", "Paused")
        AppSessionState.PREPARED -> t("已预备", "Prepared")
        AppSessionState.READY -> t("待触发", "Ready")
        AppSessionState.FINISHED -> t("已完成", "Finished")
        AppSessionState.FIXED -> t("生效中", "Active")
        AppSessionState.BYPASS -> t("真实放行", "Bypassed")
        else -> if (rule.enabled) t("已启用", "Enabled") else t("已停用", "Disabled")
    }
    AtlasCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = when (rule.mode) {
                        AppMockMode.ROUTE -> Icons.Outlined.Route
                        AppMockMode.FIXED -> Icons.Outlined.Place
                        AppMockMode.BYPASS -> Icons.Outlined.Tune
                    },
                    contentDescription = null,
                    tint = if (rule.enabled) colors.primary else colors.onSurfaceVariant,
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(rule.appLabel, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(rule.packageName, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Switch(checked = rule.enabled, onCheckedChange = onToggle)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(color = colors.secondaryContainer, contentColor = colors.onSecondaryContainer, shape = MaterialTheme.shapes.small) {
                    Text(modeLabel, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
                }
                Surface(
                    color = if (rule.enabled) colors.primaryContainer else colors.surfaceContainerHighest,
                    contentColor = if (rule.enabled) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text(statusText, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
                }
                if (rule.popupOnOpen) {
                    Surface(color = colors.tertiaryContainer, contentColor = colors.onTertiaryContainer, shape = MaterialTheme.shapes.small) {
                        Text(t("打开弹窗", "Popup"), Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            val detail = when (rule.mode) {
                AppMockMode.FIXED -> rule.fixedPoint?.let {
                    "${it.name} · %.5f, %.5f".format(it.latitude, it.longitude)
                } ?: t("未设置位置", "No location set")
                AppMockMode.ROUTE -> if (rule.routePoints.size >= 2) {
                    val name = rule.routeName.ifBlank { t("自定义路线", "Custom route") }
                    val speed = "%.1f km/h".format(rule.speedMetersPerSecond * 3.6)
                    val pct = runtime?.let { " · ${(it.progress * 100f).toInt()}%" }.orEmpty()
                    "$name (${rule.routePoints.size}) · $speed$pct"
                } else {
                    t("未绑定路线", "No route selected")
                }
                AppMockMode.BYPASS -> t("即使开启全局模拟，该应用仍使用真实位置", "Uses real location even when global mock is active")
            }
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (rule.mode == AppMockMode.FIXED) {
                    OutlinedButton(onClick = onPickMap) { Text(t("地图选点", "Pick on map")) }
                } else if (rule.mode == AppMockMode.ROUTE) {
                    FilledTonalButton(onClick = onOpenOverlay, enabled = rule.routePoints.size >= 2) {
                        Text(t("打开浮窗", "Overlay"))
                    }
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onEdit) { Icon(Icons.Outlined.Edit, t("编辑", "Edit")) }
                IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, t("删除", "Delete")) }
            }
        }
    }
}

@Composable
private fun AppPickerDialog(
    state: AtlasUiState,
    viewModel: AtlasViewModel,
    english: Boolean,
    existingPackages: Set<String>,
    onDismiss: () -> Unit,
    onSelect: (InstalledAppInfo) -> Unit,
) {
    fun t(cn: String, en: String) = if (english) en else cn
    var query by remember { mutableStateOf("") }
    var includeSystem by remember { mutableStateOf(false) }

    LaunchedEffect(includeSystem) {
        viewModel.loadInstalledApps(includeSystem)
    }

    val filtered = remember(state.installedApps, query) {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) state.installedApps
        else state.installedApps.filter {
            it.label.lowercase().contains(needle) || it.packageName.lowercase().contains(needle)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("选择应用", "Select app")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(t("搜索应用名或包名", "Search name or package")) },
                    leadingIcon = { Icon(Icons.Outlined.Search, null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(t("显示系统应用", "Show system apps"), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(checked = includeSystem, onCheckedChange = { includeSystem = it })
                }
                if (state.loadingApps) {
                    Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                    }
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(filtered, key = { it.packageName }) { app ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(app) }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AppIconBitmap(app.icon, Modifier.size(34.dp))
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(app.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (app.packageName in existingPackages) {
                                    Text(t("已配置", "Added"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("关闭", "Close")) } },
    )
}

@Composable
private fun AppRuleEditorDialog(
    initial: AppMockRule,
    state: AtlasUiState,
    english: Boolean,
    onDismiss: () -> Unit,
    onPickMap: (AppMockRule) -> Unit,
    onSave: (AppMockRule) -> Unit,
) {
    fun t(cn: String, en: String) = if (english) en else cn
    var mode by remember { mutableStateOf(initial.mode) }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var fixedPoint by remember { mutableStateOf(initial.fixedPoint ?: state.selectedPoint) }
    var routeId by remember { mutableStateOf(initial.routeId) }
    var routeName by remember { mutableStateOf(initial.routeName) }
    var routePoints by remember { mutableStateOf(initial.routePoints) }
    var routeBehavior by remember { mutableStateOf(initial.routeBehavior) }
    var speedKmh by remember { mutableFloatStateOf((initial.speedMetersPerSecond * 3.6).toFloat().coerceIn(0f, 300f)) }
    var routeLoop by remember { mutableStateOf(initial.routeLoop) }
    var popupOnOpen by remember { mutableStateOf(initial.popupOnOpen) }
    var coordOffset by remember { mutableStateOf(initial.coordOffsetMode) }
    var useCustomParams by remember { mutableStateOf(initial.useCustomParameters) }
    var accuracy by remember { mutableFloatStateOf((initial.accuracyMeters ?: state.accuracy).coerceIn(1f, 100f)) }
    var jitter by remember { mutableFloatStateOf((initial.jitterMeters ?: state.jitter).coerceIn(0f, 20f)) }

    fun buildRule(): AppMockRule = initial.copy(
        enabled = enabled,
        mode = mode,
        fixedPoint = fixedPoint,
        routeId = routeId,
        routeName = routeName,
        routePoints = routePoints,
        routeBehavior = routeBehavior,
        speedMetersPerSecond = (speedKmh / 3.6).coerceIn(0.0, 1000.0 / 3.6),
        routeLoop = routeLoop,
        popupOnOpen = popupOnOpen,
        coordOffsetMode = coordOffset,
        useCustomParameters = useCustomParams,
        accuracyMeters = if (useCustomParams) accuracy else null,
        jitterMeters = if (useCustomParams) jitter else null,
    )

    val canSave = when (mode) {
        AppMockMode.FIXED -> true
        AppMockMode.ROUTE -> routePoints.size >= 2
        AppMockMode.BYPASS -> true
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(initial.appLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(initial.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(t("启用规则", "Enable rule"), Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                Text(t("模拟模式", "Mode"), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        AppMockMode.FIXED to t("固定", "Fixed"),
                        AppMockMode.ROUTE to t("路线", "Route"),
                        AppMockMode.BYPASS to t("真实", "Real"),
                    ).forEach { (candidate, label) ->
                        FilterChip(
                            selected = mode == candidate,
                            onClick = {
                                mode = candidate
                                if (candidate == AppMockMode.ROUTE) popupOnOpen = true
                                if (candidate == AppMockMode.BYPASS) popupOnOpen = false
                            },
                            label = { Text(label, maxLines = 1) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                when (mode) {
                    AppMockMode.FIXED -> {
                        Text(
                            "${fixedPoint.name} · %.5f, %.5f".format(fixedPoint.latitude, fixedPoint.longitude),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onPickMap(buildRule()) }, modifier = Modifier.weight(1f)) {
                                Text(t("去地图选点", "Pick on map"))
                            }
                            OutlinedButton(onClick = { fixedPoint = state.selectedPoint }, modifier = Modifier.weight(1f)) {
                                Text(t("用当前点", "Use current"))
                            }
                        }
                        if (state.history.isNotEmpty()) {
                            Text(t("从已保存位置选择", "Saved locations"), style = MaterialTheme.typography.labelMedium)
                            state.history.take(5).forEach { point ->
                                Row(
                                    Modifier.fillMaxWidth().clickable { fixedPoint = point }.padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(point.name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("%.4f, %.4f".format(point.latitude, point.longitude), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    AppMockMode.ROUTE -> {
                        Text(t("选择路线", "Select route"), style = MaterialTheme.typography.labelMedium)
                        if (state.routeDraft.size >= 2) {
                            OutlinedButton(
                                onClick = {
                                    routeId = null
                                    routeName = t("当前草稿路线", "Current draft route")
                                    routePoints = state.routeDraft
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(t("使用当前草稿（${state.routeDraft.size} 点）", "Use current draft (${state.routeDraft.size} pts)"))
                            }
                        }
                        if (state.savedRoutes.isEmpty()) {
                            Text(t("暂无已保存路线，请先在「路线」页创建或导入 GPX", "No saved routes yet. Create one or import GPX in Route tab."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        } else {
                            state.savedRoutes.forEach { saved ->
                                val selected = routeId == saved.id || (routeId == null && routePoints == saved.points)
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        routeId = saved.id
                                        routeName = saved.name
                                        routePoints = saved.points
                                    },
                                    label = { Text("${saved.name} (${saved.points.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        Text(t("路线行为", "Route behavior"), style = MaterialTheme.typography.labelMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = routeBehavior == RouteBehavior.GENERAL,
                                onClick = { routeBehavior = RouteBehavior.GENERAL },
                                label = { Text(t("一般", "General")) },
                                modifier = Modifier.weight(1f),
                            )
                            FilterChip(
                                selected = routeBehavior == RouteBehavior.FITNESS,
                                onClick = { routeBehavior = RouteBehavior.FITNESS },
                                label = { Text(t("步行/跑步", "Walk/Run")) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(t("默认速度", "Default speed"), style = MaterialTheme.typography.bodySmall)
                            Text("%.1f km/h".format(speedKmh), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                        }
                        Slider(value = speedKmh, onValueChange = { speedKmh = it }, valueRange = 0f..120f)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(t("循环跑圈", "Loop route"), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            Switch(checked = routeLoop, onCheckedChange = { routeLoop = it })
                        }
                    }
                    AppMockMode.BYPASS -> {
                        Text(
                            t("开启后，即使全局模拟正在运行，此应用也会收到设备的真实定位。", "When enabled, this app receives the real device location even if global mock is running."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (mode != AppMockMode.BYPASS) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t("打开应用时弹出悬浮窗", "Show capsule overlay on open"), style = MaterialTheme.typography.bodySmall)
                            Text(
                                t("自动识别前台启动并弹出胶囊控制窗", "Detects app launch and shows capsule controls"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = popupOnOpen, onCheckedChange = { popupOnOpen = it })
                    }

                    Text(t("坐标偏移覆盖", "Coordinate offset override"), style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            null to t("默认", "Global"),
                            CoordinateOffsetMode.NONE to "WGS",
                            CoordinateOffsetMode.WGS84_TO_GCJ02 to "→GCJ",
                        ).forEach { (candidate, label) ->
                            FilterChip(
                                selected = coordOffset == candidate,
                                onClick = { coordOffset = candidate },
                                label = { Text(label, maxLines = 1) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(t("自定义精度/波动", "Custom accuracy/jitter"), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Switch(checked = useCustomParams, onCheckedChange = { useCustomParams = it })
                    }
                    if (useCustomParams) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(t("定位精度", "Accuracy"), style = MaterialTheme.typography.bodySmall)
                            Text("${accuracy.roundToInt()} m", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Slider(value = accuracy, onValueChange = { accuracy = it }, valueRange = 1f..100f)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(t("波动半径", "Jitter radius"), style = MaterialTheme.typography.bodySmall)
                            Text("${jitter.roundToInt()} m", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Slider(value = jitter, onValueChange = { jitter = it }, valueRange = 0f..20f)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(buildRule()) }, enabled = canSave) {
                Text(t("保存", "Save"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("取消", "Cancel")) }
        },
    )
}

@Composable
private fun AppIconBitmap(drawable: Drawable?, modifier: Modifier = Modifier) {
    val bitmap = remember(drawable) {
        drawable?.let { d ->
            runCatching {
                val width = d.intrinsicWidth.coerceIn(1, 96)
                val height = d.intrinsicHeight.coerceIn(1, 96)
                val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                d.setBounds(0, 0, canvas.width, canvas.height)
                d.draw(canvas)
                bmp.asImageBitmap()
            }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(bitmap = bitmap, contentDescription = null, modifier = modifier)
    } else {
        Icon(Icons.Outlined.Apps, null, modifier = modifier, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

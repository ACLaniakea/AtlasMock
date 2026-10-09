package dev.aclaniakea.atlasmock.ui

import android.content.Intent
import android.app.Activity
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.focus.onFocusChanged
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.view.WindowCompat
import dev.aclaniakea.atlasmock.AtlasUiState
import dev.aclaniakea.atlasmock.AtlasViewModel
import dev.aclaniakea.atlasmock.model.MapPoint
import dev.aclaniakea.atlasmock.model.MapStyle
import dev.aclaniakea.atlasmock.model.AppLanguage
import dev.aclaniakea.atlasmock.model.SimulationMode
import dev.aclaniakea.atlasmock.model.RouteBehavior
import dev.aclaniakea.atlasmock.model.ThemeMode
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

private data class Destination(val label: String, val icon: ImageVector)
private val LocalEnglish = staticCompositionLocalOf { false }

@Composable
private fun tr(chinese: String, english: String): String = if (LocalEnglish.current) english else chinese

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AtlasApp(viewModel: AtlasViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val configuration = LocalConfiguration.current
    val english = when (state.language) {
        AppLanguage.ENGLISH -> true
        AppLanguage.CHINESE -> false
        AppLanguage.SYSTEM -> configuration.locales[0]?.language == "en"
    }
    val snackbar = remember { SnackbarHostState() }
    var destination by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); viewModel.consumeMessage() }
    }
    val systemDark = isSystemInDarkTheme()
    val darkTheme = when (state.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val view = LocalView.current
    SideEffect {
        val activity = view.context as? Activity ?: return@SideEffect
        WindowCompat.getInsetsController(activity.window, view).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalEnglish provides english) {
        val destinations = listOf(
            Destination(tr("定位", "Location"), Icons.Outlined.Place),
            Destination(tr("路线", "Route"), Icons.Outlined.Route),
            Destination(tr("设置", "Settings"), Icons.Outlined.Settings),
        )
        AtlasTheme(monetEnabled = state.monetEnabled, themeMode = state.themeMode) {
            Scaffold(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            topBar = {
                TopAppBar(
                    title = { Text("Atlas Mock") },
                    actions = { StatusBadge(state) },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    destinations.forEachIndexed { index, item ->
                        NavigationBarItem(
                            selected = destination == index,
                            onClick = { destination = index },
                            icon = { Icon(item.icon, null) },
                            label = { Text(item.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                }
            },
            ) { padding ->
                when (destination) {
                    0 -> LocationPage(state, viewModel, Modifier.padding(padding))
                    1 -> RoutePage(state, viewModel, Modifier.padding(padding))
                    else -> SettingsPage(state, viewModel, Modifier.padding(padding))
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(state: AtlasUiState) {
    val colors = MaterialTheme.colorScheme
    val (text, container, content) = when {
        state.rootAvailable == null -> Triple(tr("检测中", "Checking"), colors.surfaceContainerHigh, colors.onSurfaceVariant)
        state.rootAvailable == false -> Triple(tr("无 Root", "No root"), colors.errorContainer, colors.onErrorContainer)
        state.mode != SimulationMode.STOPPED -> Triple(tr("运行中", "Running"), colors.primaryContainer, colors.onPrimaryContainer)
        else -> Triple(tr("已就绪", "Ready"), colors.secondaryContainer, colors.onSecondaryContainer)
    }
    Surface(
        color = container,
        contentColor = content,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.padding(end = 12.dp),
    ) {
        Text(text, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun LocationPage(state: AtlasUiState, viewModel: AtlasViewModel, modifier: Modifier = Modifier) {
    var query by remember { mutableStateOf("") }
    var coordinateDialog by remember { mutableStateOf(false) }
    var clearHistoryDialog by remember { mutableStateOf(false) }
    var renamePoint by remember { mutableStateOf<MapPoint?>(null) }
    var savePoint by remember { mutableStateOf(false) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    label = { Text(tr("搜索地点", "Search places")) },
                    singleLine = true,
                    trailingIcon = {
                        if (state.searching) CircularProgressIndicator(Modifier.width(22.dp), strokeWidth = 2.dp)
                        else IconButton(onClick = { viewModel.search(query) }) { Icon(Icons.Outlined.Search, tr("搜索", "Search")) }
                    },
                )
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { coordinateDialog = true }) { Text(tr("坐标", "Coordinates")) }
            }
        }
        if (state.searchResults.isNotEmpty()) {
            items(state.searchResults) { point ->
                AtlasListItem(
                    headlineContent = { Text(point.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(point.address, maxLines = 2) },
                    leadingContent = { Icon(Icons.Outlined.Place, null) },
                    modifier = Modifier.fillMaxWidth().clickable { viewModel.select(point) },
                )

            }
        }
        item {
            AtlasCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                AtlasMap(
                    selected = state.selectedPoint,
                    route = emptyList(),
                    style = state.mapStyle,
                    onTap = viewModel::select,
                    modifier = Modifier.fillMaxWidth().height(360.dp),
                )
            }
        }
        item { SelectedPointCard(state.selectedPoint) }
        item {
            OutlinedButton(onClick = { savePoint = true }, modifier = Modifier.fillMaxWidth()) { Text(tr("保存位置", "Save location")) }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.mode == SimulationMode.STOPPED) {
                    Button(viewModel::startFixed, Modifier.weight(1f)) { Text(tr("开始虚拟定位", "Start mock location")) }
                } else {
                    Button(viewModel::stop, Modifier.weight(1f)) { Text(tr("停止", "Stop")) }
                    FilledTonalButton(viewModel::startFixed, Modifier.weight(1f)) { Text(tr("更新位置", "Update location")) }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("已保存位置", "Saved locations"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (state.history.isNotEmpty()) {
                    TextButton(onClick = { clearHistoryDialog = true }) { Text(tr("清空", "Clear")) }
                }
            }
        }
        if (state.history.isEmpty()) {
            item { Text(tr("暂无已保存位置", "No saved locations"), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(state.history.take(8), key = { "${it.latitude},${it.longitude}" }) { point ->
                AtlasListItem(
                    headlineContent = { Text(point.name) },
                    supportingContent = { Text("%.6f, %.6f".format(point.latitude, point.longitude)) },
                    leadingContent = { Icon(Icons.Outlined.History, null) },
                    trailingContent = {
                        Row {
                            IconButton(onClick = { renamePoint = point }) {
                                Icon(Icons.Outlined.Edit, tr("重命名", "Rename"))
                            }
                            IconButton(onClick = { viewModel.deleteHistory(point) }) {
                                Icon(Icons.Outlined.Delete, tr("删除", "Delete"))
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().clickable { viewModel.select(point) },
                )

            }
        }
    }
    if (coordinateDialog) CoordinateDialog(
        initial = state.selectedPoint,
        onDismiss = { coordinateDialog = false },
        onConfirm = { viewModel.select(it); coordinateDialog = false },
    )
    if (clearHistoryDialog) AlertDialog(
        onDismissRequest = { clearHistoryDialog = false },
        title = { Text(tr("清空历史位置？", "Clear location history?")) },
        confirmButton = {
            TextButton(onClick = { viewModel.clearHistory(); clearHistoryDialog = false }) { Text(tr("清空", "Clear")) }
        },
        dismissButton = { TextButton(onClick = { clearHistoryDialog = false }) { Text(tr("取消", "Cancel")) } },
    )
    renamePoint?.let { point ->
        RenameDialog(
            title = tr("重命名位置", "Rename location"),
            initialName = point.name,
            onDismiss = { renamePoint = null },
            onConfirm = { viewModel.renameHistory(point, it); renamePoint = null },
        )
    }
    if (savePoint) RenameDialog(
        title = tr("保存位置", "Save location"),
        initialName = state.selectedPoint.name,
        onDismiss = { savePoint = false },
        onConfirm = { viewModel.saveLocation(it); savePoint = false },
    )
}

@Composable
private fun RoutePage(state: AtlasUiState, viewModel: AtlasViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var renameRoute by remember { mutableStateOf<dev.aclaniakea.atlasmock.model.SavedRoute?>(null) }
    var saveRoute by remember { mutableStateOf(false) }
    val overlayPermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (AndroidSettings.canDrawOverlays(context)) viewModel.openRouteOverlay()
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                    label = { Text(tr("搜索并添加路线点", "Search and add route points")) },
                singleLine = true,
                trailingIcon = {
                    if (state.searching) CircularProgressIndicator(Modifier.width(22.dp), strokeWidth = 2.dp)
                    else IconButton(onClick = { viewModel.search(query) }) { Icon(Icons.Outlined.Search, tr("搜索", "Search")) }
                },
            )
        }
        if (state.searchResults.isNotEmpty()) {
            items(state.searchResults) { point ->
                AtlasListItem(
                    headlineContent = { Text(point.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(point.address, maxLines = 2) },
                    leadingContent = { Icon(Icons.Outlined.Place, null) },
                    modifier = Modifier.fillMaxWidth().clickable { viewModel.addRoutePoint(point) },
                )

            }
        }
        item { Text(tr("点击地图或搜索结果添加路线点", "Tap the map or a search result to add points"), style = MaterialTheme.typography.titleMedium) }
        item {
            AtlasCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                AtlasMap(
                    selected = state.selectedPoint,
                    route = state.routeDraft,
                    closeRoute = state.routeLoop,
                    style = state.mapStyle,
                    onTap = viewModel::addRoutePoint,
                    modifier = Modifier.fillMaxWidth().height(380.dp),
                )
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(viewModel::undoRoutePoint, enabled = state.routeDraft.isNotEmpty(), modifier = Modifier.weight(1f)) { Text(tr("撤销", "Undo")) }
                OutlinedButton(viewModel::clearRoute, enabled = state.routeDraft.isNotEmpty(), modifier = Modifier.weight(1f)) { Text(tr("清空", "Clear")) }
            }
        }
        item {
            OutlinedButton(
                onClick = { saveRoute = true },
                enabled = state.routeDraft.size >= 2,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(tr("保存路线", "Save route")) }
        }
        item { SimulationModeCard(state, viewModel) }
        item {
            BooleanSetting(
                title = tr("循环跑圈", "Loop route"),
                description = tr("从终点连续返回起点", "Continue from the end back to the start"),
                checked = state.routeLoop,
                onChecked = viewModel::setRouteLoop,
                enabled = state.mode == SimulationMode.STOPPED || (state.mode == SimulationMode.ROUTE && state.routePaused),
            )
        }
        item {
            FilledTonalButton(
                onClick = {
                    if (AndroidSettings.canDrawOverlays(context)) viewModel.openRouteOverlay()
                    else overlayPermission.launch(
                        Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                    )
                },
                enabled = state.routeDraft.size >= 2,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(tr("打开路线控制", "Open route controls")) }
        }
        item { Text(tr("已保存路线", "Saved routes"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        if (state.savedRoutes.isEmpty()) {
            item { Text(tr("暂无已保存路线", "No saved routes"), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(state.savedRoutes, key = { it.id }) { route ->
                AtlasListItem(
                    headlineContent = { Text(route.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(if (LocalEnglish.current) "${route.points.size} points" else "${route.points.size} 个点") },
                    leadingContent = { Icon(Icons.Outlined.Map, null) },
                    trailingContent = {
                        Row {
                            IconButton(onClick = { renameRoute = route }) { Icon(Icons.Outlined.Edit, tr("重命名", "Rename")) }
                            IconButton(onClick = { viewModel.deleteRoute(route) }) { Icon(Icons.Outlined.Delete, tr("删除", "Delete")) }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().clickable { viewModel.loadRoute(route) },
                )

            }
        }
    }
    renameRoute?.let { route ->
        RenameDialog(
            title = tr("重命名路线", "Rename route"),
            initialName = route.name,
            onDismiss = { renameRoute = null },
            onConfirm = { viewModel.renameRoute(route, it); renameRoute = null },
        )
    }
    if (saveRoute) RenameDialog(
        title = tr("保存路线", "Save route"),
        initialName = "路线 ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date())}",
        onDismiss = { saveRoute = false },
        onConfirm = { viewModel.saveRoute(it); saveRoute = false },
    )
}

@Composable
private fun RenameDialog(
    title: String,
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(tr("名称", "Name")) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name.trim()) }, enabled = name.isNotBlank()) { Text(tr("保存", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("取消", "Cancel")) } },
    )
}

@Composable
private fun SimulationModeCard(state: AtlasUiState, viewModel: AtlasViewModel) {
    val editable = state.mode == SimulationMode.STOPPED || (state.mode == SimulationMode.ROUTE && state.routePaused)
    AtlasCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("模拟方式", "Simulation mode"), style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(
                    selected = state.routeBehavior == RouteBehavior.GENERAL,
                    onClick = { viewModel.setRouteBehavior(RouteBehavior.GENERAL) },
                    enabled = editable,
                    label = { Text(tr("一般模拟", "General")) },
                    modifier = Modifier.weight(1f),
                )
                FilterChip(
                    selected = state.routeBehavior == RouteBehavior.FITNESS,
                    onClick = { viewModel.setRouteBehavior(RouteBehavior.FITNESS) },
                    enabled = editable,
                    label = { Text(tr("步行 / 跑步", "Walking / running")) },
                    modifier = Modifier.weight(1f),
                )
            }
            if (state.routeBehavior == RouteBehavior.GENERAL) {
                NumberWithSlider(
                    label = tr("速度", "Speed"),
                    unit = "km/h",
                    value = state.speed * 3.6,
                    range = 0.0..1000.0,
                    onValue = { viewModel.setSpeed(it / 3.6) },
                    enabled = editable,
                )
                Text(tr("速度预设", "Speed presets"), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(tr("自行车", "Bicycle") to 18.0, tr("汽车", "Car") to 60.0).forEach { (label, speed) ->
                        FilterChip(
                            selected = false,
                            onClick = { viewModel.setGeneralPreset(speed) },
                            enabled = editable,
                            label = { Text("$label ${speed.toInt()} km/h") },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(tr("火车", "Train") to 200.0, tr("飞机", "Airplane") to 850.0).forEach { (label, speed) ->
                        FilterChip(
                            selected = false,
                            onClick = { viewModel.setGeneralPreset(speed) },
                            enabled = editable,
                            label = { Text("$label ${speed.toInt()} km/h") },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            } else {
                val pace = 1000.0 / (state.speed * 60.0)
                NumberWithSlider(
                    label = tr("配速", "Pace"),
                    unit = tr("分/公里", "min/km"),
                    value = pace,
                    range = 2.0..20.0,
                    onValue = viewModel::setFitnessPace,
                    enabled = editable,
                )
                Text(if (LocalEnglish.current) "Auto cadence: ${state.cadenceStepsPerMinute.roundToInt()} steps/min" else "自动步频：${state.cadenceStepsPerMinute.roundToInt()} 步/分钟", style = MaterialTheme.typography.bodyMedium)
                Text(tr("运动预设", "Activity presets"), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(tr("走路", "Walk") to 12.0, tr("慢跑", "Jog") to 6.0).forEach { (label, presetPace) ->
                        FilterChip(
                            selected = false,
                            onClick = { viewModel.setFitnessPace(presetPace) },
                            enabled = editable,
                            label = { Text(label) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(tr("跑步", "Run") to 4.5, tr("冲刺", "Sprint") to 2.5).forEach { (label, presetPace) ->
                        FilterChip(
                            selected = false,
                            onClick = { viewModel.setFitnessPace(presetPace) },
                            enabled = editable,
                            label = { Text(label) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            val stride = state.speed * 60.0 / state.cadenceStepsPerMinute
            val unusual = state.routeBehavior == RouteBehavior.FITNESS && stride !in 0.3..2.5
            Text(
                when (state.routeBehavior) {
                    RouteBehavior.GENERAL -> "0–1000 km/h · ${1000.0 / state.routeUpdateIntervalMillis} Hz"
                    RouteBehavior.FITNESS -> "步数与运动传感器 · 步长 %.2f m%s"
                        .format(stride, if (unusual) " · 请调整参数" else "")
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (unusual) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!editable) Text(tr("运行中请先暂停或结束路线", "Pause or end the route before editing"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun SettingsPage(state: AtlasUiState, viewModel: AtlasViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val parametersEditable = state.mode == SimulationMode.STOPPED || (state.mode == SimulationMode.ROUTE && state.routePaused)
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        EnvironmentCard(
            state = state,
            english = LocalEnglish.current,
            onRefresh = { viewModel.refreshEnvironment() },
            onOpenScope = viewModel::openLsposedScope,
        )
        AtlasCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("外观", "Appearance"), style = MaterialTheme.typography.titleMedium)
                BooleanSetting(
                    title = tr("Monet 动态配色", "Monet dynamic colors"),
                    description = tr("跟随系统壁纸颜色", "Use the system wallpaper colors"),
                    checked = state.monetEnabled,
                    onChecked = viewModel::setMonetEnabled,
                )
                Text(tr("深色模式", "Theme"), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        ThemeMode.SYSTEM to tr("跟随系统", "System"),
                        ThemeMode.LIGHT to tr("浅色", "Light"),
                        ThemeMode.DARK to tr("深色", "Dark"),
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = state.themeMode == mode,
                            onClick = { viewModel.setThemeMode(mode) },
                            label = { Text(label, maxLines = 1) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Text(tr("地图类型", "Map style"), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(MapStyle.STREET to tr("标准地图", "Standard"), MapStyle.SATELLITE to tr("卫星图", "Satellite")).forEach { (style, label) ->
                        FilterChip(
                            selected = state.mapStyle == style,
                            onClick = { viewModel.setMapStyle(style) },
                            label = { Text(label) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Text(tr("语言", "Language"), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        AppLanguage.SYSTEM to tr("跟随系统", "System"),
                        AppLanguage.CHINESE to "简体中文",
                        AppLanguage.ENGLISH to "English",
                    ).forEach { (language, label) ->
                        FilterChip(
                            selected = state.language == language,
                            onClick = { viewModel.setLanguage(language) },
                            label = { Text(label, maxLines = 1) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        AtlasCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("定位参数", "Location parameters"), style = MaterialTheme.typography.titleMedium)
                SettingSlider(tr("海拔回退值", "Fallback elevation"), "${state.altitude.roundToInt()} m", state.altitude.toFloat(), -100f..5000f, enabled = parametersEditable) { viewModel.setAltitude(it.toDouble()) }
                Text(tr("优先使用虚拟坐标的地形高程；查询失败时使用此回退值", "Uses terrain elevation at the mock coordinate; this value is used on lookup failure."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SettingSlider(tr("定位精度", "Location accuracy"), "${state.accuracy.roundToInt()} m", state.accuracy, 1f..100f, enabled = parametersEditable, onChange = viewModel::setAccuracy)
                BooleanSetting(
                    title = tr("自然波动", "Natural variation"),
                    description = tr("为位置与步频加入平滑微小变化", "Add subtle smooth variation to location and cadence"),
                    checked = state.naturalVariationEnabled,
                    onChecked = viewModel::setNaturalVariationEnabled,
                    enabled = parametersEditable,
                )
                SettingSlider(tr("位置误差半径", "Position error radius"), "${state.jitter.roundToInt()} m", state.jitter, 0f..20f, enabled = parametersEditable && state.naturalVariationEnabled, onChange = viewModel::setJitter)
                SettingSlider(tr("位置上报间隔", "Location update interval"), "${state.routeUpdateIntervalMillis} ms · ${1000.0 / state.routeUpdateIntervalMillis} Hz", state.routeUpdateIntervalMillis.toFloat(), 50f..1_000f, enabled = parametersEditable) { viewModel.setRouteUpdateInterval(it.toInt()) }
                if (!parametersEditable) Text(tr("模拟运行中请先暂停路线或结束模拟", "Pause the route or end simulation before editing"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        AtlasCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Hook", style = MaterialTheme.typography.titleMedium)
                BooleanSetting(tr("调试日志", "Debug logs"), tr("用于排查模块问题", "For module troubleshooting"), state.loggingEnabled, viewModel::setLogging, parametersEditable)
                BooleanSetting(
                    title = tr("改写网络定位", "Rewrite network location"),
                    description = tr("融合定位统一为 GPS", "Unify fused location as GPS"),
                    checked = state.rewriteNetworkSources,
                    onChecked = viewModel::setRewriteNetworkSources,
                    enabled = parametersEditable,
                )
                BooleanSetting(
                    title = tr("模拟 WLAN 环境", "Simulate WLAN environment"),
                    description = tr("替换扫描与接入点标识", "Replace scan and access-point identifiers"),
                    checked = state.blockWifiSignals,
                    onChecked = viewModel::setBlockWifiSignals,
                    enabled = parametersEditable,
                )
                BooleanSetting(
                    title = tr("模拟基站环境", "Simulate cell environment"),
                    description = tr("替换蜂窝基站标识", "Replace cellular identifiers"),
                    checked = state.blockCellSignals,
                    onChecked = viewModel::setBlockCellSignals,
                    enabled = parametersEditable,
                )
                BooleanSetting(
                    title = tr("模拟 GNSS 搜星", "Simulate GNSS satellites"),
                    description = "GPS, BeiDou, and Galileo",
                    checked = state.forgeGnssStatus,
                    onChecked = viewModel::setForgeGnssStatus,
                    enabled = parametersEditable,
                )
                SettingSlider(tr("可见卫星", "Visible satellites"), if (LocalEnglish.current) "${state.satelliteCount}" else "${state.satelliteCount} 颗", state.satelliteCount.toFloat(), 8f..40f, enabled = parametersEditable) { viewModel.setSatelliteCount(it.roundToInt()) }
                BooleanSetting(
                    title = tr("模拟运动传感器", "Simulate motion sensors"),
                    description = tr("步数、加速度和陀螺仪", "Steps, accelerometer, and gyroscope"),
                    checked = state.synthesizeSteps,
                    onChecked = viewModel::setSynthesizeSteps,
                    enabled = parametersEditable,
                )
            }
        }
        AtlasCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("后台运行", "Background operation"), style = MaterialTheme.typography.titleMedium)
                Text(tr("路线运行时保持处理器唤醒。允许后台运行可避免熄屏后被系统冻结。", "The processor stays awake during routes. Allowing background operation helps prevent screen-off freezing."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = {
                    context.startActivity(
                        Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                    )
                }) { Text(tr("允许后台运行", "Allow background operation")) }
            }
        }
        Text("地图：OpenStreetMap · 搜索：Nominatim · 地形：Copernicus DEM / Open-Meteo", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SettingSlider(label: String, valueLabel: String, value: Float, range: ClosedFloatingPointRange<Float>, enabled: Boolean = true, onChange: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(label); Text(valueLabel, color = MaterialTheme.colorScheme.primary) }
        Slider(value, onChange, valueRange = range, enabled = enabled)
    }
}

@Composable
private fun BooleanSetting(title: String, description: String, checked: Boolean, onChecked: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f))
            Text(description, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.38f))
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChecked, enabled = enabled)
    }
}

@Composable
private fun NumberWithSlider(
    label: String,
    unit: String,
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    onValue: (Double) -> Unit,
    enabled: Boolean = true,
) {
    var text by remember { mutableStateOf(formatNumber(value)) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(value, focused) {
        if (!focused) text = formatNumber(value)
    }
    val parsed = text.toDoubleOrNull()
    val valid = parsed != null && parsed in range
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f))
            OutlinedTextField(
                value = text,
                onValueChange = { updated ->
                    text = updated
                    updated.toDoubleOrNull()?.takeIf { it in range }?.let(onValue)
                },
                modifier = Modifier.width(150.dp).onFocusChanged { focused = it.isFocused },
                suffix = { Text(unit) },
                supportingText = { if (!valid) Text("${range.start}–${range.endInclusive}") },
                isError = text.isNotEmpty() && !valid,
                singleLine = true,
                enabled = enabled,
            )
        }
        Slider(
            value = value.toFloat().coerceIn(range.start.toFloat(), range.endInclusive.toFloat()),
            onValueChange = { onValue(it.toDouble()) },
            valueRange = range.start.toFloat()..range.endInclusive.toFloat(),
            enabled = enabled,
        )
    }
}

private fun formatNumber(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else "%.2f".format(value).trimEnd('0').trimEnd('.')

@Composable
private fun SelectedPointCard(point: MapPoint) {
    AtlasCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(point.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (point.address.isNotBlank()) Text(point.address, style = MaterialTheme.typography.bodySmall)
            Text("%.6f, %.6f".format(point.latitude, point.longitude), color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun CoordinateDialog(initial: MapPoint, onDismiss: () -> Unit, onConfirm: (MapPoint) -> Unit) {
    var latitude by remember { mutableStateOf(initial.latitude.toString()) }
    var longitude by remember { mutableStateOf(initial.longitude.toString()) }
    val parsedLatitude = latitude.toDoubleOrNull()
    val parsedLongitude = longitude.toDoubleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("输入坐标") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(latitude, { latitude = it }, label = { Text("纬度 -90…90") }, singleLine = true)
                OutlinedTextField(longitude, { longitude = it }, label = { Text("经度 -180…180") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(
                enabled = parsedLatitude != null && parsedLatitude in -90.0..90.0 && parsedLongitude != null && parsedLongitude in -180.0..180.0,
                onClick = { onConfirm(MapPoint(parsedLatitude!!, parsedLongitude!!, "坐标输入")) },
            ) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

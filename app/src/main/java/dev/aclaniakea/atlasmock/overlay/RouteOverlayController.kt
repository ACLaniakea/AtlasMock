package dev.aclaniakea.atlasmock.overlay

import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import dev.aclaniakea.atlasmock.R
import dev.aclaniakea.atlasmock.ui.atlasColorScheme
import dev.aclaniakea.atlasmock.util.AppLanguageResolver
import kotlin.math.abs
import kotlin.math.hypot

class RouteOverlayController(
    private val context: Context,
    private val callbacks: Callbacks,
) {
    enum class State { READY, PREPARED, RUNNING, PAUSED, FINISHED }
    enum class OverlayMode { ROUTE, FIXED }
    data class TargetItem(val key: String, val label: String, val running: Boolean)

    interface Callbacks {
        fun onPrepare()
        fun onResume()
        fun onPause()
        fun onStop()
        fun onClose()
        fun onOpenApp()
        fun onJoystick(x: Float, y: Float)
        fun onSpeedDelta(multiplier: Double) {}
        fun onSelectSavedLocation(index: Int) {}
        fun getSavedLocationNames(): List<String> = emptyList()
        fun onSelectTarget(key: String) {}
    }

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val preferences = context.getSharedPreferences("route_overlay_position", Context.MODE_PRIVATE)
    private val appPreferences = context.getSharedPreferences("atlas_mock_preferences", Context.MODE_PRIVATE)

    private var root: LinearLayout? = null
    private var capsuleView: LinearLayout? = null
    private var expandedView: LinearLayout? = null

    private var capsuleDot: View? = null
    private var capsuleText: TextView? = null
    private var capsuleCountBadge: TextView? = null
    private var capsuleActionButton: ImageButton? = null

    private var titleView: TextView? = null
    private var statusView: TextView? = null
    private var targetTabsScrollView: HorizontalScrollView? = null
    private var targetTabsContainer: LinearLayout? = null
    private var telemetryView: TextView? = null
    private var prepareButton: TextView? = null
    private var playPauseButton: TextView? = null
    private var stopButton: TextView? = null
    private var routeControlsContainer: LinearLayout? = null
    private var speedRowContainer: LinearLayout? = null
    private var savedLocationsContainer: LinearLayout? = null

    private var layoutParams: WindowManager.LayoutParams? = null
    private var currentState = State.READY
    private var currentMode = OverlayMode.ROUTE
    private var currentTitle = ""
    private var currentTelemetry = ""
    private var targetItems: List<TargetItem> = emptyList()
    private var selectedTargetKey: String? = null
    private var renderedTargets: List<TargetItem> = emptyList()
    private var renderedSelectedKey: String? = null
    private var locked = preferences.getBoolean("locked", false)
    private var collapsed = appPreferences.getBoolean("overlay_start_collapsed", true)
    private var palette = OverlayPalette.resolve(context)
    private val themeUpdates = mutableListOf<() -> Unit>()

    val isShowing: Boolean get() = root != null

    private val themeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "theme_mode" || key == "monet_enabled") root?.post { refreshTheme() }
    }

    private val density get() = context.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()
    private fun t(chinese: String, english: String) = AppLanguageResolver.text(context, chinese, english)

    fun show(
        mode: OverlayMode = OverlayMode.ROUTE,
        title: String = t("全局路线", "Global route"),
        startCollapsed: Boolean = appPreferences.getBoolean("overlay_start_collapsed", true),
    ): Boolean {
        currentMode = mode
        currentTitle = title
        if (root != null) {
            root?.post {
                applyModeContent()
                setCollapsed(startCollapsed)
                setState(currentState)
            }
            return true
        }
        if (!Settings.canDrawOverlays(context)) {
            Log.w("AtlasMockOverlay", "Cannot show overlay: SYSTEM_ALERT_WINDOW not granted")
            return false
        }
        collapsed = startCollapsed
        themeUpdates.clear()
        palette = OverlayPalette.resolve(context)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            elevation = dp(12).toFloat()
            clipToOutline = true
        }

        val capsule = buildCapsuleView()
        val expanded = buildExpandedView()
        capsuleView = capsule
        expandedView = expanded

        container.addView(capsule, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)))
        container.addView(expanded, LinearLayout.LayoutParams(dp(224), LinearLayout.LayoutParams.WRAP_CONTENT))

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = preferences.getInt("x", dp(12)).coerceAtLeast(0)
            y = preferences.getInt("y", dp(120)).coerceAtLeast(0)
        }

        return runCatching {
            windowManager.addView(container, params)
            root = container
            layoutParams = params
            appPreferences.registerOnSharedPreferenceChangeListener(themeListener)
            applyContainerStyle(container)
            applyModeContent()
            updateCollapseVisibility()
            setState(currentState)
            container.post { keepInsideScreen(container, params) }
            true
        }.onFailure { error ->
            Log.w("AtlasMockOverlay", "Failed to add overlay window", error)
        }.getOrDefault(false)
    }

    private fun applyContainerStyle(container: LinearLayout) {
        val radius = if (collapsed) dp(24).toFloat() else dp(28).toFloat()
        container.background = GradientDrawable().apply {
            setColor(palette.surface)
            cornerRadius = radius
            setStroke(dp(1), palette.outline)
        }
    }

    private fun buildCapsuleView(): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(6), dp(4))
        }
        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.primary)
            }
        }
        capsuleDot = dot
        row.addView(dot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) })

        val label = TextView(context).apply {
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(128)
            includeFontPadding = false
            setTextColor(palette.onSurface)
            themeUpdates.add { setTextColor(palette.onSurface) }
        }
        capsuleText = label
        row.addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })

        val countBadge = TextView(context).apply {
            textSize = 10f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minWidth = dp(20)
            includeFontPadding = false
            setPadding(dp(6), 0, dp(6), 0)
            visibility = View.GONE
            val badgeShape = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(palette.primaryContainer)
            }
            background = badgeShape
            setTextColor(palette.onPrimaryContainer)
            themeUpdates.add {
                badgeShape.setColor(palette.primaryContainer)
                setTextColor(palette.onPrimaryContainer)
            }
            setOnClickListener {
                if (targetItems.size > 1) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    val currentIndex = targetItems.indexOfFirst { it.key == selectedTargetKey }.coerceAtLeast(0)
                    val next = targetItems[(currentIndex + 1) % targetItems.size]
                    callbacks.onSelectTarget(next.key)
                }
            }
        }
        capsuleCountBadge = countBadge
        row.addView(countBadge, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(20)).apply { marginEnd = dp(4) })

        val quickBtn = iconButton(R.drawable.ic_overlay_play, t("快捷操作", "Quick action")) {
            performPrimaryAction()
        }.apply {
            setPadding(dp(5), dp(5), dp(5), dp(5))
        }
        capsuleActionButton = quickBtn
        row.addView(quickBtn, LinearLayout.LayoutParams(dp(30), dp(30)))

        val expandBtn = iconButton(R.drawable.ic_overlay_expand, t("展开", "Expand")) {
            setCollapsed(false)
        }.apply {
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        row.addView(expandBtn, LinearLayout.LayoutParams(dp(28), dp(30)))

        installDragAndTapGesture(row) { setCollapsed(false) }
        return row
    }

    private fun buildExpandedView(): LinearLayout {
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(12))
        }

        val lockIcon = iconButton(
            if (locked) R.drawable.ic_overlay_lock_open else R.drawable.ic_overlay_lock,
            if (locked) t("解锁", "Unlock") else t("锁定", "Lock"),
        ) { }
        lockIcon.setOnClickListener {
            locked = !locked
            lockIcon.setImageResource(if (locked) R.drawable.ic_overlay_lock_open else R.drawable.ic_overlay_lock)
            lockIcon.contentDescription = if (locked) t("解锁", "Unlock") else t("锁定", "Lock")
            preferences.edit().putBoolean("locked", locked).apply()
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val titleStack = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                titleView = TextView(context).apply {
                    textSize = 13f
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                    setTextColor(palette.onSurface)
                    themeUpdates.add { setTextColor(palette.onSurface) }
                }.also { addView(it) }
                statusView = TextView(context).apply {
                    textSize = 11f
                    includeFontPadding = false
                    setTextColor(palette.primary)
                }.also { addView(it) }
            }
            addView(titleStack, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(iconButton(R.drawable.ic_overlay_collapse, t("收起", "Collapse")) { setCollapsed(true) }, LinearLayout.LayoutParams(dp(30), dp(32)))
            addView(iconButton(R.drawable.ic_overlay_open, t("打开主页面", "Open app"), callbacks::onOpenApp), LinearLayout.LayoutParams(dp(30), dp(32)))
            addView(lockIcon, LinearLayout.LayoutParams(dp(30), dp(32)))
            addView(iconButton(R.drawable.ic_overlay_close, t("关闭", "Close"), callbacks::onClose), LinearLayout.LayoutParams(dp(30), dp(32)))
        }
        installDragAndTapGesture(header) {}
        panel.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val tabsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(2))
        }
        targetTabsContainer = tabsContainer
        val tabsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(tabsContainer, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, android.widget.FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        targetTabsScrollView = tabsScroll
        panel.addView(tabsScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        telemetryView = TextView(context).apply {
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(palette.paused)
            themeUpdates.add { setTextColor(palette.paused) }
            setPadding(dp(4), dp(4), dp(4), dp(6))
        }.also {
            panel.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }

        panel.addView(
            JoystickView(context).apply {
                setPalette(palette)
                themeUpdates.add { setPalette(palette) }
                onVector = callbacks::onJoystick
            },
            LinearLayout.LayoutParams(dp(106), dp(106)).apply { bottomMargin = dp(6) },
        )

        val speedRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addActionChip(actionChip("0.5×", { it.surfaceContainerHighest to it.onSurface }) {
                callbacks.onSpeedDelta(0.5)
            }, heightDp = 30)
            addActionChip(actionChip("0.8×", { it.surfaceContainerHighest to it.onSurface }) {
                callbacks.onSpeedDelta(0.8)
            }, heightDp = 30)
            addActionChip(actionChip("1.25×", { it.surfaceContainerHighest to it.onSurface }) {
                callbacks.onSpeedDelta(1.25)
            }, heightDp = 30)
            addActionChip(actionChip("2×", { it.surfaceContainerHighest to it.onSurface }) {
                callbacks.onSpeedDelta(2.0)
            }, heightDp = 30)
        }
        speedRowContainer = speedRow
        panel.addView(speedRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })

        val routeControls = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            val armButton = actionChip(t("预备", "Prep"), { it.secondaryContainer to it.onSecondaryContainer }, callbacks::onPrepare)
            prepareButton = armButton
            addActionChip(armButton, heightDp = 38)
            val toggleButton = actionChip(t("开始", "Start"), { it.primary to it.onPrimary }) {
                performPrimaryAction()
            }
            playPauseButton = toggleButton
            addActionChip(toggleButton, heightDp = 38)
            val endButton = actionChip(t("结束", "End"), { it.errorContainer to it.onErrorContainer }, callbacks::onStop)
            stopButton = endButton
            addActionChip(endButton, heightDp = 38)
        }
        routeControlsContainer = routeControls
        panel.addView(routeControls, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val savedBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(4), 0, 0)
        }
        savedLocationsContainer = savedBox
        panel.addView(savedBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        return panel
    }

    private fun applyModeContent() {
        titleView?.text = currentTitle
        val isRoute = currentMode == OverlayMode.ROUTE
        speedRowContainer?.visibility = if (isRoute) View.VISIBLE else View.GONE
        prepareButton?.visibility = if (isRoute) View.VISIBLE else View.GONE
        playPauseButton?.visibility = if (isRoute) View.VISIBLE else View.GONE
        savedLocationsContainer?.let { container ->
            container.removeAllViews()
            if (!isRoute) {
                val names = callbacks.getSavedLocationNames().take(3)
                if (names.isNotEmpty()) {
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                    }
                    names.forEachIndexed { index, name ->
                        val shortName = if (name.length > 6) name.take(5) + "…" else name
                        row.addActionChip(
                            actionChip(shortName, { it.secondaryContainer to it.onSecondaryContainer }) {
                                callbacks.onSelectSavedLocation(index)
                            },
                            heightDp = 30,
                        )
                    }
                    container.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                }
                container.visibility = if (names.isNotEmpty()) View.VISIBLE else View.GONE
            } else {
                container.visibility = View.GONE
            }
        }
        stopButton?.text = if (isRoute) t("结束", "End") else t("停止", "Stop")
        updateCapsuleContent()
    }

    private fun performPrimaryAction() {
        if (currentMode == OverlayMode.FIXED) {
            callbacks.onOpenApp()
            return
        }
        when (currentState) {
            State.READY -> callbacks.onPrepare()
            State.RUNNING -> callbacks.onPause()
            else -> callbacks.onResume()
        }
    }

    fun setTitle(title: String) {
        currentTitle = title
        titleView?.post {
            titleView?.text = title
            updateCapsuleContent()
        }
    }

    fun setTelemetry(text: String) {
        currentTelemetry = text
        telemetryView?.post {
            telemetryView?.text = text
            telemetryView?.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
            updateCapsuleContent()
        }
    }

    fun setCollapsed(value: Boolean) {
        if (collapsed == value) return
        collapsed = value
        root?.post {
            updateCollapseVisibility()
            layoutParams?.let { params -> root?.let { view -> view.post { keepInsideScreen(view, params) } } }
        }
    }

    private fun updateCollapseVisibility() {
        capsuleView?.visibility = if (collapsed) View.VISIBLE else View.GONE
        expandedView?.visibility = if (collapsed) View.GONE else View.VISIBLE
        if (collapsed) callbacks.onJoystick(0f, 0f)
        root?.let(::applyContainerStyle)
    }

    fun updateTarget(
        mode: OverlayMode,
        title: String,
        state: State,
        telemetry: String,
        targets: List<TargetItem>,
        selectedKey: String?,
    ) {
        currentMode = mode
        currentTitle = title
        currentState = state
        currentTelemetry = telemetry
        targetItems = targets
        selectedTargetKey = selectedKey
        root?.post {
            applyModeContent()
            applyStateUi()
            telemetryView?.text = currentTelemetry
            telemetryView?.visibility = if (currentTelemetry.isBlank()) View.GONE else View.VISIBLE
            rebuildTargetTabs()
            updateCapsuleContent()
            layoutParams?.let { params -> root?.let { view -> view.post { keepInsideScreen(view, params) } } }
        }
    }

    private fun rebuildTargetTabs(force: Boolean = false) {
        if (!force && renderedTargets == targetItems && renderedSelectedKey == selectedTargetKey) return
        renderedTargets = targetItems
        renderedSelectedKey = selectedTargetKey
        val multi = targetItems.size > 1
        targetTabsScrollView?.visibility = if (multi) View.VISIBLE else View.GONE
        capsuleCountBadge?.visibility = if (multi) View.VISIBLE else View.GONE
        capsuleCountBadge?.text = targetItems.size.toString()
        val container = targetTabsContainer ?: return
        container.removeAllViews()
        if (!multi) return
        targetItems.forEach { item ->
            val selected = item.key == selectedTargetKey
            val shortLabel = if (item.label.length > 6) item.label.take(5) + "…" else item.label
            val chip = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(4), dp(8), dp(4))
                isClickable = true
                isFocusable = true
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(if (selected) palette.primaryContainer else palette.surfaceContainerHighest)
                }
                val dot = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (item.running) palette.primary else palette.paused)
                    }
                }
                addView(dot, LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(5) })
                val labelView = TextView(context).apply {
                    text = shortLabel
                    textSize = 10.5f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                    setTextColor(if (selected) palette.onPrimaryContainer else palette.onSurface)
                    if (selected) setTypeface(typeface, Typeface.BOLD)
                }
                addView(labelView)
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    callbacks.onSelectTarget(item.key)
                }
            }
            container.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(26)).apply {
                marginEnd = dp(4)
            })
        }
    }

    fun setState(state: State) {
        currentState = state
        root?.post { applyStateUi() }
    }

    private fun applyStateUi() {
        val state = currentState
        val isRunning = state == State.RUNNING || (currentMode == OverlayMode.FIXED && state != State.READY)
        val stateText = if (currentMode == OverlayMode.FIXED) {
            t("● 固定定位", "● Fixed")
        } else {
            when (state) {
                State.READY -> t("● 待预备", "● Ready")
                State.PREPARED -> t("● 已预备", "● Prepared")
                State.RUNNING -> t("● 运行中", "● Running")
                State.PAUSED -> t("● 已暂停", "● Paused")
                State.FINISHED -> t("● 已完成", "● Finished")
            }
        }
        statusView?.text = stateText
        statusView?.setTextColor(if (isRunning) palette.primary else palette.paused)
        playPauseButton?.text = when (state) {
            State.READY -> t("开始", "Start")
            State.PREPARED -> t("开始", "Start")
            State.RUNNING -> t("暂停", "Pause")
            State.PAUSED -> t("继续", "Resume")
            State.FINISHED -> t("重播", "Replay")
        }
        playPauseButton?.isEnabled = state != State.READY
        playPauseButton?.alpha = if (state == State.READY) 0.45f else 1f
        prepareButton?.isEnabled = state == State.READY || state == State.PREPARED || state == State.FINISHED
        prepareButton?.alpha = if (prepareButton?.isEnabled == true) 1f else 0.45f
        updateCapsuleContent()
    }

    private fun updateCapsuleContent() {
        val isRunning = currentState == State.RUNNING || (currentMode == OverlayMode.FIXED && currentState != State.READY)
        (capsuleDot?.background as? GradientDrawable)?.setColor(if (isRunning) palette.primary else palette.paused)
        val label = when {
            currentMode == OverlayMode.FIXED -> currentTitle.ifBlank { t("固定定位", "Fixed") }
            currentState == State.READY -> "${currentTitle.ifBlank { t("路线", "Route") }} · ${t("预备", "Prep")}"
            currentState == State.PREPARED -> "${currentTitle.ifBlank { t("路线", "Route") }} · ${t("就绪", "Ready")}"
            currentState == State.PAUSED -> "${currentTitle.ifBlank { t("路线", "Route") }} · ${t("暂停", "Paused")}"
            currentState == State.FINISHED -> "${currentTitle.ifBlank { t("路线", "Route") }} · ${t("完成", "Done")}"
            currentTelemetry.isNotBlank() -> currentTelemetry
            else -> currentTitle.ifBlank { t("运行中", "Running") }
        }
        capsuleText?.text = label
        capsuleActionButton?.visibility = if (currentMode == OverlayMode.ROUTE) View.VISIBLE else View.GONE
        capsuleActionButton?.setImageResource(
            when (currentState) {
                State.READY -> R.drawable.ic_overlay_prepare
                State.RUNNING -> R.drawable.ic_overlay_pause
                else -> R.drawable.ic_overlay_play
            },
        )
    }

    fun refreshTheme() {
        palette = OverlayPalette.resolve(context)
        root?.let(::applyContainerStyle)
        themeUpdates.forEach { it() }
        rebuildTargetTabs(force = true)
        setState(currentState)
    }

    fun dismiss() {
        runCatching { appPreferences.unregisterOnSharedPreferenceChangeListener(themeListener) }
        themeUpdates.clear()
        callbacks.onJoystick(0f, 0f)
        root?.let { view -> runCatching { windowManager.removeView(view) } }
        root = null
        capsuleView = null
        expandedView = null
        capsuleDot = null
        capsuleText = null
        capsuleCountBadge = null
        capsuleActionButton = null
        titleView = null
        statusView = null
        targetTabsScrollView = null
        targetTabsContainer = null
        telemetryView = null
        prepareButton = null
        playPauseButton = null
        stopButton = null
        routeControlsContainer = null
        speedRowContainer = null
        savedLocationsContainer = null
        renderedTargets = emptyList()
        renderedSelectedKey = null
        layoutParams = null
    }

    private fun actionChip(
        label: String,
        colors: (OverlayPalette) -> Pair<Int, Int>,
        action: () -> Unit,
    ) = TextView(context).apply {
        text = label
        textSize = 11f
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        isClickable = true
        isFocusable = true
        setPadding(dp(4), 0, dp(4), 0)
        val shape = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
        }
        val ripple = RippleDrawable(ColorStateList.valueOf(palette.onSurface.withAlpha(45)), shape, null)
        background = ripple
        val update: () -> Unit = {
            val (container, content) = colors(palette)
            shape.setColor(container)
            setTextColor(content)
            ripple.setColor(ColorStateList.valueOf(content.withAlpha(45)))
        }
        themeUpdates.add(update)
        update()
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            action()
        }
    }

    private fun iconButton(icon: Int, description: String, action: () -> Unit) = ImageButton(context).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(palette.onSurface)
        contentDescription = description
        setPadding(dp(6), dp(6), dp(6), dp(6))
        val shape = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
        }
        val ripple = RippleDrawable(ColorStateList.valueOf(palette.onSurface.withAlpha(35)), shape, null)
        background = ripple
        themeUpdates.add {
            imageTintList = ColorStateList.valueOf(palette.onSurface)
            ripple.setColor(ColorStateList.valueOf(palette.onSurface.withAlpha(35)))
        }
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            action()
        }
    }

    private fun LinearLayout.addActionChip(view: View, heightDp: Int) {
        addView(
            view,
            LinearLayout.LayoutParams(0, dp(heightDp), 1f).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            },
        )
    }

    private fun installDragAndTapGesture(handle: View, onTap: () -> Unit) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false
        val slop = dp(8)
        handle.setOnTouchListener { view, event ->
            val params = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - initialTouchX
                    val dy = event.rawY - initialTouchY
                    if (!moved && (abs(dx) > slop || abs(dy) > slop)) moved = true
                    if (moved && !locked) {
                        params.x = initialX - dx.toInt()
                        params.y = initialY + dy.toInt()
                        root?.let { keepInsideScreen(it, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moved && !locked) {
                        preferences.edit().putInt("x", params.x).putInt("y", params.y).apply()
                    } else if (!moved && event.actionMasked == MotionEvent.ACTION_UP) {
                        view.performClick()
                        onTap()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun keepInsideScreen(view: View, params: WindowManager.LayoutParams) {
        val metrics = context.resources.displayMetrics
        val maxX = (metrics.widthPixels - view.width).coerceAtLeast(0)
        val maxY = (metrics.heightPixels - view.height - dp(24)).coerceAtLeast(0)
        params.x = params.x.coerceIn(0, maxX)
        params.y = params.y.coerceIn(dp(24), maxY.coerceAtLeast(dp(24)))
        runCatching { windowManager.updateViewLayout(view, params) }
    }
}

private class JoystickView(context: Context) : View(context) {
    var onVector: (Float, Float) -> Unit = { _, _ -> }
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.resources.displayMetrics.density
    }
    private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var knobX = 0f
    private var knobY = 0f

    init {
        setPalette(OverlayPalette.resolve(context))
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        contentDescription = AppLanguageResolver.text(context, "路线方向摇杆", "Route direction joystick")
    }

    fun setPalette(palette: OverlayPalette) {
        basePaint.color = palette.secondaryContainer
        ringPaint.color = palette.outline
        centerPaint.color = palette.primaryContainer
        knobPaint.color = palette.primary
        knobPaint.setShadowLayer(10f * context.resources.displayMetrics.density, 0f, 3f, palette.scrim.withAlpha(100))
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val centerX = width / 2f
        val centerY = height / 2f
        val radius = minOf(width, height) * 0.42f
        canvas.drawCircle(centerX, centerY, radius, basePaint)
        canvas.drawCircle(centerX, centerY, radius, ringPaint)
        canvas.drawCircle(centerX, centerY, radius * 0.15f, centerPaint)
        canvas.drawCircle(centerX + knobX * radius, centerY + knobY * radius, radius * 0.30f, knobPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                updateVector(event.x, event.y)
            }
            MotionEvent.ACTION_MOVE -> updateVector(event.x, event.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                knobX = 0f
                knobY = 0f
                onVector(0f, 0f)
                invalidate()
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun updateVector(x: Float, y: Float) {
        val centerX = width / 2f
        val centerY = height / 2f
        val dx = x - centerX
        val dy = y - centerY
        val radius = minOf(width, height) * 0.42f
        val distance = hypot(dx, dy).coerceAtLeast(1f)
        val scale = (distance / radius).coerceAtMost(1f)
        knobX = dx / distance * scale
        knobY = dy / distance * scale
        onVector(knobX, knobY)
        invalidate()
    }
}

private data class OverlayPalette(
    val surface: Int,
    val surfaceContainerHighest: Int,
    val onSurface: Int,
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val secondaryContainer: Int,
    val onSecondaryContainer: Int,
    val errorContainer: Int,
    val onErrorContainer: Int,
    val scrim: Int,
    val outline: Int,
    val paused: Int,
) {
    companion object {
        fun resolve(context: Context): OverlayPalette {
            val preferences = context.getSharedPreferences("atlas_mock_preferences", Context.MODE_PRIVATE)
            val themeMode = preferences.getString("theme_mode", "SYSTEM")
            val systemDark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
            val dark = when (themeMode) {
                "LIGHT" -> false
                "DARK" -> true
                else -> systemDark
            }
            val colors = atlasColorScheme(context, preferences.getBoolean("monet_enabled", true), dark)
            return OverlayPalette(
                surface = colors.surfaceContainerHigh.toArgb(),
                surfaceContainerHighest = colors.surfaceContainerHighest.toArgb(),
                onSurface = colors.onSurface.toArgb(),
                primary = colors.primary.toArgb(),
                onPrimary = colors.onPrimary.toArgb(),
                primaryContainer = colors.primaryContainer.toArgb(),
                onPrimaryContainer = colors.onPrimaryContainer.toArgb(),
                secondaryContainer = colors.secondaryContainer.toArgb(),
                onSecondaryContainer = colors.onSecondaryContainer.toArgb(),
                errorContainer = colors.errorContainer.toArgb(),
                onErrorContainer = colors.onErrorContainer.toArgb(),
                scrim = colors.scrim.toArgb(),
                outline = colors.outlineVariant.toArgb(),
                paused = colors.onSurfaceVariant.toArgb(),
            )
        }
    }
}

private fun Int.withAlpha(alpha: Int): Int = Color.argb(
    alpha.coerceIn(0, 255),
    Color.red(this),
    Color.green(this),
    Color.blue(this),
)

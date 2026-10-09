package dev.aclaniakea.atlasmock.overlay

import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ImageButton
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import dev.aclaniakea.atlasmock.R
import dev.aclaniakea.atlasmock.ui.atlasColorScheme
import dev.aclaniakea.atlasmock.util.AppLanguageResolver
import kotlin.math.hypot

class RouteOverlayController(
    private val context: Context,
    private val callbacks: Callbacks,
) {
    enum class State { READY, PREPARED, RUNNING, PAUSED, FINISHED }

    interface Callbacks {
        fun onPrepare()
        fun onResume()
        fun onPause()
        fun onStop()
        fun onClose()
        fun onOpenApp()
        fun onJoystick(x: Float, y: Float)
    }

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val preferences = context.getSharedPreferences("route_overlay_position", Context.MODE_PRIVATE)
    private var root: View? = null
    private var status: TextView? = null
    private var prepareButton: TextView? = null
    private var playPauseButton: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var currentState = State.READY
    private var locked = preferences.getBoolean("locked", false)
    private var palette = OverlayPalette.resolve(context)
    private val themeUpdates = mutableListOf<() -> Unit>()
    private val themePreferences = context.getSharedPreferences("atlas_mock_preferences", Context.MODE_PRIVATE)
    private val themeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "theme_mode" || key == "monet_enabled") root?.post { refreshTheme() }
    }
    private val density get() = context.resources.displayMetrics.density

    private fun dp(value: Int) = (value * density).toInt()
    private fun t(chinese: String, english: String) = AppLanguageResolver.text(context, chinese, english)

    fun show(): Boolean {
        if (root != null) return true
        if (!Settings.canDrawOverlays(context)) return false
        themeUpdates.clear()
        palette = OverlayPalette.resolve(context)
        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(10), dp(6), dp(10), dp(10))
            elevation = dp(12).toFloat()
            clipToOutline = true
            background = GradientDrawable().apply {
                setColor(palette.surface)
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), palette.outline)
                themeUpdates.add {
                    setColor(palette.surface)
                    setStroke(dp(1), palette.outline)
                }
            }
        }
        val lockIcon = iconButton(
            if (locked) R.drawable.ic_overlay_lock_open else R.drawable.ic_overlay_lock,
            if (locked) t("解锁", "Unlock") else t("锁定", "Lock"),
        ) { }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            status = TextView(context).apply {
                text = t("● 待预备", "● Ready")
                setTextColor(palette.primary)
                textSize = 13f
                gravity = Gravity.CENTER_VERTICAL
                includeFontPadding = false
            }.also { addView(it, LinearLayout.LayoutParams(0, dp(40), 1f)) }
            addView(iconButton(R.drawable.ic_overlay_open, t("打开主页面", "Open app"), callbacks::onOpenApp), LinearLayout.LayoutParams(dp(36), dp(40)))
            addView(lockIcon, LinearLayout.LayoutParams(dp(36), dp(40)))
            addView(iconButton(R.drawable.ic_overlay_close, t("关闭", "Close"), callbacks::onClose), LinearLayout.LayoutParams(dp(36), dp(40)))
        }
        lockIcon.setOnClickListener {
            locked = !locked
            lockIcon.setImageResource(if (locked) R.drawable.ic_overlay_lock_open else R.drawable.ic_overlay_lock)
            lockIcon.contentDescription = if (locked) t("解锁", "Unlock") else t("锁定", "Lock")
            preferences.edit().putBoolean("locked", locked).apply()
        }
        installDragGesture(header)
        panel.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)))
        panel.addView(
            JoystickView(context).apply {
                setPalette(palette)
                themeUpdates.add { setPalette(palette) }
                onVector = callbacks::onJoystick
            },
            LinearLayout.LayoutParams(dp(108), dp(108)),
        )
        panel.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            val armButton = actionChip(t("预备", "Prepare"), { it.secondaryContainer to it.onSecondaryContainer }, callbacks::onPrepare)
            prepareButton = armButton
            addActionChip(armButton)
            val toggleButton = actionChip(t("开始", "Start"), { it.primary to it.onPrimary }) {
                if (currentState == State.RUNNING) callbacks.onPause() else callbacks.onResume()
            }
            playPauseButton = toggleButton
            addActionChip(toggleButton)
            addActionChip(actionChip(t("结束", "End"), { it.errorContainer to it.onErrorContainer }, callbacks::onStop))
        })

        val params = WindowManager.LayoutParams(
            dp(196),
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
            windowManager.addView(panel, params)
            root = panel
            themePreferences.registerOnSharedPreferenceChangeListener(themeListener)
            layoutParams = params
            panel.post { keepInsideScreen(panel, params) }
            true
        }.getOrDefault(false)
    }

    fun setState(state: State) {
        currentState = state
        status?.let { view ->
            view.post {
                view.text = when (state) {
                    State.READY -> t("● 待预备", "● Ready")
                    State.PREPARED -> t("● 已预备", "● Prepared")
                    State.RUNNING -> t("● 运行", "● Running")
                    State.PAUSED -> t("● 暂停", "● Paused")
                    State.FINISHED -> t("● 完成", "● Finished")
                }
                view.setTextColor(if (state == State.RUNNING) palette.primary else palette.paused)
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
            }
        }
    }

    fun refreshTheme() {
        palette = OverlayPalette.resolve(context)
        themeUpdates.forEach { it() }
        setState(currentState)
    }

    fun dismiss() {
        themePreferences.unregisterOnSharedPreferenceChangeListener(themeListener)
        themeUpdates.clear()
        callbacks.onJoystick(0f, 0f)
        root?.let { view -> runCatching { windowManager.removeView(view) } }
        root = null
        status = null
        prepareButton = null
        playPauseButton = null
        layoutParams = null
    }

    private fun actionChip(
        label: String,
        colors: (OverlayPalette) -> Pair<Int, Int>,
        action: () -> Unit,
    ) = TextView(context).apply {
        text = label
        textSize = 12f
        gravity = Gravity.CENTER
        includeFontPadding = false
        isClickable = true
        isFocusable = true
        setPadding(dp(4), 0, dp(4), 0)
        val shape = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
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
        setPadding(dp(8), dp(8), dp(8), dp(8))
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

    private fun LinearLayout.addActionChip(view: View) {
        addView(view, LinearLayout.LayoutParams(
            0,
            dp(44),
            1f,
        ).apply { marginStart = dp(2); marginEnd = dp(2) })
    }

    private fun installDragGesture(handle: View) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        handle.setOnTouchListener { view, event ->
            if (locked) return@setOnTouchListener false
            val params = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initialX - (event.rawX - initialTouchX).toInt()
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    root?.let { keepInsideScreen(it, params) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    preferences.edit().putInt("x", params.x).putInt("y", params.y).apply()
                    if (event.actionMasked == MotionEvent.ACTION_UP) view.performClick()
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
    val onSurface: Int,
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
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
                onSurface = colors.onSurface.toArgb(),
                primary = colors.primary.toArgb(),
                onPrimary = colors.onPrimary.toArgb(),
                primaryContainer = colors.primaryContainer.toArgb(),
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

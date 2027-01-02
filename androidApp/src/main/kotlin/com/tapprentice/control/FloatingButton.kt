package com.tapprentice.control

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.ImageView
import androidx.compose.ui.graphics.toArgb
import com.tapprentice.R
import com.tapprentice.settings.ButtonPlace
import com.tapprentice.ui.theme.Workwear
import kotlin.math.hypot

/**
 * Tapprentice over every app: a tap starts listening. It rests at the left or right edge and can be dragged.
 * Being an accessibility overlay, it lives as long as screen access does and needs no permission of its own.
 */
class FloatingButton(private val service: AccessibilityService, private var place: ButtonPlace, private val onPlaced: (ButtonPlace) -> Unit, private val onTap: () -> Unit) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private val size = (SIZE_DP * density).toInt()
    private val margin = (MARGIN_DP * density).toInt()
    private var view: View? = null
    private val params = WindowManager.LayoutParams(
        size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        title = "Tapprentice button"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setFitInsetsTypes(0)
    }

    fun show() {
        if (view != null) return
        val button = ImageView(service).apply {
            setImageResource(R.drawable.ic_launcher_foreground)
            // The picture has the wide margins of a launcher icon.
            scaleX = 1.3f; scaleY = 1.3f
            contentDescription = "Talk to Tapprentice"
            setOnClickListener { onTap() }
        }
        val round = android.widget.FrameLayout(service).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Workwear.toArgb()); setStroke((1.5f * density).toInt(), android.graphics.Color.WHITE) }
            alpha = RESTING
            addView(button)
        }
        drag(button, round)
        rest()
        runCatching { windows.addView(round, params) }.onSuccess { view = round }.onFailure { Log.w(TAG, "Could not show the button", it) }
    }

    fun hide() {
        view?.let { runCatching { windows.removeViewImmediate(it) } }
        view = null
    }

    /** After the phone is turned, and when the keyboard comes or goes. */
    fun settle() {
        if (view == null) return
        val x = params.x; val y = params.y
        rest()
        if (x != params.x || y != params.y) update()
    }

    private fun rest() {
        val area = area()
        params.x = if (place.left) area.left + margin else area.right - size - margin
        params.y = (area.top + (area.height() - size) * place.down).toInt()
        val keyboard = service.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.let { Rect().also(it::getBoundsInScreen) }
        if (keyboard != null && !keyboard.isEmpty && params.y + size > keyboard.top) params.y = (keyboard.top - size - margin).coerceAtLeast(area.top)
    }

    /** What is left of the screen between the bars. */
    private fun area(): Rect {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val screen = windows.maximumWindowMetrics
            val bars = screen.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            return Rect(bars.left, bars.top, screen.bounds.width() - bars.right, screen.bounds.height() - bars.bottom)
        }
        val real = Point().also { @Suppress("DEPRECATION") windows.defaultDisplay.getRealSize(it) }
        val edge = (BAR_DP * density).toInt()
        val landscape = service.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return Rect(if (landscape) edge else 0, edge, if (landscape) real.x - edge else real.x, real.y - edge)
    }

    /** Positions on the screen, because the window moves along with the finger. */
    @SuppressLint("ClickableViewAccessibility") // a touch that is no drag ends in performClick
    private fun drag(button: View, round: View) {
        val slop = ViewConfiguration.get(service).scaledTouchSlop
        var fromX = 0f; var fromY = 0f; var startX = 0; var startY = 0; var dragging = false
        button.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { fromX = e.rawX; fromY = e.rawY; startX = params.x; startY = params.y; dragging = false; round.alpha = 1f }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && hypot(e.rawX - fromX, e.rawY - fromY) > slop) dragging = true
                    if (dragging) {
                        val area = area()
                        params.x = (startX + e.rawX - fromX).toInt().coerceIn(area.left, area.right - size)
                        params.y = (startY + e.rawY - fromY).toInt().coerceIn(area.top, area.bottom - size)
                        update()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    round.alpha = RESTING
                    if (dragging) {
                        val area = area()
                        place = ButtonPlace(left = params.x + size / 2 < area.centerX(), down = (params.y - area.top).toFloat() / (area.height() - size).coerceAtLeast(1))
                        rest()
                        update()
                        onPlaced(place)
                    } else if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                }
            }
            true
        }
    }

    private fun update() {
        view?.let { runCatching { windows.updateViewLayout(it, params) }.onFailure { e -> Log.w(TAG, "Could not move the button", e) } }
    }

    private companion object {
        const val TAG = "FloatingButton"
        const val SIZE_DP = 52
        const val MARGIN_DP = 6
        const val BAR_DP = 48
        const val RESTING = 0.9f
    }
}

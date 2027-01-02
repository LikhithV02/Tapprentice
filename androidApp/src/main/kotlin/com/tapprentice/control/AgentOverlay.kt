package com.tapprentice.control

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.tapprentice.agent.Bounds
import com.tapprentice.ui.theme.Chalk
import com.tapprentice.ui.theme.Ink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The floating panel and the highlight ring. Accessibility overlays need no "draw over other apps"
 * permission and sit above every app, so another app cannot cover the Allow button.
 */
class AgentOverlay(private val service: AccessibilityService, private val session: ScreenAgentSession) {
    private val windows = service.getSystemService(WindowManager::class.java)
    private var panel: ComposeView? = null
    private var owner: OverlayOwner? = null
    private var ring: RingView? = null
    private var restingY: Int? = null
    private val density = service.resources.displayMetrics.density

    private val panelParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP
        y = (48 * density).toInt()
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        title = "Tapprentice"
    }

    fun show() {
        if (panel != null) return
        val lifecycle = OverlayOwner().also { it.start() }
        val view = ComposeView(service).apply {
            setViewTreeLifecycleOwner(lifecycle)
            setViewTreeSavedStateRegistryOwner(lifecycle)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent { AgentPanel(session, onFocusable = ::acceptTyping, onDrag = ::moveBy) }
        }
        windows.addView(view, panelParams)
        panel = view
        owner = lifecycle
    }

    fun hide() {
        highlight(null)
        session.typing = false
        panel?.let { runCatching { windows.removeViewImmediate(it) } }
        owner?.stop()
        panel = null
        owner = null
        restingY?.let { panelParams.y = it }
        restingY = null
        setFlag(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, true)
    }

    /**
     * The panel only takes keyboard focus while the user is typing, so apps keep theirs. Do not name
     * this setFocusable: inside ComposeView.apply that resolves to View.setFocusable instead.
     */
    private fun acceptTyping(typing: Boolean) {
        session.typing = typing
        // In landscape, or when dragged down, the keyboard would otherwise cover the text box.
        if (typing && restingY == null) {
            restingY = panelParams.y
            panelParams.y = (TYPING_Y_DP * density).toInt()
        } else if (!typing) {
            restingY?.let { panelParams.y = it }
            restingY = null
        }
        setFlag(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, !typing)
    }

    private fun moveBy(dy: Float) {
        val limit = service.resources.displayMetrics.heightPixels - (panel?.height ?: 0)
        panelParams.y = (panelParams.y + dy.toInt()).coerceIn(0, limit.coerceAtLeast(0))
        update()
    }

    private fun setFlag(flag: Int, on: Boolean) {
        val next = if (on) panelParams.flags or flag else panelParams.flags and flag.inv()
        if (next == panelParams.flags) return
        panelParams.flags = next
        update()
    }

    private fun update() {
        panel?.let { runCatching { windows.updateViewLayout(it, panelParams) }.onFailure { e -> Log.w("AgentOverlay", "Could not update the panel", e) } }
    }

    /** Lets a gesture pass through the panel to the app below. */
    suspend fun <T> whileUntouchable(block: suspend () -> T): T = withContext(Dispatchers.Main.immediate) {
        setFlag(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, true)
        try {
            if (panel != null) delay(FRAME_GAP)
            block()
        } finally {
            withContext(NonCancellable) { setFlag(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, false) }
        }
    }

    /** Keeps the panel out of screenshots so the model only sees the app. */
    suspend fun <T> whileHidden(block: suspend () -> T): T = withContext(Dispatchers.Main.immediate) {
        panel?.visibility = View.INVISIBLE
        try {
            delay(FRAME_GAP)
            block()
        } finally {
            panel?.visibility = View.VISIBLE
        }
    }

    fun highlight(bounds: Bounds?) {
        if (bounds == null) {
            ring?.let { runCatching { windows.removeViewImmediate(it) } }
            ring = null
            return
        }
        ring?.let { it.target = bounds; it.invalidate(); return }
        val view = RingView(service, bounds)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        windows.addView(view, params)
        ring = view
    }

    private class RingView(context: Context, var target: Bounds) : View(context) {
        private val d = resources.displayMetrics.density
        private val origin = IntArray(2)
        private val rect = RectF()
        /** Dark around the chalk, so it shows on white screens too. */
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 8 * d; color = Ink.toArgb()
        }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 4 * d; color = Chalk.toArgb()
        }

        override fun onDraw(canvas: Canvas) {
            getLocationOnScreen(origin)
            rect.set(
                target.left - origin[0] - 4 * d, target.top - origin[1] - 4 * d,
                target.right - origin[0] + 4 * d, target.bottom - origin[1] + 4 * d,
            )
            canvas.drawRoundRect(rect, 12 * d, 12 * d, edge)
            canvas.drawRoundRect(rect, 12 * d, 12 * d, line)
        }
    }

    /** Compose needs a lifecycle, which a service window does not have on its own. */
    private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

        fun start() {
            saved.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun stop() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    private companion object {
        const val FRAME_GAP = 80L
        const val TYPING_Y_DP = 28
    }
}

package com.tapprentice.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import com.tapprentice.routine.Touch
import com.tapprentice.ui.theme.LightColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.hypot

/**
 * A clear layer that sees each touch before the app does, then repeats it for the app. Apps don't reliably
 * say what was tapped, so this is the only way to know. Above it sits a small bar with the way out.
 */
class TouchLayer(
    private val service: AccessibilityService,
    private val scope: CoroutineScope,
    /** A finger has come down, so the screen should be read now. */
    private val onDown: () -> Unit,
    /** The touch is passed on once this returns. */
    private val onTouch: suspend (Touch) -> Unit,
    private val onPause: () -> Unit,
    private val onFinish: () -> Unit,
) {
    private class Point(val x: Float, val y: Float, val at: Long)

    private val windows = service.getSystemService(WindowManager::class.java)
    private val d = service.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(service).scaledTouchSlop
    private val points = ArrayList<Point>()
    private var passing = false
    /** The layer received a touch while it should have been letting one through. */
    private var caughtOwn = false
    private var paused = false
    private var fullHeight = 0
    private var shown = false

    private val layer = View(service).apply { setOnTouchListener { _, e -> receive(e); true } }
    private val params = params(0, 0).apply { gravity = Gravity.TOP or Gravity.START }
    private val plain = figtree(400) ?: Typeface.DEFAULT
    private val bold = figtree(600) ?: Typeface.DEFAULT_BOLD
    private val status = label("")
    private val pause = label("Pause") { onPause() }
    private val bar = LinearLayout(service).apply {
        background = GradientDrawable().apply { cornerRadius = 20 * d; setColor(LightColors.stop.toArgb()) }
        addView(status)
        addView(pause)
        addView(label("Finish") { onFinish() })
    }

    fun show() {
        if (shown) return
        shown = true
        measure()
        windows.addView(layer, params)
        windows.addView(bar, params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = (2 * d).toInt() })
    }

    fun hide() {
        if (!shown) return
        shown = false
        runCatching { windows.removeViewImmediate(layer) }
        runCatching { windows.removeViewImmediate(bar) }
    }

    fun say(text: String, paused: Boolean) {
        status.text = text
        pause.text = if (paused) "Resume" else "Pause"
        if (this.paused != paused) {
            this.paused = paused
            applyTouchable()
        }
    }

    /** After a turn of the phone. */
    fun resize() {
        if (!shown) return
        measure()
        update()
    }

    /** The keyboard is left alone: what was typed is read from the field. */
    fun makeRoomForKeyboard() {
        if (!shown) return
        val keyboard = service.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.let { Rect().also(it::getBoundsInScreen) }
        val height = if (keyboard == null || keyboard.isEmpty) fullHeight else (keyboard.top - params.y).coerceIn(1, fullHeight)
        if (height != params.height) { params.height = height; update() }
    }

    private fun measure() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            val screen = windows.maximumWindowMetrics
            val bars = screen.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
            params.width = screen.bounds.width()
            params.y = bars.top
            fullHeight = screen.bounds.height() - bars.top - bars.bottom
        } else {
            val size = android.graphics.Point().also { @Suppress("DEPRECATION") windows.defaultDisplay.getRealSize(it) }
            params.width = size.x
            params.y = (24 * d).toInt()
            fullHeight = size.y - params.y - (48 * d).toInt()
        }
        params.height = fullHeight
    }

    private fun receive(e: MotionEvent) {
        if (passing) {
            val first = points.firstOrNull()
            if (e.actionMasked == MotionEvent.ACTION_DOWN && first != null && hypot(e.rawX - first.x, e.rawY - first.y) < 2) caughtOwn = true
            return
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { points.clear(); points += Point(e.rawX, e.rawY, e.eventTime); onDown() }
            MotionEvent.ACTION_MOVE -> points += Point(e.rawX, e.rawY, e.eventTime)
            MotionEvent.ACTION_UP -> { points += Point(e.rawX, e.rawY, e.eventTime); pass() }
            // Android watches for its own back and home swipes, and takes those touches over.
            MotionEvent.ACTION_CANCEL -> { points.clear(); passing = true; scope.launch { try { onTouch(Touch.System) } finally { passing = false } } }
        }
    }

    private fun pass() {
        val first = points.firstOrNull() ?: return
        val last = points.last()
        val held = last.at - first.at
        val moved = points.any { hypot(it.x - first.x, it.y - first.y) > slop }
        val touch = if (moved) Touch.Swipe((last.x - first.x).toInt(), (last.y - first.y).toInt())
            else Touch.Tap(first.x.toInt(), first.y.toInt(), long = held >= ViewConfiguration.getLongPressTimeout())
        val path = Path().apply { moveTo(first.x, first.y); if (moved) points.drop(1).forEach { lineTo(it.x, it.y) } else lineTo(first.x, first.y) }
        // The next touch cuts a repeated swipe short, so it is over sooner than the finger was.
        val millis = if (moved) held.coerceIn(40, MAX_SWIPE) else held.coerceIn(40, 3_000)
        passing = true
        scope.launch {
            try {
                onTouch(touch)
                stepAside()
                caughtOwn = false
                val completed = shown && repeat(path, millis)
                // On a busy phone the layer may not have been out of the way in time. A finger would have cancelled the
                // repeated touch, so this is never the user's own second tap, which must not press anything twice.
                if (shown && completed && caughtOwn) {
                    delay(SECOND_GAP)
                    repeat(path, millis)
                }
            } finally {
                passing = false
                applyTouchable()
            }
        }
    }

    /** Lets touches through. This takes effect with the next frame, which can be late, so it waits for that one. */
    private suspend fun stepAside() {
        withTimeoutOrNull(FRAME_LIMIT) {
            suspendCancellableCoroutine { drawn ->
                val observer = layer.viewTreeObserver
                observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        layer.viewTreeObserver.removeOnPreDrawListener(this)
                        if (drawn.isActive) drawn.resume(Unit)
                        return true
                    }
                })
                applyTouchable()
                layer.invalidate()
            }
        }
        delay(FRAME_GAP)
    }

    /** False when something got in its way, such as the user's next touch. */
    private suspend fun repeat(path: Path, millis: Long): Boolean = suspendCancellableCoroutine { done ->
        val sent = service.dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, millis)).build(),
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { if (done.isActive) done.resume(true) }
                override fun onCancelled(g: GestureDescription?) { if (done.isActive) done.resume(false) }
            }, null,
        )
        if (!sent && done.isActive) done.resume(false)
    }

    private fun applyTouchable() {
        val flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val next = if (passing || paused) params.flags or flag else params.flags and flag.inv()
        if (next != params.flags) { params.flags = next; update() }
    }

    private fun update() {
        if (shown) runCatching { windows.updateViewLayout(layer, params) }
    }

    private fun label(text: String, onClick: (() -> Unit)? = null) = TextView(service).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 14f
        gravity = Gravity.CENTER
        maxLines = 1
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, (44 * d).toInt())
        setPadding((13 * d).toInt(), 0, (13 * d).toInt(), 0)
        typeface = if (onClick == null) plain else bold
        if (onClick != null) setOnClickListener { onClick() }
    }

    /** The app's own font, outside Compose. Null if it can't be read, and the phone's font will do. */
    private fun figtree(weight: Int): Typeface? =
        Typeface.Builder(service.assets, "composeResources/com.tapprentice.resources/font/figtree.ttf").setFontVariationSettings("'wght' $weight").build()

    private fun params(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    )

    private companion object {
        const val FRAME_GAP = 32L
        const val FRAME_LIMIT = 250L
        const val SECOND_GAP = 120L
        const val MAX_SWIPE = 220L
    }
}

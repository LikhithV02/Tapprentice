package com.tapprentice.control

import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.tapprentice.MainActivity
import com.tapprentice.agent.SafetyPolicy
import com.tapprentice.agent.ScreenSnapshot
import com.tapprentice.routine.Draft
import com.tapprentice.routine.Recorder
import com.tapprentice.routine.Touch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Watches the user do a task once. Everything stays in memory until the user has reviewed it. */
class RecordingSession(private val context: Context, private val agent: ScreenAgentSession, private val onDone: (Draft) -> Unit) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val policy = SafetyPolicy(context.packageName) { agent.settings.restricted }
    private val turn = Mutex()
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()
    private var recorder: Recorder? = null
        set(value) { field = value; _active.value = value != null }
    private var layer: TouchLayer? = null
    private var reading: Deferred<ScreenSnapshot?>? = null
    private var watching: Job? = null
    private var limit: Job? = null
    private var paused = false
    @Volatile private var changed = false

    val isActive: Boolean get() = recorder != null

    /** Returns why it can't start, or null. */
    fun start(): String? {
        if (isActive) return "A recording is already running."
        val service = ScreenAgentService.connected.value?.takeIf { it.isAlive } ?: return "Turn on screen access for Tapprentice first."
        if (agent.isBusy) return "A task is still running. Stop it first."
        agent.endSession()
        val homes = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.filter { it != "com.android.settings" }.toSet() + "com.android.systemui" + context.packageName
        // Tapprentice's own screen is where the recording starts, so it counts as a place to open apps from.
        recorder = Recorder({ s -> if (s.packageName == context.packageName) null else policy.offLimits(s) }, { it in homes })
        paused = false
        layer = TouchLayer(service, scope, onDown = { reading = read() }, onTouch = ::touched, onPause = ::togglePause, onFinish = ::finish).also { it.show() }
        watching = scope.launch { watch() }
        limit = scope.launch { delay(LIMIT); finish() }
        tell()
        return null
    }

    fun onEvent(event: AccessibilityEvent) {
        if (!isActive) return
        changed = true
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) layer?.makeRoomForKeyboard()
    }

    fun onTurned() { layer?.resize() }

    fun finish() {
        val r = recorder ?: return
        scope.launch {
            val last = if (paused) null else withTimeoutOrNull(READ_MILLIS) { read().await() }
            if (recorder !== r) return@launch
            val items = turn.withLock { r.finish(last?.takeIf { it.packageName != context.packageName }) }
            stop()
            onDone(Draft(items, leftOutSecret = r.leftOutSecret, leftOutPayment = r.leftOutPayment))
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
    }

    /** Ends without keeping anything, as when screen access is turned off. */
    fun stop() {
        recorder = null
        layer?.hide()
        layer = null
        watching?.cancel()
        limit?.cancel()
    }

    private fun togglePause() {
        paused = !paused
        tell()
    }

    private fun read(): Deferred<ScreenSnapshot?> = scope.async(Dispatchers.Default) {
        // Between two pages there is a moment when Android shows no readable window at all.
        repeat(READ_TRIES) {
            runCatching { ScreenAgentService.connected.value?.observe() }.onFailure { e -> Log.w(TAG, "Could not read the screen", e) }.getOrNull()?.let { return@async it }
            delay(READ_GAP)
        }
        null
    }

    /** The touch waits for this. It is nearly always instant, and a late touch is better than a lost step. */
    private suspend fun touched(touch: Touch) {
        val screen = withTimeoutOrNull(READ_MILLIS) { (reading ?: read()).await() }
        reading = null
        turn.withLock { recorder?.touch(touch, screen) }
        tell()
    }

    /** Follows typing, and notices private screens without waiting for a touch. */
    private suspend fun watch() {
        while (true) {
            delay(WATCH_MILLIS)
            if (!changed || paused) continue
            changed = false
            if (ScreenAgentService.connected.value?.isUserBusy() == true) { paused = true; tell(); continue }
            val screen = read().await() ?: continue
            turn.withLock { recorder?.look(screen) }
            tell()
        }
    }

    private fun tell() {
        val r = recorder ?: return
        val steps = r.items.size
        layer?.say(
            when {
                paused -> "Paused"
                r.blocked != null -> "Not recording here"
                else -> "● $steps ${if (steps == 1) "step" else "steps"}"
            },
            paused,
        )
    }

    private companion object {
        const val TAG = "RecordingSession"
        const val LIMIT = 10 * 60_000L
        const val READ_MILLIS = 1_500L
        const val READ_TRIES = 6
        const val READ_GAP = 80L
        const val WATCH_MILLIS = 150L
    }
}

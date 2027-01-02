package com.tapprentice

import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import com.tapprentice.chat.ChatController
import com.tapprentice.control.AgentRunLog
import com.tapprentice.chat.Role
import com.tapprentice.control.ScreenAgentService
import com.tapprentice.control.ScreenAgentSession
import com.tapprentice.control.RecordingSession
import com.tapprentice.data.openStorage
import com.tapprentice.plan.Alarms
import com.tapprentice.plan.AndroidPlanPhone
import com.tapprentice.plan.PlanController
import com.tapprentice.routine.RoutineController
import com.tapprentice.gemini.GeminiChat
import com.tapprentice.gemini.GeminiEars
import com.tapprentice.gemini.GeminiHttpApi
import com.tapprentice.voice.Dictation
import com.tapprentice.web.BrowserController
import com.tapprentice.settings.AgentSettings
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class TapprenticeApp : Application() {
    val scope = MainScope()
    val settings by lazy { AgentSettings(this) }
    /** One session for the whole app: the screen, the floating panel and the services all share it. */
    val session by lazy { ScreenAgentSession(this, AgentRunLog(this), settings) }
    private val storage by lazy { openStorage(this) }
    val routines by lazy { RoutineController(MainScope(), storage.routines, session) }
    val alarms by lazy { Alarms(this) }
    val plans by lazy { PlanController(scope, storage.plans, { storage.routines.routines().first() }, AndroidPlanPhone(this, session, alarms), onImproved = routines::suggest) }
    val recording by lazy { RecordingSession(this, session) { routines.review(it) } }
    /** Whether Tapprentice itself is on screen. */
    val inFront = MutableStateFlow(false)
    val dictation by lazy {
        Dictation(
            this, MainScope(), GeminiEars(GeminiHttpApi(geminiHttp(longReplies = false), { Log.w("Dictation", it) }) { settings.key }),
            apps = { ScreenAgentService.connected.value?.apps().orEmpty() },
            recent = { chat.messages.first().takeLast(4).map { "${if (it.role == Role.USER) "User" else "Tapprentice"}: ${it.text.take(160)}" } },
            learned = { settings.learned },
        )
    }
    val browser by lazy {
        BrowserController(MainScope(), GeminiHttpApi(geminiHttp(longReplies = false), { Log.w("Browser", it) }) { settings.key }, now = { LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH)) })
    }
    val chat by lazy {
        ChatController(
            MainScope(), storage.chats,
            GeminiChat(geminiHttp(longReplies = true), { Log.w("GeminiChat", it) }) { settings.key },
            session,
            clock = { LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH)) },
            routines = routines.routines, onImproved = routines::suggest, web = browser,
        )
    }

    override fun onCreate() {
        super.onCreate()
        // Android tells only running apps about an unlock. Screen access keeps this one running. It comes from the system's
        // interface, which counts as another app, and nobody else may send it.
        ContextCompat.registerReceiver(this, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                scope.launch {
                    // In case the lock is still on its way out.
                    val lock = getSystemService(KeyguardManager::class.java)
                    withTimeoutOrNull(5_000) { while (lock.isKeyguardLocked) delay(200) }
                    plans.check()
                }
            }
        }, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_EXPORTED)
        // After a force stop, no alarm is left.
        plans.check()
    }
}

val Context.app: TapprenticeApp get() = applicationContext as TapprenticeApp

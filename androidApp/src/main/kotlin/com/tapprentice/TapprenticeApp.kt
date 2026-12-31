package com.tapprentice

import android.app.Application
import android.content.Context
import android.util.Log
import com.tapprentice.chat.ChatController
import com.tapprentice.control.AgentRunLog
import com.tapprentice.control.ScreenAgentSession
import com.tapprentice.data.chatStore
import com.tapprentice.gemini.GeminiChat
import com.tapprentice.settings.AgentSettings
import kotlinx.coroutines.MainScope
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class TapprenticeApp : Application() {
    val settings by lazy { AgentSettings(this) }
    /** One session for the whole app: the screen, the floating panel and the services all share it. */
    val session by lazy { ScreenAgentSession(this, AgentRunLog(this), settings) }
    val chat by lazy {
        ChatController(
            MainScope(), chatStore(this),
            GeminiChat(geminiHttp(longReplies = true), { Log.w("GeminiChat", it) }) { settings.key },
            session,
            clock = { LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH)) },
        )
    }
}

val Context.app: TapprenticeApp get() = applicationContext as TapprenticeApp

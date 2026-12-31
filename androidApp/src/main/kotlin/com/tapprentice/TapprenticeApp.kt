package com.tapprentice

import android.app.Application
import android.content.Context
import com.tapprentice.control.AgentRunLog
import com.tapprentice.control.ScreenAgentSession
import com.tapprentice.settings.AgentSettings

class TapprenticeApp : Application() {
    val settings by lazy { AgentSettings(this) }
    /** One session for the whole app: the screen, the floating panel and the services all share it. */
    val session by lazy { ScreenAgentSession(this, AgentRunLog(this), settings) }
}

val Context.app: TapprenticeApp get() = applicationContext as TapprenticeApp

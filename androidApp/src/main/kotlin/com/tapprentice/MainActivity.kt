package com.tapprentice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.tapprentice.agent.AgentMode
import com.tapprentice.chat.ui.ChatScreen
import com.tapprentice.routine.ui.ReviewScreen
import com.tapprentice.routine.ui.RoutinesScreen
import com.tapprentice.control.PillButton
import com.tapprentice.control.ScreenAgentService
import com.tapprentice.ui.theme.AppTheme
import com.tapprentice.ui.theme.LocalAppColors

private enum class Page { CHAT, SETTINGS, ROUTINES }

/** Chat, with routines and settings behind it. */
class MainActivity : ComponentActivity() {
    private val session by lazy { app.session }
    private val settings by lazy { app.settings }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // The API key is not a login, so password managers should not offer to save it.
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        setContent {
            AppTheme {
                var page by rememberSaveable { mutableStateOf(Page.CHAT) }
                var problem by remember { mutableStateOf<String?>(null) }
                val draft by app.routines.draft.collectAsState()
                val phoneReady by session.ready.collectAsState()
                if (page != Page.CHAT) BackHandler { page = Page.CHAT }
                val unsaved = draft
                when {
                    unsaved != null -> {
                        // Back must not throw a recording away. The screen has its own way out, which asks first.
                        BackHandler { }
                        // Saved or discarded, this is where it came from.
                        LaunchedEffect(Unit) { page = Page.ROUTINES }
                        ReviewScreen(app.routines, unsaved)
                    }
                    page == Page.SETTINGS -> Setup { page = Page.CHAT }
                    page == Page.ROUTINES -> RoutinesScreen(
                        app.routines, phoneReady, problem,
                        onRecord = { problem = app.recording.start(); if (problem == null) moveTaskToBack(true) },
                        onSettings = { page = Page.SETTINGS }, onBack = { page = Page.CHAT }, onStarted = { moveTaskToBack(true) },
                    )
                    else -> ChatScreen(
                        app.chat, hasKey = settings.key != null, onSettings = { page = Page.SETTINGS }, onTaskStarted = { moveTaskToBack(true) },
                        onRoutines = { page = Page.ROUTINES }, onSaveRoutine = app.routines::review,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        session.onAppOpened()
    }

    /** What the agent needs, and a session without chat, for using the floating panel by voice. */
    @Composable
    private fun Setup(onBack: () -> Unit) {
        val c = LocalAppColors.current
        val ui by session.ui.collectAsState()
        val connected by ScreenAgentService.connected.collectAsState()
        var resumes by remember { mutableIntStateOf(0) }
        LifecycleResumeEffect(Unit) { resumes++; onPauseOrDispose { } }
        val service = remember(connected, resumes) { connected?.takeIf { it.isAlive } }
        var micGranted by remember(resumes) { mutableStateOf(granted(Manifest.permission.RECORD_AUDIO)) }
        val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micGranted = it }
        var mode by rememberSaveable { mutableStateOf(AgentMode.ACT) }
        var hasKey by remember(resumes) { mutableStateOf(settings.key != null) }
        var names by remember(resumes) { mutableStateOf(settings.learned) }

        Column(
            Modifier.fillMaxSize().background(c.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Settings", color = c.accent, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                PillButton("Done", c.accent, c.accentDim, onClick = onBack)
            }
            Text(
                "Ask for something to be done on your phone, by voice or text. Your chats go to Google's Gemini with your own key. While a session is on, so do your requests, what the microphone hears, " +
                    "the text on your screen and the names of your apps. With a free key, " +
                    "Google may use them to improve its products. You are asked before anything is sent, bought or deleted.",
                color = c.txt1, fontSize = 14.sp, lineHeight = 20.sp,
            )

            Card {
                KeyRow(hasKey) { key ->
                    if (key == null) settings.forgetKey()
                    else if (!settings.saveKey(key)) Toast.makeText(this@MainActivity, "This phone could not store the key safely, so it was not saved.", Toast.LENGTH_LONG).show()
                    hasKey = settings.key != null
                }
                if (names.isNotEmpty()) {
                    Row1("Names you corrected", names.takeLast(8).joinToString(", "), ok = false, action = "Forget") {
                        settings.learned = emptyList()
                        names = emptyList()
                    }
                }
            }

            Card {
                Row1(
                    "Screen access",
                    if (service != null) "On" else "Turn on Tapprentice under Accessibility, Downloaded apps",
                    service != null, "Open settings",
                ) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                Row1("Microphone", if (micGranted) "Allowed" else "Optional, for voice", micGranted, "Allow") {
                    askMic.launch(Manifest.permission.RECORD_AUDIO)
                }
            }

            Card {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AgentMode.entries.reversed().forEach { m ->
                        val on = m == mode
                        PillButton(
                            if (m == AgentMode.ACT) "Do it for me" else "Show me how",
                            if (on) c.surf0 else c.txt1, if (on) c.accent else c.surf3, Modifier.weight(1f),
                        ) { mode = m; session.setMode(m) }
                    }
                }
            }

            val ready = service != null && hasKey
            PillButton(
                if (ui.active) "End session" else "Start session without chat",
                if (ready || ui.active) c.surf0 else c.txt2, if (ready || ui.active) c.accent else c.surf3, Modifier.fillMaxWidth(),
            ) {
                if (ui.active) session.endSession()
                else if (ready && session.startSession(mode)) moveTaskToBack(true)
            }
            if (!ready) Text("Add your Gemini API key and turn on screen access to start.", color = c.txt1, fontSize = 13.sp)
        }
    }

    @Composable
    private fun KeyRow(saved: Boolean, onChange: (String?) -> Unit) {
        val c = LocalAppColors.current
        if (saved) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Gemini API key", color = c.txt0, fontSize = 15.sp)
                    Text("Encrypted, on this phone only", color = c.green, fontSize = 13.sp)
                }
                PillButton("Remove", c.accent, c.accentDim) { onChange(null) }
            }
            return
        }
        var text by remember { mutableStateOf("") }
        val save = { if (text.isNotBlank()) onChange(text) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(c.surf0).padding(horizontal = 14.dp, vertical = 12.dp)) {
                if (text.isEmpty()) Text("Paste your Gemini API key", color = c.txt2, fontSize = 14.sp)
                BasicTextField(
                    value = text,
                    onValueChange = { text = it.trim() },
                    singleLine = true,
                    textStyle = TextStyle(color = c.txt0, fontSize = 14.sp),
                    cursorBrush = SolidColor(c.accent),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Gemini API key" },
                )
            }
            PillButton("Save", c.accent, c.accentDim) { save() }
        }
    }

    @Composable
    private fun Card(content: @Composable () -> Unit) {
        val c = LocalAppColors.current
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surf1).border(1.dp, c.border, RoundedCornerShape(16.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) { content() }
    }

    @Composable
    private fun Row1(title: String, detail: String, ok: Boolean, action: String? = null, onAction: () -> Unit = {}) {
        val c = LocalAppColors.current
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, color = c.txt0, fontSize = 15.sp)
                Text(detail, color = if (ok) c.green else c.txt1, fontSize = 13.sp)
            }
            if (!ok && action != null) PillButton(action, c.accent, c.accentDim, onClick = onAction)
        }
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
}

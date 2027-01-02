package com.tapprentice

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateFormat
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.tapprentice.agent.AgentMode
import com.tapprentice.chat.ui.ChatScreen
import com.tapprentice.chat.ui.Hearing
import com.tapprentice.chat.ui.VoiceButtons
import com.tapprentice.control.ScreenAgentService
import com.tapprentice.plan.ui.PlanEditor
import com.tapprentice.plan.ui.PlannedScreen
import com.tapprentice.routine.ui.ReviewScreen
import com.tapprentice.settings.AppsScreen
import com.tapprentice.routine.ui.RoutinesScreen
import com.tapprentice.ui.AppButton
import com.tapprentice.ui.AppCard
import com.tapprentice.ui.AppField
import com.tapprentice.ui.IconAction
import com.tapprentice.ui.Mood
import com.tapprentice.ui.Status
import com.tapprentice.ui.Tone
import com.tapprentice.ui.theme.AppTheme
import com.tapprentice.web.ui.BrowserScreen
import com.tapprentice.ui.theme.Look
import com.tapprentice.ui.theme.isDark
import com.tapprentice.ui.theme.LocalAppColors
import com.tapprentice.ui.theme.LocalAppType
import com.tapprentice.voice.Dictation
import kotlinx.coroutines.launch

private enum class Page { CHAT, SETTINGS, ROUTINES, PLANNED, PLAN, APPS }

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
            val look by settings.look.collectAsState()
            val dark = look.isDark()
            // The clock and icons above the app must stand out from its colours, not from the phone's.
            LaunchedEffect(dark) { SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }.let { enableEdgeToEdge(it, it) } }
            AppTheme(look) {
                var page by rememberSaveable { mutableStateOf(Page.CHAT) }
                var problem by remember { mutableStateOf<String?>(null) }
                val draft by app.routines.draft.collectAsState()
                val phoneReady by session.ready.collectAsState()
                // What the plan screen is about: a routine, and its plan when it is being changed.
                var planRoutine by rememberSaveable { mutableStateOf(0L) }
                var planId by rememberSaveable { mutableStateOf(0L) }
                val leavePlan = { page = if (planId == 0L) Page.ROUTINES else Page.PLANNED }
                val plans by app.plans.plans.collectAsState()
                val routines by app.routines.routines.collectAsState()
                val askToNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
                val is24h = DateFormat.is24HourFormat(this)
                var returns by remember { mutableIntStateOf(0) }
                LifecycleResumeEffect(Unit) { returns++; onPauseOrDispose { } }
                if (page != Page.CHAT) BackHandler { if (page == Page.PLAN) leavePlan() else page = when (page) { Page.PLANNED -> Page.ROUTINES; Page.APPS -> Page.SETTINGS; else -> Page.CHAT } }
                val unsaved = draft
                val website by app.browser.ui.collectAsState()
                val open = website
                val hearing by app.dictation.hearing.collectAsState()
                val trouble by app.dictation.problem.collectAsState()
                when {
                    open != null -> {
                        BackHandler { app.browser.close() }
                        BrowserScreen(app.browser, open)
                    }
                    unsaved != null -> {
                        // Back must not throw a recording away. The screen has its own way out, which asks first.
                        BackHandler { }
                        // Saved or discarded, this is where it came from.
                        LaunchedEffect(Unit) { page = Page.ROUTINES }
                        ReviewScreen(app.routines, unsaved)
                    }
                    page == Page.SETTINGS -> Setup(onApps = { page = Page.APPS }) { page = Page.CHAT }
                    page == Page.APPS -> AppsScreen(settings) { page = Page.SETTINGS }
                    page == Page.ROUTINES -> RoutinesScreen(
                        app.routines, phoneReady, problem,
                        onRecord = { problem = app.recording.start(); if (problem == null) moveTaskToBack(true) },
                        onSettings = { page = Page.SETTINGS }, onBack = { page = Page.CHAT }, onStarted = { moveTaskToBack(true) },
                        planned = plans.groupingBy { it.routineId }.eachCount(), onPlanned = { page = Page.PLANNED }, onPlan = { planRoutine = it.id; planId = 0; page = Page.PLAN },
                    )
                    page == Page.PLANNED -> PlannedScreen(app.plans, routines, is24h, onOpen = { planRoutine = it.routineId; planId = it.id; page = Page.PLAN }, onBack = { page = Page.ROUTINES })
                    page == Page.PLAN && routines.any { it.id == planRoutine } -> PlanEditor(
                        app.plans, routines.first { it.id == planRoutine }, plans.firstOrNull { it.id == planId }, is24h,
                        alarmProblem = remember(returns) { app.alarms.problem().takeUnless { app.alarms.mustAskToNotify } }, onFixAlarm = ::openAlarmSettings,
                        beforeSave = { if (app.alarms.mustAskToNotify && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS) }, onDone = leavePlan,
                    )
                    else -> ChatScreen(
                        app.chat, hasKey = settings.key != null, onSettings = { page = Page.SETTINGS }, onTaskStarted = { moveTaskToBack(true) },
                        onRoutines = { page = Page.ROUTINES }, onSaveRoutine = app.routines::review,
                        voice = VoiceButtons(
                            hearing, trouble, onProblemSeen = { app.dictation.say(null) },
                            onMic = { if (hearing == Hearing.OFF) withMicrophone { allowed -> if (allowed) app.dictation.start { app.chat.send(it) } else app.dictation.say(Dictation.NO_MICROPHONE) } else app.dictation.stop() },
                            onSession = ::startTalking,
                        ),
                    )
                }
            }
        }
    }

    private fun openAlarmSettings() {
        val full = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        val page = if (full) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.fromParts("package", packageName, null)) else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        runCatching { startActivity(page) }
    }

    override fun onStart() {
        super.onStart()
        app.inFront.value = true
    }

    override fun onResume() {
        super.onResume()
        session.onAppOpened()
    }

    override fun onStop() {
        super.onStop()
        app.inFront.value = false
        app.dictation.stop()
    }

    private var afterMicrophone: (Boolean) -> Unit = {}
    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val next = afterMicrophone
        afterMicrophone = {}
        // The answer comes just before the app counts as opened again, which would end a session started here.
        lifecycleScope.launch { lifecycle.withResumed { next(allowed) } }
    }

    private fun withMicrophone(then: (Boolean) -> Unit) {
        if (granted(Manifest.permission.RECORD_AUDIO)) return then(true)
        afterMicrophone = then
        microphone.launch(Manifest.permission.RECORD_AUDIO)
    }

    /** Leaves the app and goes on by voice, with only the panel on screen. Without the microphone it can still be typed to. */
    private fun startTalking() {
        app.dictation.stop()
        app.dictation.say(null)
        if (!session.ready.value) return app.dictation.say(VoiceButtons.Problem("A voice session needs screen access.", inSettings = true))
        withMicrophone { if (session.startTalking(fromButton = false)) moveTaskToBack(true) else app.dictation.say(VoiceButtons.Problem("Turn screen access off and on again.", inSettings = true)) }
    }

    /** What the agent needs, and how it looks and behaves. */
    @Composable
    private fun Setup(onApps: () -> Unit, onBack: () -> Unit) {
        val c = LocalAppColors.current
        val t = LocalAppType.current
        val connected by ScreenAgentService.connected.collectAsState()
        var resumes by remember { mutableIntStateOf(0) }
        LifecycleResumeEffect(Unit) { resumes++; onPauseOrDispose { } }
        val service = remember(connected, resumes) { connected?.takeIf { it.isAlive } }
        var micGranted by remember(resumes) { mutableStateOf(granted(Manifest.permission.RECORD_AUDIO)) }
        val askMic = {
            withMicrophone {
                micGranted = it
                // After two refusals Android no longer shows its question, and only its own page is left.
                if (!it && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
        }
        val mode by settings.mode.collectAsState()
        val button by settings.button.collectAsState()
        var hasKey by remember(resumes) { mutableStateOf(settings.key != null) }
        var names by remember(resumes) { mutableStateOf(settings.learned) }

        Column(
            Modifier.fillMaxSize().background(c.page).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconAction(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = onBack)
                Text("Settings", color = c.ink, style = t.title)
            }
            Text(
                "Ask for something to be done on your phone, by voice or text. Your chats go to Google's Gemini with your own key. While a session is on, so do your requests, what the microphone hears, " +
                    "the text on your screen and the names of your apps. Where text can't say what is there, as in a game or a photo, a picture of the screen goes too. With a free key, " +
                    "Google may use them to improve its products. Messages you approve with Start are sent without asking again. You are asked only before something critical, such as sending, deleting, posting, calling or ordering. Payments are always yours to make.",
                color = c.inkSoft, style = t.body,
            )

            AppCard {
                KeyRow(hasKey) { key ->
                    if (key == null) settings.forgetKey()
                    else if (!settings.saveKey(key)) Toast.makeText(this@MainActivity, "This phone could not store the key safely, so it was not saved.", Toast.LENGTH_LONG).show()
                    hasKey = settings.key != null
                }
                if (names.isNotEmpty()) {
                    Setting("Names you corrected", names.takeLast(8).joinToString(", "), ok = false, action = "Forget") {
                        settings.learned = emptyList()
                        names = emptyList()
                    }
                }
            }

            AppCard {
                Setting(
                    "Screen access",
                    if (service != null) "On" else "Turn on Tapprentice under Accessibility, Downloaded apps",
                    service != null, "Open settings",
                ) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                Setting("Microphone", if (micGranted) "Allowed" else "Optional, for voice", micGranted, "Allow") { askMic() }
            }

            AppCard {
                Setting(
                    "Floating button",
                    if (!button) "Keeps Tapprentice over every app. Tap it and speak." else if (service == null) "Appears once screen access is on" else "On. Tap it in any app and speak. Drag it where you like.",
                    ok = button && service != null, action = if (button) "Turn off" else "Turn on", always = true,
                ) {
                    settings.showButton(!button)
                    if (!button && !micGranted) askMic()
                }
            }

            AppCard {
                val n = settings.restricted.size
                Setting("Apps to stay out of", if (n == 0) "Payment, banking and trading apps" else "$n ${if (n == 1) "app" else "apps"} you chose, and all payment, banking and trading apps", ok = false, action = "Choose", onAction = onApps)
            }

            AppCard {
                val look by settings.look.collectAsState()
                Text("Light or dark", color = c.ink, style = t.cardTitle)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((choice, name) in listOf(Look.PHONE to "Same as phone", Look.LIGHT to "Light", Look.DARK to "Dark")) {
                        AppButton(name, Modifier.weight(if (choice == Look.PHONE) 1.8f else 1f).semantics { selected = choice == look }, if (choice == look) Tone.PRIMARY else Tone.QUIET) { settings.choose(choice) }
                    }
                }
            }

            AppCard {
                Text("In a voice session", color = c.ink, style = t.cardTitle)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AgentMode.entries.reversed().forEach { m ->
                        val on = m == mode
                        AppButton(if (m == AgentMode.ACT) "Do it for me" else "Show me how", Modifier.weight(1f).semantics { selected = on }, if (on) Tone.PRIMARY else Tone.QUIET) { settings.choose(m) }
                    }
                }
            }
        }
    }

    @Composable
    private fun KeyRow(saved: Boolean, onChange: (String?) -> Unit) {
        if (saved) {
            Setting("Gemini API key", "Encrypted, on this phone only", ok = true, action = "Remove", always = true) { onChange(null) }
            return
        }
        var text by remember { mutableStateOf("") }
        val save = { if (text.isNotBlank()) onChange(text) }
        AppField(
            "Gemini API key", text, { text = it.trim() }, placeholder = "Paste it here", singleLine = true, visual = PasswordVisualTransformation(),
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), actions = KeyboardActions(onDone = { save() }),
        )
        AppButton("Save key", Modifier.fillMaxWidth(), enabled = text.isNotBlank()) { save() }
    }

    @Composable
    private fun Setting(title: String, detail: String, ok: Boolean, action: String, always: Boolean = false, onAction: () -> Unit) {
        val c = LocalAppColors.current
        val t = LocalAppType.current
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, color = c.ink, style = t.cardTitle)
                if (ok) Status(detail, Mood.DONE) else Text(detail, color = c.inkSoft, style = t.small)
            }
            if (!ok || always) AppButton(action, tone = Tone.TINT, onClick = onAction)
        }
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
}

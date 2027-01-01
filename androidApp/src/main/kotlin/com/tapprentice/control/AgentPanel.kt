package com.tapprentice.control

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tapprentice.agent.AgentState
import com.tapprentice.ui.AppButton
import com.tapprentice.ui.ControlShape
import com.tapprentice.ui.IconAction
import com.tapprentice.ui.Logo
import com.tapprentice.ui.PanelShape
import com.tapprentice.ui.Tone
import com.tapprentice.ui.theme.AppTheme
import com.tapprentice.ui.theme.Ink
import com.tapprentice.ui.theme.LocalAppColors
import com.tapprentice.ui.theme.LocalAppType
import kotlinx.coroutines.delay

@Composable
fun AgentPanel(session: ScreenAgentSession, onFocusable: (Boolean) -> Unit, onDrag: (Float) -> Unit) {
    val look by session.settings.look.collectAsState()
    AppTheme(look) {
        val c = LocalAppColors.current
        val t = LocalAppType.current
        val ui by session.ui.collectAsState()
        val state = ui.state
        var typing by remember { mutableStateOf(false) }
        LaunchedEffect(typing) { onFocusable(typing) }

        Column(
            Modifier
                .padding(horizontal = 12.dp)
                .fillMaxWidth()
                .clip(PanelShape)
                .background(c.card)
                .border(1.dp, c.line, PanelShape)
                .pointerInput(Unit) { detectVerticalDragGestures { _, dy -> onDrag(dy) } }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ui.comingUp?.let { coming ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Logo(40.dp)
                    Text("${coming.name} starts in ${coming.seconds} ${if (coming.seconds == 1) "second" else "seconds"}", color = c.ink, style = t.cardTitle, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // As with Allow, a tap meant for the app below must not land here.
                    var armed by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { delay(600); armed = true }
                    AppButton("Not now", Modifier.weight(1f), Tone.QUIET, enabled = armed) { session.answerComingUp(false) }
                    AppButton("Start now", Modifier.weight(1f), enabled = armed) { session.answerComingUp(true) }
                }
                return@Column
            }
            if (typing) {
                // Only the text box, so it stays clear of the keyboard in landscape.
                (state as? AgentState.AwaitingAnswer)?.let { Text(it.question, color = c.ink, style = t.body, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                InputRow(
                    if (state is AgentState.AwaitingAnswer) "Your answer" else if (state.isRunning) "Correct the task" else "What should I do?",
                    onClose = { typing = false },
                ) {
                    typing = false
                    session.submit(it)
                }
                return@Column
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state is AgentState.Observing || state is AgentState.Planning || state is AgentState.Executing || state is AgentState.Verifying) {
                    WorkingDot(c.chalk, c.ink)
                }
                Text(
                    headline(ui), color = c.ink, style = t.button,
                    maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (state.isRunning) {
                    IconAction(Icons.Rounded.Stop, "Stop task", tint = c.stop, fill = c.sunken) { session.stopTask() }
                }
                IconAction(
                    Icons.Rounded.Mic, if (ui.listening) "Stop listening" else "Speak",
                    tint = if (ui.listening) Ink else c.action, fill = if (ui.listening) c.chalk else c.tint,
                ) { session.toggleListening() }
                IconAction(Icons.Rounded.Keyboard, "Type", tint = c.action, fill = c.tint) { typing = true }
                if (!state.isRunning) {
                    IconAction(Icons.Rounded.Close, "End session", tint = c.inkSoft) { session.endSession() }
                }
            }

            if (ui.heard.isNotEmpty() && ui.choices.isEmpty()) {
                Text("You said: ${ui.heard}", color = c.inkSoft, style = t.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (ui.choices.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ui.choices.forEach { app -> AppButton(app, Modifier.weight(1f), Tone.TINT) { session.submit("open $app") } }
                }
            }

            when (state) {
                is AgentState.AwaitingConfirmation -> {
                    Text(state.request.reason, color = c.inkSoft, style = t.body)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        // A tap already on its way to the app must not land on a button that just appeared.
                        var armed by remember(state) { mutableStateOf(false) }
                        LaunchedEffect(state) { delay(600); armed = true }
                        AppButton("Don't", Modifier.weight(1f), Tone.QUIET) { session.answerConfirmation(false) }
                        AppButton("Allow", Modifier.weight(1f), enabled = armed) { session.answerConfirmation(true) }
                    }
                }
                is AgentState.Completed -> Result(state.message, c.ink) { session.dismissResult() }
                is AgentState.Failed -> Result(state.reason, c.careful) { session.dismissResult() }
                else -> Unit
            }

            ui.notice?.let { Text(it, color = c.careful, style = t.small) }
        }
    }
}

private fun headline(ui: SessionUi): String = when {
    ui.choices.isNotEmpty() -> "Which app did you mean?"
    ui.transcribing -> "Working out what you said…"
    ui.listening && !ui.state.isRunning -> "Listening…"
    else -> when (val s = ui.state) {
        AgentState.Idle -> "Ready"
        AgentState.Observing -> "Looking at the screen…"
        AgentState.Planning -> "Thinking…"
        is AgentState.Executing -> s.description
        AgentState.Verifying -> "Checking…"
        is AgentState.AwaitingConfirmation -> s.request.action + "?"
        is AgentState.AwaitingAnswer -> s.question
        is AgentState.AwaitingUser -> s.instruction
        AgentState.Interrupted -> "Stopped"
        is AgentState.Completed -> if (s.yours) "Over to you" else "Done"
        is AgentState.Failed -> "Couldn't finish"
    }
}

/** Blinks twice a second, which costs far less battery than a smooth spinner over every app. */
@Composable
private fun WorkingDot(on: Color, off: Color) {
    var lit by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { while (true) { delay(500); lit = !lit } }
    Box(Modifier.size(14.dp).clip(CircleShape).background(on).border(if (lit) 1.dp else 3.dp, off, CircleShape))
}

@Composable
private fun Result(text: String, color: Color, onDismiss: () -> Unit) {
    Text(
        text, color = color, style = LocalAppType.current.body,
        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()).clickable(onClick = onDismiss),
    )
}

@Composable
private fun InputRow(placeholder: String, onClose: () -> Unit, onSubmit: (String) -> Unit) {
    val c = LocalAppColors.current
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    // The window becomes focusable a moment after the row appears.
    LaunchedEffect(Unit) { delay(150); focus.requestFocus() }
    fun send() { if (text.isNotBlank()) onSubmit(text) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f).clip(ControlShape).background(c.page).border(1.dp, c.inkSoft, ControlShape).padding(horizontal = 14.dp, vertical = 12.dp)) {
            if (text.isEmpty()) Text(placeholder, color = c.inkSoft, style = LocalAppType.current.body)
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(500) },
                textStyle = LocalAppType.current.body.copy(color = c.ink),
                cursorBrush = SolidColor(c.action),
                maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        IconAction(Icons.Rounded.ArrowUpward, "Send", tint = c.onAction, fill = c.action) { send() }
        IconAction(Icons.Rounded.Close, "Hide text box", tint = c.inkSoft, onClick = onClose)
    }
}

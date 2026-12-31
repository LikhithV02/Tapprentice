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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapprentice.agent.AgentState
import com.tapprentice.ui.theme.AppTheme
import com.tapprentice.ui.theme.LocalAppColors
import kotlinx.coroutines.delay

@Composable
fun AgentPanel(session: ScreenAgentSession, onFocusable: (Boolean) -> Unit, onDrag: (Float) -> Unit) {
    AppTheme {
        val c = LocalAppColors.current
        val ui by session.ui.collectAsState()
        val state = ui.state
        var typing by remember { mutableStateOf(false) }
        LaunchedEffect(typing) { onFocusable(typing) }

        Column(
            Modifier
                .padding(horizontal = 12.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(c.surf2)
                .border(1.dp, c.border2, RoundedCornerShape(22.dp))
                .pointerInput(Unit) { detectVerticalDragGestures { _, dy -> onDrag(dy) } }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (typing) {
                // Only the text box, so it stays clear of the keyboard in landscape.
                (state as? AgentState.AwaitingAnswer)?.let { Text(it.question, color = c.txt0, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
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
                    WorkingDot(c.accent, c.accentDim)
                }
                Text(
                    headline(ui), color = c.txt0, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (state.isRunning) {
                    RoundButton(Icons.Default.Stop, "Stop task", c.pink, c.pinkDim) { session.stopTask() }
                }
                RoundButton(
                    Icons.Default.Mic, if (ui.listening) "Stop listening" else "Speak",
                    if (ui.listening) c.surf0 else c.accent, if (ui.listening) c.accent else c.accentDim,
                ) { session.toggleListening() }
                RoundButton(Icons.Default.Keyboard, "Type", c.accent, c.accentDim) { typing = true }
                if (!state.isRunning) {
                    RoundButton(Icons.Default.Close, "End session", c.txt1, Color.Transparent) { session.endSession() }
                }
            }

            if (ui.heard.isNotEmpty() && ui.choices.isEmpty()) {
                Text("You said: ${ui.heard}", color = c.txt1, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (ui.choices.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ui.choices.forEach { app -> PillButton(app, c.accent, c.accentDim, Modifier.weight(1f)) { session.submit("open $app") } }
                }
            }

            when (state) {
                is AgentState.AwaitingConfirmation -> {
                    Text(state.request.reason, color = c.txt1, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        // A tap already on its way to the app must not land on a button that just appeared.
                        var armed by remember(state) { mutableStateOf(false) }
                        LaunchedEffect(state) { delay(600); armed = true }
                        PillButton("Don't", c.txt0, c.surf4, Modifier.weight(1f)) { session.answerConfirmation(false) }
                        PillButton("Allow", if (armed) c.surf0 else c.txt2, if (armed) c.accent else c.surf3, Modifier.weight(1f)) {
                            if (armed) session.answerConfirmation(true)
                        }
                    }
                }
                is AgentState.Completed -> Result(state.message, c.txt0) { session.dismissResult() }
                is AgentState.Failed -> Result(state.reason, c.amber) { session.dismissResult() }
                else -> Unit
            }

            ui.notice?.let { Text(it, color = c.amber, fontSize = 13.sp) }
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
        is AgentState.Completed -> "Done"
        is AgentState.Failed -> "Couldn't finish"
    }
}

/** Blinks twice a second, which costs far less battery than a smooth spinner over every app. */
@Composable
private fun WorkingDot(on: Color, off: Color) {
    var lit by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { while (true) { delay(500); lit = !lit } }
    Box(Modifier.size(10.dp).clip(CircleShape).background(if (lit) on else off))
}

@Composable
private fun Result(text: String, color: Color, onDismiss: () -> Unit) {
    Text(
        text, color = color, fontSize = 14.sp, lineHeight = 20.sp,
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
        Box(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(c.surf0).padding(horizontal = 14.dp, vertical = 12.dp)) {
            if (text.isEmpty()) Text(placeholder, color = c.txt2, fontSize = 14.sp)
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(500) },
                textStyle = TextStyle(color = c.txt0, fontSize = 14.sp),
                cursorBrush = SolidColor(c.accent),
                maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        RoundButton(Icons.AutoMirrored.Filled.Send, "Send", c.accent, c.accentDim) { send() }
        RoundButton(Icons.Default.Close, "Hide text box", c.txt1, Color.Transparent, onClose)
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, tint: Color, background: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(background).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = tint, modifier = Modifier.size(20.dp)) }
}

@Composable
internal fun PillButton(label: String, color: Color, background: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(24.dp)).background(background).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
}

package com.tapprentice.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapprentice.agent.SavedStep
import com.tapprentice.agent.SendApproval
import com.tapprentice.chat.Chat
import com.tapprentice.chat.ChatController
import com.tapprentice.chat.Message
import com.tapprentice.chat.Role
import com.tapprentice.chat.TaskState
import com.tapprentice.ui.AppButton
import com.tapprentice.ui.AppCard
import com.tapprentice.ui.CardShape
import com.tapprentice.ui.Careful
import com.tapprentice.ui.ControlShape
import com.tapprentice.ui.IconAction
import com.tapprentice.ui.Logo
import com.tapprentice.ui.Mood
import com.tapprentice.ui.Status
import com.tapprentice.ui.StepMark
import com.tapprentice.ui.Steps
import com.tapprentice.ui.TextAction
import com.tapprentice.ui.Tone
import com.tapprentice.ui.theme.Ink
import com.tapprentice.ui.theme.LocalAppColors
import com.tapprentice.ui.theme.LocalAppType
import kotlinx.coroutines.launch

/** [onRoutines] is null where there are none, and so is [voice]. [onTaskStarted] should move the app out of the way, because the agent never works on its own screen. */
@Composable
fun ChatScreen(
    controller: ChatController, hasKey: Boolean, onSettings: () -> Unit, onTaskStarted: () -> Unit, onRoutines: (() -> Unit)?, onSaveRoutine: (List<SavedStep>) -> Unit,
    voice: VoiceButtons? = null,
) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    val ui by controller.ui.collectAsState()
    val chats by controller.chats.collectAsState(emptyList())
    val messages by controller.messages.collectAsState(emptyList())
    val phoneReady by controller.phoneReady.collectAsState()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            Chats(chats, ui.chatId, onOpen = { controller.open(it); scope.launch { drawer.close() } }, onDelete = controller::delete, onRoutines = onRoutines)
        },
    ) {
        Column(Modifier.fillMaxSize().background(c.page).safeDrawingPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconAction(Icons.Rounded.Menu, "Chats") { scope.launch { drawer.open() } }
                Text(
                    chats.firstOrNull { it.id == ui.chatId }?.title ?: "Tapprentice", color = c.ink, style = t.title.copy(fontSize = 18.sp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                )
                if (ui.chatId != null) IconAction(Icons.Rounded.Add, "New chat") { controller.open(null) }
                IconAction(Icons.Rounded.Tune, "Settings", onClick = onSettings)
            }
            val partial = ui.partial.takeIf { ui.replyingTo != null && ui.replyingTo == ui.chatId }
            Conversation(
                messages, partial, phoneReady, Modifier.weight(1f).widthIn(max = 760.dp).fillMaxWidth(),
                onStart = { if (controller.startTask(it) && it.offer == null) onTaskStarted() }, onCancel = controller::cancelTask, onSettings = onSettings, onSaveRoutine = onSaveRoutine, onRoutines = onRoutines,
            )
            ui.error?.let { Careful(it, NOTICE, if (ui.canRetry) "Try again" else "OK", if (ui.canRetry) controller::retry else controller::dismissError) }
            voice?.problem?.let { p -> Careful(p.text, NOTICE, if (p.inSettings) "Open Settings" else "OK") { voice.onProblemSeen(); if (p.inSettings) onSettings() } }
            if (!hasKey) Careful("Add your Gemini API key to start.", NOTICE, "Add key", onSettings)
            Composer(replying = ui.replyingTo != null, enabled = hasKey, onSend = controller::send, onStop = controller::stopReply, voice = voice)
        }
    }
}

@Composable
private fun Conversation(
    messages: List<Message>, partial: String?, phoneReady: Boolean, modifier: Modifier,
    onStart: (Message) -> Unit, onCancel: (Message) -> Unit, onSettings: () -> Unit, onSaveRoutine: (List<SavedStep>) -> Unit, onRoutines: (() -> Unit)?,
) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    if (messages.isEmpty() && partial == null) {
        // Scrolls, so nothing is lost with large text or the keyboard open.
        Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // Its clear space would push it in from the text.
            Logo(88.dp, Modifier.offset(x = (-9).dp))
            Text("What can I do for you?", color = c.ink, style = t.welcome)
            Text("Ask me anything, or hand me something to do on this phone.", color = c.inkSoft, style = t.body)
            if (onRoutines != null) AppButton("Record or run a routine", Modifier.padding(top = 8.dp), Tone.TINT, onClick = onRoutines)
        }
        return
    }
    val list = rememberLazyListState()
    // Newest first and drawn from the bottom up, so the latest words stay in view as they arrive.
    LaunchedEffect(messages.lastOrNull()?.id, partial != null) { list.scrollToItem(0) }
    LazyColumn(modifier.padding(horizontal = 16.dp), list, reverseLayout = true, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.Bottom)) {
        if (partial != null) item("partial") { Reply(partial.ifEmpty { "Thinking…" }, dim = partial.isEmpty()) }
        items(messages.asReversed(), key = { it.id }) { m ->
            when (m.role) {
                Role.USER -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    SelectionContainer {
                        Text(
                            m.text, color = c.ink, style = t.body,
                            modifier = Modifier.padding(start = 48.dp).clip(MINE).background(c.tint).padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }
                Role.ASSISTANT -> if (m.text.isNotBlank()) Reply(m.text)
                Role.TASK -> TaskCard(m, phoneReady, onStart, onCancel, onSettings, onSaveRoutine)
            }
        }
    }
}

@Composable
private fun Reply(text: String, dim: Boolean = false) {
    val c = LocalAppColors.current
    val styled = remember(text, c) { markdown(text, c.sunken) }
    SelectionContainer { Text(styled, color = if (dim) c.inkSoft else c.ink, style = LocalAppType.current.body, modifier = Modifier.fillMaxWidth()) }
}

@Composable
private fun TaskCard(m: Message, phoneReady: Boolean, onStart: (Message) -> Unit, onCancel: (Message) -> Unit, onSettings: () -> Unit, onSaveRoutine: (List<SavedStep>) -> Unit) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    AppCard {
        when (m.task) {
            TaskState.PROPOSED, null -> Text(if (m.offer == null) "Do this on your phone?" else if (m.offer.endsHere) "Shall I do this?" else "Shall I prepare this?", color = c.inkSoft, style = t.small)
            TaskState.RUNNING -> Status("Working on it…", Mood.WORKING)
            TaskState.DONE -> Status("Done", Mood.DONE)
            TaskState.FAILED -> Status("Couldn't finish", Mood.CAREFUL)
            TaskState.HANDED_BACK -> Status("Over to you", Mood.CAREFUL)
            TaskState.CANCELLED -> Status("Not run", Mood.STOPPED)
            TaskState.STOPPED -> Status("Stopped", Mood.STOPPED)
            TaskState.INTERRUPTED -> Status("Interrupted because the app closed", Mood.STOPPED)
        }
        // Always in full: this is exactly what the user agrees to.
        Text(m.text, color = c.ink, style = t.cardTitle)
        if (m.steps.isNotEmpty()) Steps(m.steps) { if (m.task == TaskState.DONE) StepMark.DONE else StepMark.PAST }
        if (m.result.isNotEmpty()) SelectionContainer { Text(m.result, color = c.ink, style = t.body) }
        if (m.recording.isNotEmpty()) TextAction("Save as routine") { onSaveRoutine(m.recording) }
        if (m.task == TaskState.PROPOSED) {
            if (m.routine == null && m.offer == null && SendApproval.of(m.text) != null) Text("Start also sends it. I ask again only if something on the screen is different.", color = c.inkSoft, style = t.small)
            // What is prepared, or done in the app's own browser, needs no access to the screen.
            val ready = phoneReady || m.offer != null
            if (!ready) Text("I need screen access for this. You can turn it on in Settings.", color = c.inkSoft, style = t.small)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppButton("Not now", Modifier.weight(1f), Tone.QUIET) { onCancel(m) }
                if (ready) AppButton(m.offer?.button ?: "Start", Modifier.weight(1f)) { onStart(m) }
                else AppButton("Open Settings", Modifier.weight(1f), onClick = onSettings)
            }
        }
    }
}

@Composable
private fun Composer(replying: Boolean, enabled: Boolean, onSend: (String) -> Boolean, onStop: () -> Unit, voice: VoiceButtons?) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    var text by rememberSaveable { mutableStateOf("") }
    val ready = enabled && text.isNotBlank()
    val hearing = voice?.hearing ?: Hearing.OFF
    Row(
        Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(12.dp).clip(CardShape).background(c.card)
            .border(1.dp, c.line, CardShape).padding(start = 16.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
            if (text.isEmpty()) Text(
                when (hearing) { Hearing.OFF -> "Ask, or say what to do"; Hearing.LISTENING -> "Listening…"; Hearing.WORKING -> "Working out what you said…" }, color = c.inkSoft, style = t.body,
            )
            BasicTextField(
                text, { text = it }, enabled = enabled, maxLines = 6, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Message" },
                textStyle = t.body.copy(color = c.ink), cursorBrush = SolidColor(c.action),
            )
        }
        if (replying) IconAction(Icons.Rounded.Stop, "Stop reply", tint = c.stop, fill = c.sunken, onClick = onStop)
        else if (voice != null && text.isBlank()) {
            val on = hearing != Hearing.OFF
            IconAction(Icons.Rounded.Mic, if (on) "Stop listening" else "Speak", Modifier.padding(end = 4.dp), tint = if (on) Ink else if (enabled) c.action else c.inkSoft, fill = if (on) c.chalk else Color.Transparent, enabled = enabled, onClick = voice.onMic)
            IconAction(Icons.Rounded.GraphicEq, "Start voice session", tint = if (enabled) c.onAction else c.inkSoft, fill = if (enabled) c.action else c.sunken, enabled = enabled, onClick = voice.onSession)
        }
        else IconAction(Icons.Rounded.ArrowUpward, "Send", tint = if (ready) c.onAction else c.inkSoft, fill = if (ready) c.action else c.sunken, enabled = ready) { if (onSend(text)) text = "" }
    }
}

private val NOTICE = Modifier.widthIn(max = 760.dp).padding(horizontal = 12.dp)

/** The user's own words point back at them. */
private val MINE = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)

@Composable
private fun Chats(chats: List<Chat>, open: Long?, onOpen: (Long?) -> Unit, onDelete: (Long) -> Unit, onRoutines: (() -> Unit)?) {
    val c = LocalAppColors.current
    var deleting by remember { mutableStateOf<Chat?>(null) }
    ModalDrawerSheet(Modifier.fillMaxHeight().widthIn(max = 320.dp), drawerContainerColor = c.page) {
        Row(Modifier.padding(start = 16.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Logo(40.dp)
            Text("Tapprentice", color = c.ink, style = LocalAppType.current.title)
        }
        AppButton("New chat", Modifier.fillMaxWidth().padding(12.dp)) { onOpen(null) }
        if (onRoutines != null) AppButton("Routines", Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp), Tone.QUIET, onClick = onRoutines)
        LazyColumn(Modifier.weight(1f)) {
            items(chats, key = { it.id }) { chat ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(ControlShape).background(if (chat.id == open) c.sunken else Color.Transparent)
                        .clickable { onOpen(chat.id) }.padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(chat.title, color = c.ink, style = LocalAppType.current.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconAction(Icons.Rounded.DeleteOutline, "Delete ${chat.title}", tint = c.inkSoft) { deleting = chat }
                }
            }
        }
    }
    deleting?.let { chat ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this chat?") },
            text = { Text("“${chat.title}” will be removed from this phone. This can't be undone.") },
            confirmButton = { TextButton({ onDelete(chat.id); deleting = null }) { Text("Delete", color = c.stop) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Keep") } },
        )
    }
}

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapprentice.agent.SavedStep
import com.tapprentice.chat.Chat
import com.tapprentice.chat.ChatController
import com.tapprentice.chat.Message
import com.tapprentice.chat.Role
import com.tapprentice.chat.TaskState
import com.tapprentice.ui.theme.LocalAppColors
import kotlinx.coroutines.launch

/** [onTaskStarted] should move the app out of the way, because the agent never works on its own screen. */
@Composable
fun ChatScreen(
    controller: ChatController, hasKey: Boolean, onSettings: () -> Unit, onTaskStarted: () -> Unit, onRoutines: () -> Unit, onSaveRoutine: (List<SavedStep>) -> Unit,
) {
    val c = LocalAppColors.current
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
        Column(Modifier.fillMaxSize().background(c.bg).safeDrawingPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ scope.launch { drawer.open() } }) { Icon(Icons.Default.Menu, "Chats", tint = c.txt1) }
                Text(
                    chats.firstOrNull { it.id == ui.chatId }?.title ?: "Tapprentice", color = c.txt0, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                )
                IconButton({ controller.open(null) }) { Icon(Icons.Default.Add, "New chat", tint = c.txt1) }
                IconButton(onSettings) { Icon(Icons.Default.Settings, "Settings", tint = c.txt1) }
            }
            val partial = ui.partial.takeIf { ui.replyingTo != null && ui.replyingTo == ui.chatId }
            Conversation(
                messages, partial, phoneReady, Modifier.weight(1f).widthIn(max = 760.dp).fillMaxWidth(),
                onStart = { if (controller.startTask(it)) onTaskStarted() }, onCancel = controller::cancelTask, onSettings = onSettings, onSaveRoutine = onSaveRoutine,
            )
            ui.error?.let { Problem(it, ui.canRetry, controller::retry, controller::dismissError) }
            if (!hasKey) Notice("Add your Gemini API key to start chatting.", "Add key", onSettings)
            Composer(replying = ui.replyingTo != null, enabled = hasKey, onSend = controller::send, onStop = controller::stopReply)
        }
    }
}

@Composable
private fun Conversation(
    messages: List<Message>, partial: String?, phoneReady: Boolean, modifier: Modifier,
    onStart: (Message) -> Unit, onCancel: (Message) -> Unit, onSettings: () -> Unit, onSaveRoutine: (List<SavedStep>) -> Unit,
) {
    val c = LocalAppColors.current
    if (messages.isEmpty() && partial == null) {
        Column(modifier.padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("What can I help with?", color = c.txt0, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text("Ask anything, or ask for something to be done on this phone.", color = c.txt1, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        }
        return
    }
    val list = rememberLazyListState()
    // Newest first and drawn from the bottom up, so the latest words stay in view as they arrive.
    LaunchedEffect(messages.lastOrNull()?.id, partial != null) { list.scrollToItem(0) }
    LazyColumn(modifier.padding(horizontal = 16.dp), list, reverseLayout = true, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Bottom)) {
        if (partial != null) item("partial") { Reply(partial.ifEmpty { "Thinking…" }, dim = partial.isEmpty()) }
        items(messages.asReversed(), key = { it.id }) { m ->
            when (m.role) {
                Role.USER -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    SelectionContainer {
                        Text(
                            m.text, color = c.txt0, fontSize = 15.sp, lineHeight = 22.sp,
                            modifier = Modifier.padding(start = 48.dp).clip(RoundedCornerShape(18.dp)).background(c.surf3).padding(horizontal = 14.dp, vertical = 10.dp),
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
    val styled = remember(text, c) { markdown(text, c.surf3) }
    SelectionContainer { Text(styled, color = if (dim) c.txt2 else c.txt0, fontSize = 15.sp, lineHeight = 23.sp, modifier = Modifier.fillMaxWidth()) }
}

@Composable
private fun TaskCard(m: Message, phoneReady: Boolean, onStart: (Message) -> Unit, onCancel: (Message) -> Unit, onSettings: () -> Unit, onSaveRoutine: (List<SavedStep>) -> Unit) {
    val c = LocalAppColors.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surf1).border(1.dp, c.border2, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val (status, color) = when (m.task) {
            TaskState.PROPOSED, null -> "Do this on your phone?" to c.accent
            TaskState.RUNNING -> "Working on it…" to c.accent
            TaskState.DONE -> "Done" to c.green
            TaskState.FAILED -> "Couldn't finish" to c.amber
            TaskState.HANDED_BACK -> "Over to you" to c.amber
            TaskState.CANCELLED -> "Not run" to c.txt1
            TaskState.STOPPED -> "Stopped" to c.txt1
            TaskState.INTERRUPTED -> "Interrupted because the app closed" to c.txt1
        }
        Text(status, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        // Always in full: this is exactly what the user agrees to.
        Text(m.text, color = c.txt0, fontSize = 15.sp, lineHeight = 22.sp)
        m.steps.forEach { Text("•  $it", color = c.txt1, fontSize = 13.sp) }
        if (m.result.isNotEmpty()) SelectionContainer { Text(m.result, color = c.txt0, fontSize = 14.sp, lineHeight = 20.sp) }
        if (m.recording.isNotEmpty()) Text(
            "Save as routine", color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onSaveRoutine(m.recording) }.padding(vertical = 6.dp),
        )
        if (m.task == TaskState.PROPOSED) {
            if (!phoneReady) Text("Tapprentice needs screen access for this. You can turn it on in Settings.", color = c.txt1, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill("Cancel", c.txt0, c.surf3, Modifier.weight(1f)) { onCancel(m) }
                if (phoneReady) Pill("Start", c.surf0, c.accent, Modifier.weight(1f)) { onStart(m) }
                else Pill("Open Settings", c.surf0, c.accent, Modifier.weight(1f), onSettings)
            }
        }
    }
}

@Composable
private fun Composer(replying: Boolean, enabled: Boolean, onSend: (String) -> Boolean, onStop: () -> Unit) {
    val c = LocalAppColors.current
    var text by rememberSaveable { mutableStateOf("") }
    Row(
        Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(24.dp)).background(c.surf1)
            .border(1.dp, c.border2, RoundedCornerShape(24.dp)).padding(start = 18.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
            if (text.isEmpty()) Text("Message", color = c.txt2, fontSize = 15.sp)
            BasicTextField(
                text, { text = it }, enabled = enabled, maxLines = 6, modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Message" },
                textStyle = TextStyle(color = c.txt0, fontSize = 15.sp, lineHeight = 21.sp), cursorBrush = SolidColor(c.accent),
            )
        }
        if (replying) IconButton(onStop) { Icon(Icons.Default.Stop, "Stop reply", tint = c.pink) }
        else IconButton({ if (onSend(text)) text = "" }, enabled = enabled && text.isNotBlank()) {
            Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = if (enabled && text.isNotBlank()) c.accent else c.txt3)
        }
    }
}

@Composable
private fun Problem(text: String, canRetry: Boolean, onRetry: () -> Unit, onDismiss: () -> Unit) =
    Notice(text, if (canRetry) "Try again" else "OK", if (canRetry) onRetry else onDismiss)

@Composable
private fun Notice(text: String, action: String, onAction: () -> Unit) {
    val c = LocalAppColors.current
    Row(
        Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(14.dp)).background(c.amberDim).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = c.txt0, fontSize = 14.sp, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
        TextButton(onAction) { Text(action, color = c.accent) }
    }
}

@Composable
private fun Chats(chats: List<Chat>, open: Long?, onOpen: (Long?) -> Unit, onDelete: (Long) -> Unit, onRoutines: () -> Unit) {
    val c = LocalAppColors.current
    var deleting by remember { mutableStateOf<Chat?>(null) }
    ModalDrawerSheet(Modifier.fillMaxHeight().widthIn(max = 320.dp), drawerContainerColor = c.surf1) {
        Pill("New chat", c.accent, c.accentDim, Modifier.fillMaxWidth().padding(12.dp)) { onOpen(null) }
        Pill("Routines", c.txt0, c.surf3, Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp), onRoutines)
        LazyColumn(Modifier.weight(1f)) {
            items(chats, key = { it.id }) { chat ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(12.dp)).background(if (chat.id == open) c.surf3 else Color.Transparent)
                        .clickable { onOpen(chat.id) }.padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(chat.title, color = c.txt0, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton({ deleting = chat }) { Icon(Icons.Default.Delete, "Delete ${chat.title}", tint = c.txt2) }
                }
            }
        }
    }
    deleting?.let { chat ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this chat?") },
            text = { Text("“${chat.title}” will be removed from this phone. This can't be undone.") },
            confirmButton = { TextButton({ onDelete(chat.id); deleting = null }) { Text("Delete", color = c.pink) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Keep") } },
        )
    }
}

@Composable
private fun Pill(label: String, color: Color, background: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(24.dp)).background(background).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        Text(label, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

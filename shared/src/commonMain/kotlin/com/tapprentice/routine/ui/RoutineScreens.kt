package com.tapprentice.routine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapprentice.chat.TaskReport
import com.tapprentice.chat.TaskState
import com.tapprentice.routine.Draft
import com.tapprentice.routine.RecordedItem
import com.tapprentice.routine.Routine
import com.tapprentice.routine.RoutineController
import com.tapprentice.routine.changeable
import com.tapprentice.routine.inWords
import com.tapprentice.ui.theme.LocalAppColors

@Composable
fun RoutinesScreen(controller: RoutineController, phoneReady: Boolean, problem: String?, onRecord: () -> Unit, onSettings: () -> Unit, onBack: () -> Unit, onStarted: () -> Unit) {
    val c = LocalAppColors.current
    val routines by controller.routines.collectAsState()
    val runs by controller.runs.collectAsState()
    val better by controller.better.collectAsState()
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleting by remember { mutableStateOf<Routine?>(null) }
    Page("Routines", onBack) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Card {
                    Text("Show it once", color = c.txt0, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Do a task yourself while Tapprentice notes each tap and what you type. A red bar at the top lets you pause or finish. " +
                            "It stays on this phone, and you check it before anything is saved. Passwords, codes and payments are left out.",
                        color = c.txt1, fontSize = 14.sp, lineHeight = 20.sp,
                    )
                    if (problem != null) Text(problem, color = c.amber, fontSize = 13.sp)
                    if (phoneReady) Button("Record a task", Modifier.fillMaxWidth(), onRecord)
                    else {
                        Text("This needs screen access, which you can turn on in Settings.", color = c.txt1, fontSize = 13.sp)
                        Button("Open Settings", Modifier.fillMaxWidth(), onSettings)
                    }
                }
            }
            items(routines, key = { it.id }) { r ->
                Card {
                    Row(Modifier.clickable { open = if (open == r.id) null else r.id }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.name, color = c.txt0, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text("${r.steps.size} steps" + if (r.parts.isEmpty()) "" else " · changes: ${r.parts.joinToString { it.name }}", color = c.txt1, fontSize = 13.sp)
                        }
                        IconButton({ deleting = r }) { Icon(Icons.Default.Delete, "Delete ${r.name}", tint = c.txt2) }
                    }
                    if (r.id in runs) Result(runs[r.id])
                    if (r.id in better) {
                        Text("Gemini found another way for a step. Use it from now on?", color = c.txt0, fontSize = 14.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            Link("Remember this way") { controller.rememberBetter(r.id) }
                            Link("Keep as it was", c.txt1) { controller.keepAsItWas(r.id) }
                        }
                    }
                    if (open == r.id) RunForm(r, controller, phoneReady, onSettings, onStarted)
                }
            }
        }
    }
    deleting?.let { r ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this routine?") },
            text = { Text("“${r.name}” will be removed from this phone. This can't be undone.") },
            confirmButton = { TextButton({ controller.delete(r.id); deleting = null }) { Text("Delete", color = c.pink) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Keep") } },
        )
    }
}

@Composable
private fun Result(report: TaskReport?) {
    val c = LocalAppColors.current
    val (word, color) = when (report?.state) {
        null -> "Running…" to c.accent
        TaskState.DONE -> "Done" to c.green
        TaskState.HANDED_BACK -> "Over to you" to c.amber
        TaskState.STOPPED -> "Stopped" to c.txt1
        else -> "Couldn't finish" to c.amber
    }
    Text(word, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    if (report != null) Text(report.message, color = c.txt0, fontSize = 14.sp, lineHeight = 20.sp)
}

private val VALUES = mapSaver<Map<String, String>>({ it }, { m -> m.mapValues { it.value as String } })

@Composable
private fun RunForm(r: Routine, controller: RoutineController, phoneReady: Boolean, onSettings: () -> Unit, onStarted: () -> Unit) {
    val c = LocalAppColors.current
    // Kept when the phone is turned.
    var values by rememberSaveable(r.id, stateSaver = VALUES) { mutableStateOf(emptyMap()) }
    var problem by remember(r.id) { mutableStateOf<String?>(null) }
    r.steps.forEachIndexed { i, s -> Text("${i + 1}. ${s.inWords(r.parts)}", color = c.txt1, fontSize = 14.sp, lineHeight = 20.sp) }
    r.parts.forEach { p ->
        OutlinedTextField(
            values[p.name].orEmpty(), { values = values + (p.name to it); problem = null }, Modifier.fillMaxWidth(), maxLines = 5,
            label = { Text(p.name) }, placeholder = { Text("Recorded: ${p.example.take(60)}", color = c.txt2) },
        )
    }
    problem?.let { Text(it, color = c.amber, fontSize = 13.sp) }
    if (phoneReady) Button("Start", Modifier.fillMaxWidth(), enabled = r.parts.all { !values[it.name].isNullOrBlank() }) {
        problem = controller.run(r, values)
        if (problem == null) onStarted()
    } else Button("Turn on screen access", Modifier.fillMaxWidth(), onSettings)
}

@Composable
fun ReviewScreen(controller: RoutineController, draft: Draft) {
    val c = LocalAppColors.current
    var name by rememberSaveable { mutableStateOf("") }
    var marking by rememberSaveable { mutableStateOf<String?>(null) }
    var leaving by remember { mutableStateOf(false) }
    Page("Check the steps", onBack = { if (draft.items.isEmpty()) controller.discard() else leaving = true }) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(
                    if (draft.items.isEmpty()) "Nothing was recorded." else "Remove what doesn't belong, and mark what changes each time, such as a name or a message.",
                    color = c.txt1, fontSize = 14.sp, lineHeight = 20.sp,
                )
            }
            if (draft.leftOutSecret) item { Text("A password or code was left out. You will have to enter it yourself.", color = c.amber, fontSize = 13.sp) }
            if (draft.leftOutPayment) item { Text("Payment steps were left out.", color = c.amber, fontSize = 13.sp) }
            itemsIndexed(draft.items) { i, item -> Step(i, item, draft, controller) { marking = it } }
        }
        if (draft.items.isNotEmpty()) {
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().padding(top = 10.dp), singleLine = true, label = { Text("Name this routine") })
            if (!draft.canSave) Text("Choose what was tapped at the unclear step, or remove it.", color = c.amber, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            Button("Save routine", Modifier.fillMaxWidth().padding(vertical = 10.dp), enabled = draft.canSave && name.isNotBlank()) { controller.save(name) }
        }
    }
    marking?.let { example -> NamePart(example, suggestion = if (draft.items.any { it.step.action == "type" && it.step.text == example }) "text" else "name", { controller.mark(example, it) }) { marking = null } }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text("Discard this recording?") },
        text = { Text("It has not been saved.") },
        confirmButton = { TextButton({ leaving = false; controller.discard() }) { Text("Discard", color = c.pink) } },
        dismissButton = { TextButton({ leaving = false }) { Text("Keep checking") } },
    )
}

@Composable
private fun Step(index: Int, item: RecordedItem, draft: Draft, controller: RoutineController, onMark: (String) -> Unit) {
    val c = LocalAppColors.current
    var choosing by remember(item) { mutableStateOf(false) }
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${index + 1}. " + if (item.unclear) "You tapped something I couldn't identify" else item.step.inWords(draft.parts), color = if (item.unclear) c.amber else c.txt0, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.weight(1f))
            IconButton({ controller.remove(index) }) { Icon(Icons.Default.Close, "Remove step ${index + 1}", tint = c.txt2) }
        }
        if (item.unclear) {
            if (item.options.isEmpty()) Text("Nothing on that screen had a name. Remove this step to continue.", color = c.txt1, fontSize = 13.sp)
            else if (!choosing) Link("What did you tap here?") { choosing = true }
            else Column {
                Text("If it isn't listed, the app keeps it hidden from Tapprentice, so remove this step and do it yourself.", color = c.txt1, fontSize = 13.sp)
                item.options.forEach { o -> Link(o.inWords()) { controller.identify(index, o) } }
            }
            return@Card
        }
        val value = item.step.changeable()
        val part = draft.parts.firstOrNull { it.example == value }
        if (part != null) Link("Changes each time: ${part.name}. Undo") { controller.unmark(value) }
        else if (value.isNotBlank()) Link("Changes each time", if (item.step.action == "type") c.accent else c.txt1) { onMark(value) }
    }
}

@Composable
private fun NamePart(example: String, suggestion: String, onName: (String) -> Boolean, onClose: () -> Unit) {
    val c = LocalAppColors.current
    var name by remember { mutableStateOf(suggestion) }
    var refused by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("What is this?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("“${if (example.length > 120) example.take(119) + "…" else example}” will be asked for each time.")
                OutlinedTextField(name, { name = it; refused = false }, singleLine = true, label = { Text("Name, such as contact or message") })
                if (refused) Text("Use a name that isn't taken.", color = c.amber, fontSize = 13.sp)
            }
        },
        confirmButton = { TextButton({ if (onName(name)) onClose() else refused = true }) { Text("OK") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@Composable
private fun Page(title: String, onBack: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val c = LocalAppColors.current
    Box(Modifier.fillMaxSize().background(c.bg).safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = c.txt1) }
                Text(title, color = c.txt0, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val c = LocalAppColors.current
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(c.surf1).border(1.dp, c.border2, shape).then(modifier).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun Link(text: String, color: Color = LocalAppColors.current.accent, onClick: () -> Unit) =
    Text(text, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 8.dp))

@Composable
private fun Button(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Button(text, modifier, true, onClick)

@Composable
private fun Button(text: String, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Box(modifier.clip(RoundedCornerShape(24.dp)).background(if (enabled) c.accent else c.surf3).clickable(enabled, onClick = onClick).padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
        Text(text, color = if (enabled) c.surf0 else c.txt2, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

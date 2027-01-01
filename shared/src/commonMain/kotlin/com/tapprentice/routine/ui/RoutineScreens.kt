package com.tapprentice.routine.ui

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import com.tapprentice.chat.TaskReport
import com.tapprentice.chat.TaskState
import com.tapprentice.routine.Draft
import com.tapprentice.routine.RecordedItem
import com.tapprentice.routine.Routine
import com.tapprentice.routine.RoutineController
import com.tapprentice.routine.changeable
import com.tapprentice.routine.inWords
import com.tapprentice.ui.AppButton
import com.tapprentice.ui.AppCard
import com.tapprentice.ui.AppField
import com.tapprentice.ui.Careful
import com.tapprentice.ui.IconAction
import com.tapprentice.ui.Mood
import com.tapprentice.ui.PanelShape
import com.tapprentice.ui.Status
import com.tapprentice.ui.StepMark
import com.tapprentice.ui.Steps
import com.tapprentice.ui.TextAction
import com.tapprentice.ui.Tone
import com.tapprentice.ui.theme.LocalAppColors
import com.tapprentice.ui.theme.LocalAppType
import com.tapprentice.ui.theme.Workwear

@Composable
fun RoutinesScreen(
    controller: RoutineController, phoneReady: Boolean, problem: String?, onRecord: () -> Unit, onSettings: () -> Unit, onBack: () -> Unit, onStarted: () -> Unit,
    /** How many plans each routine has, by id. */
    planned: Map<Long, Int>, onPlanned: () -> Unit, onPlan: (Routine) -> Unit,
) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    val routines by controller.routines.collectAsState()
    val runs by controller.runs.collectAsState()
    val better by controller.better.collectAsState()
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleting by remember { mutableStateOf<Routine?>(null) }
    Page("Routines", onBack) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Column(Modifier.fillMaxWidth().clip(PanelShape).background(Workwear).padding(20.dp), Arrangement.spacedBy(12.dp)) {
                    Text("Show me once", color = Color.White, style = t.title)
                    Text(
                        "Do a task yourself and I'll note each tap and what you type. A red bar at the top lets you pause or finish. You check the steps before anything is saved.",
                        color = Color.White, style = t.body,
                    )
                    if (!phoneReady) Text("This needs screen access, which you can turn on in Settings.", color = Color.White, style = t.body)
                    if (phoneReady) AppButton("Start recording", Modifier.fillMaxWidth(), Tone.CHALK, onClick = onRecord)
                    else AppButton("Open Settings", Modifier.fillMaxWidth(), Tone.CHALK, onClick = onSettings)
                }
            }
            if (problem != null) item { Careful(problem) }
            if (planned.isNotEmpty()) item { AppButton("Planned", Modifier.fillMaxWidth(), Tone.QUIET, onClick = onPlanned) }
            item { Text("Recordings stay on this phone. Passwords, codes and payments are left out.", color = c.inkSoft, style = t.small) }
            items(routines, key = { it.id }) { r ->
                AppCard {
                    Row(Modifier.clickable { open = if (open == r.id) null else r.id }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.name, color = c.ink, style = t.cardTitle)
                            Text("${r.steps.size} ${if (r.steps.size == 1) "step" else "steps"}" + if (r.parts.isEmpty()) "" else ", asks for ${r.parts.joinToString { it.name }}", color = c.inkSoft, style = t.small)
                        }
                        IconAction(Icons.Rounded.DeleteOutline, "Delete ${r.name}", tint = c.inkSoft) { deleting = r }
                    }
                    if (r.id in runs) Result(runs[r.id])
                    if (r.id in better) {
                        Text("Gemini found another way for a step. Use it from now on?", color = c.ink, style = t.body)
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            TextAction("Remember this way") { controller.rememberBetter(r.id) }
                            TextAction("Keep as it was", color = c.inkSoft) { controller.keepAsItWas(r.id) }
                        }
                    }
                    if (open == r.id) {
                        RunForm(r, controller, phoneReady, onSettings, onStarted)
                        AppButton("Run at a set time", Modifier.fillMaxWidth(), Tone.QUIET) { onPlan(r) }
                    }
                }
            }
        }
    }
    deleting?.let { r ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this routine?") },
            text = { Text("“${r.name}” will be removed from this phone" + (planned[r.id]?.let { ", with its $it ${if (it == 1) "plan" else "plans"}" } ?: "") + ". This can't be undone.") },
            confirmButton = { TextButton({ controller.delete(r.id); deleting = null }) { Text("Delete", color = c.stop) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Keep") } },
        )
    }
}

@Composable
private fun Result(report: TaskReport?) {
    when (report?.state) {
        null -> Status("Running…", Mood.WORKING)
        TaskState.DONE -> Status("Done", Mood.DONE)
        TaskState.HANDED_BACK -> Status("Over to you", Mood.CAREFUL)
        TaskState.STOPPED -> Status("Stopped", Mood.STOPPED)
        else -> Status("Couldn't finish", Mood.CAREFUL)
    }
    if (report != null) Text(report.message, color = LocalAppColors.current.ink, style = LocalAppType.current.body)
}

private val VALUES = mapSaver<Map<String, String>>({ it }, { m -> m.mapValues { it.value as String } })

@Composable
private fun RunForm(r: Routine, controller: RoutineController, phoneReady: Boolean, onSettings: () -> Unit, onStarted: () -> Unit) {
    // Kept when the phone is turned.
    var values by rememberSaveable(r.id, stateSaver = VALUES) { mutableStateOf(emptyMap()) }
    var problem by remember(r.id) { mutableStateOf<String?>(null) }
    Steps(r.steps.map { it.inWords(r.parts) }) { StepMark.NEXT }
    r.parts.forEach { p ->
        AppField(p.name, values[p.name].orEmpty(), { values = values + (p.name to it); problem = null }, placeholder = "Recorded: ${p.example.take(60)}")
    }
    if (r.sends) Text("Start also sends it. I ask again only if something on the screen is different.", color = LocalAppColors.current.inkSoft, style = LocalAppType.current.small)
    problem?.let { Careful(it) }
    if (phoneReady) AppButton("Start", Modifier.fillMaxWidth(), enabled = r.parts.all { !values[it.name].isNullOrBlank() }) {
        problem = controller.run(r, values)
        if (problem == null) onStarted()
    } else AppButton("Turn on screen access", Modifier.fillMaxWidth(), onClick = onSettings)
}

@Composable
fun ReviewScreen(controller: RoutineController, draft: Draft) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    var name by rememberSaveable { mutableStateOf("") }
    var marking by rememberSaveable { mutableStateOf<String?>(null) }
    var leaving by remember { mutableStateOf(false) }
    Page("Check the steps", onBack = { if (draft.items.isEmpty()) controller.discard() else leaving = true }) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text(
                    if (draft.items.isEmpty()) "Nothing was recorded." else "Remove what doesn't belong, and mark what changes each time, such as a name or a message.",
                    color = c.inkSoft, style = t.body,
                )
            }
            if (draft.leftOutSecret) item { Careful("A password or code was left out. You will have to enter it yourself.") }
            if (draft.leftOutPayment) item { Careful("Payment steps were left out.") }
            itemsIndexed(draft.items) { i, item -> Step(i, item, draft, controller) { marking = it } }
        }
        if (draft.items.isNotEmpty()) {
            AppField("Name this routine", name, { name = it }, Modifier.padding(top = 10.dp), singleLine = true)
            if (!draft.canSave) Text("Choose what was tapped at the unclear step, or remove it.", color = c.careful, style = t.small, modifier = Modifier.padding(top = 6.dp))
            AppButton("Save routine", Modifier.fillMaxWidth().padding(vertical = 10.dp), enabled = draft.canSave && name.isNotBlank()) { controller.save(name) }
        }
    }
    marking?.let { example -> NamePart(example, suggestion = if (draft.items.any { it.step.action == "type" && it.step.text == example }) "text" else "name", { controller.mark(example, it) }) { marking = null } }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text("Discard this recording?") },
        text = { Text("It has not been saved.") },
        confirmButton = { TextButton({ leaving = false; controller.discard() }) { Text("Discard", color = c.stop) } },
        dismissButton = { TextButton({ leaving = false }) { Text("Keep checking") } },
    )
}

@Composable
private fun Step(index: Int, item: RecordedItem, draft: Draft, controller: RoutineController, onMark: (String) -> Unit) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    var choosing by remember(item) { mutableStateOf(false) }
    AppCard {
        if (item.unclear) Status("Unclear", Mood.CAREFUL)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${index + 1}. " + if (item.unclear) "You tapped something I couldn't identify" else item.step.inWords(draft.parts), color = c.ink, style = t.body, modifier = Modifier.weight(1f))
            IconAction(Icons.Rounded.Close, "Remove step ${index + 1}", tint = c.inkSoft) { controller.remove(index) }
        }
        if (item.unclear) {
            if (item.options.isEmpty()) Text("Nothing on that screen had a name. Remove this step to continue.", color = c.inkSoft, style = t.small)
            else if (!choosing) TextAction("What did you tap here?") { choosing = true }
            else Column {
                Text("If it isn't listed, the app keeps it hidden from me, so remove this step and do it yourself.", color = c.inkSoft, style = t.small)
                item.options.forEach { o -> TextAction(o.inWords()) { controller.identify(index, o) } }
            }
            return@AppCard
        }
        val value = item.step.changeable()
        val part = draft.parts.firstOrNull { it.example == value }
        if (part != null) TextAction("Changes each time: ${part.name}. Undo") { controller.unmark(value) }
        else if (value.isNotBlank()) TextAction("Changes each time", color = if (item.step.action == "type") c.action else c.inkSoft) { onMark(value) }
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
                AppField("Name, such as contact or message", name, { name = it; refused = false }, singleLine = true)
                if (refused) Text("Use a name that isn't taken.", color = c.careful, style = LocalAppType.current.small)
            }
        },
        confirmButton = { TextButton({ if (onName(name)) onClose() else refused = true }) { Text("OK") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@Composable
private fun Page(title: String, onBack: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val c = LocalAppColors.current
    Box(Modifier.fillMaxSize().background(c.page).safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconAction(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = onBack)
                Text(title, color = c.ink, style = LocalAppType.current.title)
            }
            content()
        }
    }
}

package com.tapprentice.plan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tapprentice.agent.nowMillis
import com.tapprentice.chat.TaskState
import com.tapprentice.data.PlanJson
import com.tapprentice.plan.Ends
import com.tapprentice.plan.Every
import com.tapprentice.plan.Plan
import com.tapprentice.plan.PlanController
import com.tapprentice.plan.Timing
import com.tapprentice.plan.WhenLocked
import com.tapprentice.plan.inWords
import com.tapprentice.plan.momentInWords
import com.tapprentice.plan.withWeekday
import com.tapprentice.routine.Routine
import com.tapprentice.ui.AppButton
import com.tapprentice.ui.AppCard
import com.tapprentice.ui.AppField
import com.tapprentice.ui.Careful
import com.tapprentice.ui.ControlShape
import com.tapprentice.ui.IconAction
import com.tapprentice.ui.Mood
import com.tapprentice.ui.Status
import com.tapprentice.ui.theme.LocalAppColors
import com.tapprentice.ui.theme.LocalAppType
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@Composable
fun PlannedScreen(controller: PlanController, routines: List<Routine>, is24h: Boolean, onOpen: (Plan) -> Unit, onBack: () -> Unit) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    val plans by controller.plans.collectAsState()
    var deleting by remember { mutableStateOf<Plan?>(null) }
    val zone = TimeZone.currentSystemDefault()
    fun name(p: Plan) = routines.firstOrNull { it.id == p.routineId }?.name.orEmpty()
    val next = plans.mapNotNull { p -> controller.nextRun(p)?.let { p to it } }.minByOrNull { it.second }
    PlanPage("Planned", onBack) {
        if (plans.isEmpty()) Text("Nothing is planned. Open a routine and press “Run at a set time”.", color = c.inkSoft, style = t.body)
        next?.let { (p, at) ->
            Column(Modifier.fillMaxWidth().clip(com.tapprentice.ui.CardShape).background(c.tint).padding(18.dp), Arrangement.spacedBy(4.dp)) {
                Text("Next", color = c.inkSoft, style = t.small)
                Text(name(p), color = c.ink, style = t.title)
                Text(momentInWords(at, nowMillis(), zone, is24h).replaceFirstChar(Char::uppercase), color = c.ink, style = t.body)
            }
        }
        plans.forEach { p ->
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "Change") { onOpen(p) }, Arrangement.spacedBy(2.dp)) {
                        Text(name(p), color = c.ink, style = t.cardTitle)
                        Text(p.timing.inWords(is24h), color = c.inkSoft, style = t.small)
                    }
                    Switch(p.on, { controller.switch(p, it) }, Modifier.semantics { contentDescription = name(p) })
                    IconAction(Icons.Rounded.DeleteOutline, "Delete the plan for ${name(p)}", tint = c.inkSoft) { deleting = p }
                }
                val last = p.last
                when {
                    last == null -> if (p.on && controller.nextRun(p) == null) Status("Nothing left to run", Mood.STOPPED)
                    last.state == TaskState.RUNNING -> Status("Running…", Mood.WORKING)
                    last.state == TaskState.DONE -> Status("Ran ${momentInWords(last.at, nowMillis(), zone, is24h)}", Mood.DONE)
                    last.state == TaskState.CANCELLED || last.state == TaskState.STOPPED -> Status("${last.message} (${momentInWords(last.due, nowMillis(), zone, is24h)})", Mood.STOPPED)
                    else -> {
                        Status("Not done ${momentInWords(last.due, nowMillis(), zone, is24h)}", Mood.CAREFUL)
                        Text(last.message, color = c.ink, style = t.small)
                    }
                }
            }
        }
    }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null }, title = { Text("Delete this plan?") }, text = { Text("“${name(p)}” will no longer run by itself. The routine stays.") },
            confirmButton = { TextButton({ controller.delete(p); deleting = null }) { Text("Delete", color = c.stop) } }, dismissButton = { TextButton({ deleting = null }) { Text("Keep") } },
        )
    }
}

private enum class Repeat(val words: String) { NONE("Does not repeat"), DAY("Every day"), WEEK("Every week"), MONTH("Every month"), CUSTOM("Custom") }
private enum class EndKind(val words: String) { NEVER("Never"), ON("On a date"), AFTER("After a number of times") }

private fun saver(of: Plan) = Saver<Plan, String>({ PlanJson.encode(it) }, { s -> PlanJson.decode(s).let { (v, t, l) -> of.copy(values = v, timing = t, whenLocked = l) } })

@OptIn(ExperimentalTime::class)
private fun fresh(routine: Routine): Plan {
    val now = Instant.fromEpochMilliseconds(nowMillis()).toLocalDateTime(TimeZone.currentSystemDefault())
    val date = if (now.hour == 23) now.date.plus(1, DateTimeUnit.DAY) else now.date
    return Plan(routineId = routine.id, values = emptyMap(), timing = Timing(LocalTime((now.hour + 1) % 24, 0), date), handled = 0)
}

/** [alarmProblem] says why the alarm can't fill the lock screen, if so. [beforeSave] asks for what the alarm needs. */
@Composable
fun PlanEditor(controller: PlanController, routine: Routine, existing: Plan?, is24h: Boolean, alarmProblem: String?, onFixAlarm: () -> Unit, beforeSave: () -> Unit, onDone: () -> Unit) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    val scope = rememberCoroutineScope()
    val first = remember { existing ?: fresh(routine) }
    var plan by rememberSaveable(stateSaver = saver(first)) { mutableStateOf(first) }
    var repeat by rememberSaveable { mutableStateOf(first.timing.let { x -> if (x.every == null) Repeat.NONE else if (x.interval > 1) Repeat.CUSTOM else Repeat.valueOf(x.every.name) }) }
    var every by rememberSaveable { mutableStateOf(first.timing.interval.coerceAtLeast(2).toString()) }
    var ending by rememberSaveable { mutableStateOf(first.timing.ends.let { if (it.on != null) EndKind.ON else if (it.after != null) EndKind.AFTER else EndKind.NEVER }) }
    var times by rememberSaveable { mutableStateOf((first.timing.ends.after ?: 10).toString()) }
    var picking by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val timing = plan.timing
    fun set(new: Timing) { plan = plan.copy(timing = new); problem = null }

    PlanPage(routine.name, onDone) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Run at", color = c.ink, style = t.small.copy(fontWeight = FontWeight.SemiBold))
            Box(Modifier.fillMaxWidth().clip(com.tapprentice.ui.CardShape).background(c.card).border(1.dp, c.inkSoft, com.tapprentice.ui.CardShape).clickable(role = Role.Button, onClickLabel = "Change the time") { picking = "time" }.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Text(timing.time.inWords(is24h), color = c.ink, style = t.welcome)
            }
        }
        Press("Starting", timing.start.withWeekday()) { picking = "start" }
        Choice("Repeat", Repeat.entries, repeat, { it.words }) { r ->
            repeat = r
            set(when (r) {
                Repeat.NONE -> timing.copy(every = null, interval = 1)
                Repeat.CUSTOM -> timing.copy(every = timing.every ?: Every.WEEK, interval = every.toIntOrNull() ?: 2)
                else -> timing.copy(every = Every.valueOf(r.name), interval = 1)
            })
        }
        if (repeat == Repeat.CUSTOM) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppField("Every", every, { s -> every = s.filter(Char::isDigit).take(2); every.toIntOrNull()?.takeIf { it > 0 }?.let { set(timing.copy(interval = it)) } }, Modifier.weight(1f), singleLine = true, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number))
            Box(Modifier.weight(1f)) { Choice("Unit", Every.entries, timing.every ?: Every.WEEK, { it.name.lowercase() + "s" }) { set(timing.copy(every = it)) } }
        }
        if (timing.every == Every.WEEK) Days(timing.days.ifEmpty { setOf(timing.start.dayOfWeek) }) { set(timing.copy(days = it)) }
        if (timing.every != null) {
            Choice("Ends", EndKind.entries, ending, { it.words }) { k ->
                ending = k
                set(timing.copy(ends = when (k) { EndKind.NEVER -> Ends(); EndKind.ON -> Ends(on = timing.start.plus(1, DateTimeUnit.MONTH)); EndKind.AFTER -> Ends(after = times.toIntOrNull() ?: 10) }))
            }
            if (ending == EndKind.ON) Press("Last day", timing.ends.on?.withWeekday().orEmpty()) { picking = "end" }
            if (ending == EndKind.AFTER) AppField("Number of times", times, { s -> times = s.filter(Char::isDigit).take(3); times.toIntOrNull()?.takeIf { it > 0 }?.let { set(timing.copy(ends = Ends(after = it))) } }, singleLine = true, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        routine.parts.forEach { p -> AppField(p.name, plan.values[p.name].orEmpty(), { plan = plan.copy(values = plan.values + (p.name to it)); problem = null }, placeholder = "Recorded: ${p.example.take(60)}") }
        Choice("If the phone is locked", WhenLocked.entries, plan.whenLocked, { when (it) { WhenLocked.ALARM -> "Ring an alarm"; WhenLocked.QUIET -> "Show a quiet notification"; WhenLocked.SKIP -> "Skip it" } }) { plan = plan.copy(whenLocked = it) }
        if (plan.whenLocked == WhenLocked.ALARM && alarmProblem != null) Careful(alarmProblem, action = "Fix", onAction = onFixAlarm)
        if (routine.sends) {
            Text("Saving this agrees to sending it each time. I ask only if something on the screen is different.", color = c.ink, style = t.small)
            if (routine.steps.any { it.app.startsWith("com.whatsapp") }) Careful("WhatsApp doesn't allow messages that send themselves, and can ban your number for it.")
        }
        Text(timing.inWords(is24h) + ".", color = c.ink, style = t.body)
        problem?.let { Careful(it) }
        val complete = routine.parts.all { !plan.values[it.name].isNullOrBlank() } && (repeat != Repeat.CUSTOM || (every.toIntOrNull() ?: 0) > 0) && (ending != EndKind.AFTER || timing.every == null || (times.toIntOrNull() ?: 0) > 0)
        AppButton("Save", Modifier.fillMaxWidth(), enabled = complete) {
            beforeSave()
            // What no longer applies is not kept, so the plan is what the sentence above says.
            val clean = if (timing.every == null) timing.copy(days = emptySet(), ends = Ends()) else if (timing.every != Every.WEEK) timing.copy(days = emptySet()) else timing.copy(days = timing.days.ifEmpty { setOf(timing.start.dayOfWeek) })
            scope.launch { problem = controller.save(plan.copy(timing = clean, values = plan.values.mapValues { it.value.trim() })); if (problem == null) onDone() }
        }
    }
    when (picking) {
        "time" -> PickTime(timing.time, is24h, { picking = null }) { set(timing.copy(time = it)) }
        "start" -> PickDate(timing.start, { picking = null }) { d ->
            // The weekday follows the date, unless more days were picked.
            set(timing.copy(start = d, days = if (timing.days.size <= 1) emptySet() else timing.days))
        }
        "end" -> PickDate(timing.ends.on ?: timing.start, { picking = null }) { set(timing.copy(ends = Ends(on = it))) }
    }
}

@Composable
private fun Days(on: Set<DayOfWeek>, onChange: (Set<DayOfWeek>) -> Unit) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("On", color = c.ink, style = t.small.copy(fontWeight = FontWeight.SemiBold))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DayOfWeek.entries.forEach { d ->
                val picked = d in on
                val name = d.name.lowercase().replaceFirstChar(Char::uppercase)
                Box(
                    Modifier.weight(1f).clip(ControlShape).background(if (picked) c.action else c.sunken).clickable(role = Role.Checkbox) { (if (picked) on - d else on + d).takeIf { it.isNotEmpty() }?.let(onChange) }
                        .heightIn(min = 48.dp).semantics { contentDescription = name; selected = picked },
                    contentAlignment = Alignment.Center,
                ) { Text(name.take(2), color = if (picked) c.onAction else c.ink, style = t.button, maxLines = 1, textAlign = TextAlign.Center) }
            }
        }
    }
}

/** Looks like a field, and opens something to pick from. */
@Composable
private fun Press(label: String, value: String, onClick: () -> Unit) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = c.ink, style = t.small.copy(fontWeight = FontWeight.SemiBold))
        Row(
            Modifier.fillMaxWidth().clip(ControlShape).background(c.card).border(1.dp, c.inkSoft, ControlShape).clickable(role = Role.Button, onClickLabel = "Change", onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(value, color = c.ink, style = t.body, modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.ExpandMore, null, tint = c.inkSoft)
        }
    }
}

@Composable
private fun <T> Choice(label: String, options: List<T>, value: T, words: (T) -> String, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Press(label, words(value)) { open = true }
        DropdownMenu(open, { open = false }, containerColor = LocalAppColors.current.card) {
            options.forEach { o -> DropdownMenuItem({ Text(words(o), style = LocalAppType.current.body) }, { open = false; onPick(o) }) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickTime(now: LocalTime, is24h: Boolean, onClose: () -> Unit, onPick: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(now.hour, now.minute, is24h)
    AlertDialog(
        onDismissRequest = onClose, text = { Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) { TimePicker(state) } },
        confirmButton = { TextButton({ onPick(LocalTime(state.hour, state.minute)); onClose() }) { Text("OK") } }, dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalTime::class)
@Composable
private fun PickDate(now: LocalDate, onClose: () -> Unit, onPick: (LocalDate) -> Unit) {
    // The picker counts in UTC whatever the phone's time zone is.
    val state = rememberDatePickerState(now.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds())
    DatePickerDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton({ state.selectedDateMillis?.let { onPick(Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date) }; onClose() }) { Text("OK") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    ) { DatePicker(state) }
}

@Composable
private fun PlanPage(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalAppColors.current
    Box(Modifier.fillMaxSize().background(c.page).safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconAction(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = onBack)
                Text(title, color = c.ink, style = LocalAppType.current.title)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp), Arrangement.spacedBy(16.dp), content = content)
        }
    }
}

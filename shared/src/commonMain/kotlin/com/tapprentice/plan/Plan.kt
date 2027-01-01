package com.tapprentice.plan

import com.tapprentice.chat.TaskState
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

enum class Every { DAY, WEEK, MONTH }

/** When to stop repeating. Every planned time counts, also one that was missed or skipped. */
data class Ends(val on: LocalDate? = null, val after: Int? = null)

/** What to do when the time comes and the phone is locked, since a locked phone can't be tapped. */
enum class WhenLocked { ALARM, QUIET, SKIP }

/** Like a calendar event: a first date, and whether and how it comes back. [every] is null for once. */
data class Timing(val time: LocalTime, val start: LocalDate, val every: Every? = null, val interval: Int = 1, val days: Set<DayOfWeek> = emptySet(), val ends: Ends = Ends())

/** How a planned time went. Kept for the latest only. */
data class PlanResult(val state: TaskState, val message: String, val due: Long, val at: Long)

data class Plan(
    val id: Long = 0, val routineId: Long, val values: Map<String, String>, val timing: Timing, val whenLocked: WhenLocked = WhenLocked.ALARM, val on: Boolean = true,
    /** Planned times up to this one are over, whatever came of them. Saved before the first tap, so nothing runs twice. */
    val handled: Long,
    val last: PlanResult? = null,
)

interface PlanStore {
    fun plans(): Flow<List<Plan>>
    suspend fun all(): List<Plan>
    suspend fun save(plan: Plan): Long
    suspend fun delete(id: Long)
}

/** Every planned date, in order. It does not end when the timing doesn't. */
internal fun Timing.dates(): Sequence<LocalDate> {
    val step = interval.coerceIn(1, 99)
    val all = when (every) {
        null -> sequenceOf(start)
        Every.DAY -> generateSequence(0) { it + step }.map { start.plus(it, DateTimeUnit.DAY) }
        Every.WEEK -> {
            val monday = start.minus(start.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
            val on = days.ifEmpty { setOf(start.dayOfWeek) }.map { it.isoDayNumber - 1 }.sorted()
            generateSequence(0) { it + step }.flatMap { week -> on.asSequence().map { monday.plus(week * 7 + it, DateTimeUnit.DAY) } }.dropWhile { it < start }
        }
        // Counted from the start each time, so the 31st comes back after a shorter month.
        Every.MONTH -> generateSequence(0) { it + step }.map { start.plus(it, DateTimeUnit.MONTH) }
    }
    val counted = ends.after?.let { all.take(it) } ?: all
    return ends.on?.let { last -> counted.takeWhile { it <= last } } ?: counted
}

/** A time the clocks skip moves on by as much as they did. One that comes twice counts the first time. */
@OptIn(ExperimentalTime::class)
internal fun Timing.at(date: LocalDate, zone: TimeZone): Long = LocalDateTime(date, time).toInstant(zone).toEpochMilliseconds()

/** The first planned time after [moment], or null when there is none left. */
fun Timing.next(moment: Long, zone: TimeZone): Long? = dates().map { at(it, zone) }.firstOrNull { it > moment }

/** The latest planned time after [from] and not after [now]. Earlier ones in between are not made up for. */
fun Timing.due(from: Long, now: Long, zone: TimeZone): Long? = dates().map { at(it, zone) }.dropWhile { it <= from }.takeWhile { it <= now }.lastOrNull()

// ── In words ────────────────────────────────────────────────────────────────

private val WEEKDAYS = DayOfWeek.entries.take(5).toSet()
private fun named(s: String) = s.lowercase().replaceFirstChar(Char::uppercase)
fun LocalDate.inWords(): String = "$day ${named(month.name)}"
fun LocalDate.withWeekday(): String = "${named(dayOfWeek.name)}, ${inWords()}"

fun LocalTime.inWords(is24h: Boolean): String {
    val m = minute.toString().padStart(2, '0')
    return if (is24h) "${hour.toString().padStart(2, '0')}:$m" else "${(hour + 11) % 12 + 1}:$m ${if (hour < 12) "am" else "pm"}"
}

@OptIn(ExperimentalTime::class)
fun momentInWords(moment: Long, now: Long, zone: TimeZone, is24h: Boolean): String {
    val t = Instant.fromEpochMilliseconds(moment).toLocalDateTime(zone)
    val today = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone).date
    val day = when (t.date) {
        today -> "today"
        today.plus(1, DateTimeUnit.DAY) -> "tomorrow"
        today.minus(1, DateTimeUnit.DAY) -> "yesterday"
        else -> "on ${t.date.inWords()}"
    }
    return "$day at ${t.time.inWords(is24h)}"
}

fun Timing.inWords(is24h: Boolean): String {
    fun times(one: String, many: String) = if (interval == 1) "Every $one" else "Every $interval $many"
    val on = days.ifEmpty { setOf(start.dayOfWeek) }
    val base = when (every) {
        null -> "Once, ${start.inWords()}"
        Every.DAY -> times("day", "days")
        Every.WEEK -> if (on.size == 7 && interval == 1) "Every day" else times("week", "weeks") + " on " + (if (on == WEEKDAYS) "Monday to Friday" else listed(on.sortedBy { it.isoDayNumber }.map { named(it.name) }))
        Every.MONTH -> times("month", "months") + " on the ${ordinal(start.day)}" + if (start.day > 28) ", or the last day" else ""
    }
    val end = if (every == null) "" else ends.on?.let { ", until ${it.inWords()}${if (it.year != start.year) " ${it.year}" else ""}" } ?: ends.after?.let { if (it == 1) ", 1 time" else ", $it times" } ?: ""
    return "$base at ${time.inWords(is24h)}$end"
}

private fun listed(names: List<String>) = if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()
private fun ordinal(n: Int) = "$n" + when { n in 11..13 -> "th"; n % 10 == 1 -> "st"; n % 10 == 2 -> "nd"; n % 10 == 3 -> "rd"; else -> "th" }

package com.tapprentice.routine

import com.tapprentice.agent.SavedStep
import com.tapprentice.agent.SendApproval
import kotlinx.coroutines.flow.Flow

/** Something that changes each time. [example] is what it was when recorded. */
data class Part(val name: String, val example: String)

data class Routine(val id: Long = 0, val name: String, val steps: List<SavedStep>, val parts: List<Part>, val updatedAt: Long = 0) {

    /** The steps with [values], by part name, in place of what was recorded. */
    /** It can send something, which pressing Start agrees to. */
    val sends: Boolean get() = steps.any(SendApproval::isSend)

    fun filled(values: Map<String, String>): List<SavedStep> = steps.map { s -> s.copy(text = fill(s.text, values), label = fill(s.label, values)) }

    /** The other way round: a step that was just done with [values], as it would have been recorded. */
    fun emptied(step: SavedStep, values: Map<String, String>): SavedStep {
        val used = parts.mapNotNull { p -> values[p.name]?.let { Part(p.example, it) } }
        fun back(s: String) = replaceParts(s, used) { it.name }
        return step.copy(text = back(step.text), label = back(step.label))
    }

    private fun fill(text: String, values: Map<String, String>) = replaceParts(text, parts) { values[it.name] ?: it.example }

    companion object {
        /** In one pass, longest first, so one value is never put inside another. */
        internal fun replaceParts(text: String, parts: List<Part>, with: (Part) -> String): String {
            val known = parts.filter { it.example.isNotBlank() }.sortedByDescending { it.example.length }
            if (known.isEmpty() || text.isEmpty()) return text
            return Regex(known.joinToString("|") { Regex.escape(it.example) }, RegexOption.IGNORE_CASE).replace(text) { m ->
                // "Ann" is not part of "Annual".
                val inside = text.getOrNull(m.range.first - 1).isWordLike(m.value.first()) || text.getOrNull(m.range.last + 1).isWordLike(m.value.last())
                if (inside) m.value else known.first { it.example.equals(m.value, ignoreCase = true) }.let(with)
            }
        }

        private fun Char?.isWordLike(edge: Char) = this != null && isLetterOrDigit() && edge.isLetterOrDigit()
    }
}

interface RoutineStore {
    fun routines(): Flow<List<Routine>>
    suspend fun save(routine: Routine): Long
    suspend fun deleteRoutine(id: Long)
}

/** What a step would change each time, if anything: the typed text, or the name on a list row without its details. */
fun SavedStep.changeable(): String = when (action) {
    "type" -> text
    "tap", "long_press" -> mainLabel()
    else -> ""
}

/** List rows carry details after the name: "Rahul · See you · 10:32". */
fun SavedStep.mainLabel(): String = label.substringBefore(" · ")

/** The step in plain words. [parts] are shown by name instead of by their recorded value. */
fun SavedStep.inWords(parts: List<Part> = emptyList()): String {
    fun show(s: String) = Routine.replaceParts(s, parts) { "[${it.name}]" }
    val name = show(mainLabel())
    return when (action) {
        "open_app" -> "Open $text"
        "open_settings" -> "Open $text settings"
        "tap" -> "Tap “$name”"
        "double_tap" -> if (name.isEmpty()) "Double-tap the screen" else "Double-tap “$name”"
        "long_press" -> "Press and hold “$name”"
        "set" -> "Turn $state “$name”"
        "type" -> "Type “${show(text)}” in “$name”" + if (submit) " and press Enter" else ""
        "clear" -> "Clear “$name”"
        "set_slider" -> "Set “$name” to $text%"
        "scroll", "swipe" -> "${action.replaceFirstChar { it.uppercase() }} $text"
        "scroll_to_end" -> if (text == "up") "Scroll to the top" else "Scroll to the bottom"
        "zoom" -> "Zoom $text"
        "refresh" -> "Pull down to refresh"
        "press_enter" -> "Press Enter"
        "back" -> "Go back"
        "home" -> "Go to the home screen"
        "phone" -> text.replace('_', ' ').replaceFirstChar { it.uppercase() }
        "set_timer" -> "Set a timer for $text seconds"
        "add_event" -> "Draft a calendar event: ${show(text.split('\n').getOrElse(2) { "" })}"
        else -> "Something I couldn't identify"
    }
}

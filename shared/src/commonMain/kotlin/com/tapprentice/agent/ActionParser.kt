package com.tapprentice.agent

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

sealed interface ParsedStep {
    data class Ok(val action: AgentAction, val why: String) : ParsedStep
    data class Invalid(val problem: String) : ParsedStep
}

/**
 * Reads the model's reply. The prompt asks for one-line commands because they take about four tokens
 * where JSON takes fifteen. JSON is still accepted, since GUI models tend to answer with it.
 */
object ActionParser {
    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json { isLenient = true; allowTrailingComma = true }

    fun parse(raw: String, guide: Boolean = false, screen: ScreenSnapshot? = null): ParsedStep {
        val text = afterPlan(raw)
        val body = firstJsonObject(text)
        if (body == null || VERB.containsMatchIn(text)) return command(text, guide, screen)
        val obj = try {
            json.parseToJsonElement(body) as JsonObject
        } catch (_: Exception) {
            return ParsedStep.Invalid("reply was not valid JSON")
        }
        val name = obj.str("a", "action")?.lowercase()?.replace('-', '_')
            ?: return ParsedStep.Invalid("missing \"a\"")
        val action = build(name, obj) ?: return ParsedStep.Invalid("\"$name\" is unknown or missing a value")
        return ParsedStep.Ok(action, ScreenSerializer.clean(obj.str("why", "reason", "description").orEmpty(), 100))
    }

    /** Drops the model's planning line. It helps the model choose, but only the command is acted on. */
    private fun afterPlan(raw: String): String {
        val lines = raw.lines()
        val at = lines.indexOfFirst { DO.containsMatchIn(it) }
        if (at >= 0) return (listOf(lines[at].replace(DO, "")) + lines.drop(at + 1)).joinToString("\n")
        return lines.dropWhile { it.isBlank() || it.trimStart().startsWith("plan:", true) }.joinToString("\n")
    }

    private val DO = Regex("^[\\s`]*do:\\s*", RegexOption.IGNORE_CASE)

    private fun command(raw: String, guide: Boolean, screen: ScreenSnapshot?): ParsedStep {
        var line = raw.lineSequence().map { it.trim().trim('`').trim() }.firstOrNull { it.isNotEmpty() }
            ?: return ParsedStep.Invalid("reply was empty")
        var why = ""
        if (guide && '|' in line) {
            why = ScreenSerializer.clean(line.substringAfter('|'), 100)
            line = line.substringBefore('|').trim()
        }
        val verb = line.substringBefore(' ').lowercase().trimEnd(':', '.')
        val rest = line.substringAfter(' ', "").trim()
        fun id(reference: String): Int? =
            if (screen != null) screen.resolve(reference) else reference.trim('#', '[', ']').toIntOrNull()?.takeIf { it > 0 }
        fun field(make: (Int, String) -> AgentAction?): AgentAction? {
            val m = NUMBERED.matchEntire(rest) ?: return null
            return id(m.groupValues[1])?.let { make(it, m.groupValues[2].trim()) }
        }
        fun control(): Int? = id(rest) ?: NUMBERED.matchEntire(rest)?.let { id(it.groupValues[1]) }
        val action: AgentAction? = when (verb) {
            "tap", "click" -> control()?.let(AgentAction::Tap)
            "hold" -> control()?.let(AgentAction::LongPress)
            "type" -> field { id, t -> unquote(t).takeIf(String::isNotEmpty)?.let { AgentAction.Type(id, it, false) } }
            "enter" -> field { id, t -> unquote(t).takeIf(String::isNotEmpty)?.let { AgentAction.Type(id, it, true) } }
            "scroll" -> if (rest.lowercase() in setOf("top", "bottom")) AgentAction.ScrollToEnd(if (rest.equals("top", true)) ScrollDirection.UP else ScrollDirection.DOWN) else ScrollDirection.entries.firstOrNull { it.name.equals(rest.substringBefore(' '), true) }
                ?.let { AgentAction.Scroll(null, it) } ?: AgentAction.Scroll(null, ScrollDirection.DOWN)
            "swipe" -> direction(rest)?.let(AgentAction::Swipe)
            "double" -> if (rest.isEmpty()) AgentAction.DoubleTap(null) else control()?.let(AgentAction::DoubleTap)
            "zoom" -> when (rest.lowercase()) { "in" -> AgentAction.Zoom(true); "out" -> AgentAction.Zoom(false); else -> null }
            "refresh" -> AgentAction.Refresh
            "submit" -> AgentAction.PressEnter
            "clear" -> control()?.let(AgentAction::ClearText)
            "slide" -> field { id, t -> t.trimEnd('%').toIntOrNull()?.takeIf { it in 0..100 }?.let { AgentAction.SetSlider(id, it) } }
            "phone" -> PhoneKey.entries.firstOrNull { it.name.equals(rest.replace(' ', '_'), true) }?.let(AgentAction::Phone)
            "back" -> AgentAction.Back
            "home" -> AgentAction.Home
            "wait" -> AgentAction.Wait
            "open" -> unquote(rest).takeIf(String::isNotEmpty)?.let(AgentAction::OpenApp)
            "settings" -> AgentAction.OpenSettings(SettingsPanel.entries.firstOrNull { it.name.equals(rest, true) } ?: SettingsPanel.MAIN)
            "timer" -> rest.substringBefore(' ').toIntOrNull()?.takeIf { it in 1..86_400 }?.let(AgentAction::SetTimer)
            "event" -> EVENT.matchEntire(rest)?.destructured?.let { (start, end, title, place) ->
                AgentAction.AddEvent(title.trim(), start.ifEmpty { null }, end.ifEmpty { null }, place.trim().ifEmpty { null })
            }
            "point" -> rest.split(' ', ',').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 }?.let { (x, y) -> point(x, y) }
            "ask" -> rest.takeIf(String::isNotEmpty)?.let(AgentAction::Ask)
            "done" -> AgentAction.Done(rest.ifEmpty { "Done." })
            "fail" -> AgentAction.GiveUp(rest.ifEmpty { "I could not finish this." })
            else -> return ParsedStep.Invalid("\"${ScreenSerializer.clean(verb, 20)}\" is not a command")
        }
        return if (action == null) ParsedStep.Invalid(if (screen != null && verb in NEEDS_ITEM) "\"$verb\" needs an item number from SCREEN, like $verb #3" else "\"$verb\" needs a valid value") else ParsedStep.Ok(action, why)
    }

    /** A known command at the very start. Anything after it, braces included, is its text. */
    private val VERB = Regex("^[\\s`]*(tap|click|hold|type|enter|scroll|swipe|double|zoom|refresh|submit|clear|slide|phone|back|home|wait|open|settings|timer|event|point|ask|done|fail)\\b", RegexOption.IGNORE_CASE)
    private val NUMBERED = Regex("(#?\\[?\\d+\\]?)[:,]?(?:\\s+(.*))?")
    private val EVENT = Regex("(?:(\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d)\\s+)?(?:(\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d)\\s+)?([^@]+?)(?:\\s+@\\s*(.+))?")

    private val NEEDS_ITEM = setOf("tap", "click", "hold", "type", "enter", "clear", "slide")

    private fun direction(s: String) = ScrollDirection.entries.firstOrNull { it.name.equals(s.substringBefore(' '), true) }

    private fun unquote(s: String) = if (s.length >= 2 && s.first() == '"' && s.last() == '"') s.substring(1, s.length - 1) else s

    /** First balanced object in [text], or null while it is still incomplete. */
    fun firstJsonObject(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            when {
                escaped -> escaped = false
                inString && c == '\\' -> escaped = true
                c == '"' -> inString = !inString
                inString -> Unit
                c == '{' -> depth++
                c == '}' -> if (--depth == 0) return text.substring(start, i + 1)
            }
        }
        return null
    }

    private fun build(name: String, o: JsonObject): AgentAction? = when (name) {
        "open_app", "open", "launch" -> o.str("app", "name", "text")?.let(AgentAction::OpenApp)
        "settings", "open_settings" -> AgentAction.OpenSettings(
            o.str("panel", "name")?.let { p -> SettingsPanel.entries.firstOrNull { it.name.equals(p, true) } } ?: SettingsPanel.MAIN
        )
        "tap", "click", "press" -> {
            val id = o.id()
            val x = o.int("x")
            val y = o.int("y")
            when {
                id != null -> AgentAction.Tap(id)
                x != null && y != null -> point(x, y)
                else -> null
            }
        }
        "tap_xy", "tap_point" -> o.int("x")?.let { x -> o.int("y")?.let { y -> point(x, y) } }
        "long_press" -> o.id()?.let(AgentAction::LongPress)
        "type", "input", "enter_text" -> o.id()?.let { id ->
            o.str("text", "value")?.let { AgentAction.Type(id, it, o.str("enter", "submit").toBoolean()) }
        }
        "scroll", "swipe" -> AgentAction.Scroll(
            o.id(),
            o.str("dir", "direction")?.let { d -> ScrollDirection.entries.firstOrNull { it.name.equals(d, true) } } ?: ScrollDirection.DOWN
        )
        "back" -> AgentAction.Back
        "home" -> AgentAction.Home
        "wait" -> AgentAction.Wait
        "timer", "set_timer" -> o.int("seconds")?.takeIf { it in 1..86_400 }?.let(AgentAction::SetTimer)
        "event", "add_event" -> o.str("title")?.let { AgentAction.AddEvent(it, o.str("start"), o.str("end"), o.str("place", "location")) }
        "ask" -> o.str("text", "question")?.let(AgentAction::Ask)
        "done", "answer", "say" -> AgentAction.Done(o.str("text", "message", "answer") ?: "Done.")
        "fail", "give_up" -> AgentAction.GiveUp(o.str("text", "reason") ?: "I could not finish this.")
        else -> null
    }

    private fun point(x: Int, y: Int) = if (x in 0..1000 && y in 0..1000) AgentAction.TapPoint(x, y) else null

    private fun JsonObject.str(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { (this[it] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }

    private fun JsonObject.int(key: String): Int? = str(key)?.toDoubleOrNull()?.toInt()

    private fun JsonObject.id(): Int? = str("id", "element_id")?.trim('[', ']', ' ')?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
}

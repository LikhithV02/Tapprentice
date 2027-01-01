package com.tapprentice.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * One step that worked, kept so the task can be repeated. It says which control was used by what the
 * control is, never by where it was, so it still makes sense when the layout or the content changes.
 */
data class SavedStep(
    val action: String,
    /** The app it happened in, or the one it opened. */
    val app: String = "",
    val role: String = "",
    val label: String = "",
    val viewId: String = "",
    /** What was typed, or the detail of the action: a direction, a settings page, a number of seconds. */
    val text: String = "",
    /** Enter was pressed after typing. */
    val submit: Boolean = false,
    /** "on" or "off" for a switch that is set, not just tapped. */
    val state: String = "",
) {
    companion object {
        /** Null for actions that are not worth repeating, such as waiting. */
        fun of(action: AgentAction, screen: ScreenSnapshot, opened: String?): SavedStep? {
            val target = when (action) {
                is AgentAction.TapPoint -> screen.elementAt(action.x, action.y) ?: return null
                else -> action.targetId?.let(screen::element)
            }
            fun on(name: String, text: String = "", submit: Boolean = false) =
                SavedStep(name, screen.packageName, target?.role.orEmpty(), target?.label.orEmpty(), target?.viewId.orEmpty(), text, submit)
            return when (action) {
                is AgentAction.OpenApp -> SavedStep("open_app", app = opened.orEmpty(), text = action.name)
                is AgentAction.OpenSettings -> SavedStep("open_settings", text = action.panel.name.lowercase())
                is AgentAction.Tap, is AgentAction.TapPoint -> on("tap")
                is AgentAction.LongPress -> on("long_press")
                is AgentAction.DoubleTap -> on("double_tap")
                // Such a field is refused long before this. Its content must not be stored even if that ever changes.
                is AgentAction.Type -> if (target == null || target.isSecret) null else on("type", action.text, action.submit)
                is AgentAction.ClearText -> on("clear")
                is AgentAction.SetSlider -> on("set_slider", action.percent.toString())
                is AgentAction.Scroll -> on("scroll", action.direction.name.lowercase())
                is AgentAction.ScrollToEnd -> on("scroll_to_end", action.direction.name.lowercase())
                is AgentAction.Swipe -> on("swipe", action.direction.name.lowercase())
                is AgentAction.Zoom -> on("zoom", if (action.closer) "in" else "out")
                AgentAction.Refresh -> on("refresh")
                AgentAction.PressEnter -> on("press_enter")
                AgentAction.Back -> on("back")
                AgentAction.Home -> SavedStep("home")
                is AgentAction.Phone -> SavedStep("phone", text = action.key.name.lowercase())
                is AgentAction.SetTimer -> SavedStep("set_timer", text = action.seconds.toString())
                is AgentAction.AddEvent -> SavedStep("add_event", text = listOf(action.start, action.end, action.title, action.location).joinToString("\n") { it.orEmpty() })
                AgentAction.Wait, is AgentAction.Ask, is AgentAction.Done, is AgentAction.GiveUp -> null
            }
        }

        /** Empty details are left out. */
        fun encode(steps: List<SavedStep>): String = JsonArray(steps.map { s ->
            buildJsonObject {
                put("action", s.action)
                listOf("app" to s.app, "role" to s.role, "label" to s.label, "id" to s.viewId, "text" to s.text, "state" to s.state).forEach { (k, v) -> if (v.isNotEmpty()) put(k, v) }
                if (s.submit) put("submit", true)
            }
        }).toString()

        fun decode(json: String): List<SavedStep> = if (json.isEmpty()) emptyList() else Json.parseToJsonElement(json).jsonArray.map { e ->
            fun get(key: String) = (e.jsonObject[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
            SavedStep(get("action"), get("app"), get("role"), get("label"), get("id"), get("text"), get("submit") == "true", get("state"))
        }
    }
}

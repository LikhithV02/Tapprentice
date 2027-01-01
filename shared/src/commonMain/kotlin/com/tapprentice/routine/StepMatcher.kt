package com.tapprentice.routine

import com.tapprentice.agent.SavedStep
import com.tapprentice.agent.ScreenSnapshot
import com.tapprentice.agent.UiElement

/** Finds the control a step was about. It answers only when there is exactly one, because a wrong guess presses the wrong thing. */
object StepMatcher {

    fun find(step: SavedStep, screen: ScreenSnapshot): UiElement? = all(step, screen).singleOrNull()

    /** Everything that fits equally well. More than one means it can't be told which was meant. */
    fun all(step: SavedStep, screen: ScreenSnapshot): List<UiElement> {
        if (step.app.isNotEmpty() && step.app != screen.packageName) return emptyList()
        val name = key(step.mainLabel())
        val all = screen.elements.filter { !it.scrollable && !it.isSecret && suits(step, it) }
        // A field is often named only by its id, and what it says changes with what is in it.
        if (step.role == "field" && step.viewId.isNotEmpty()) all.filter { it.viewId == step.viewId }.singleOrNull()?.let { return listOf(it) }
        if (name.isEmpty()) return emptyList()

        val exact = all.filter { key(it.label) == key(step.label) }
        val named = all.filter { e -> key(e.label.substringBefore(SEPARATOR)) == name }
        // In some lists the name is not what comes first.
        val mentioned = all.filter { e -> e.label.split(SEPARATOR).any { key(it) == name } }
        for (found in listOf(exact, named, mentioned)) {
            if (found.isEmpty()) continue
            val same = found.filter { step.viewId.isNotEmpty() && it.viewId == step.viewId }.ifEmpty { found }
            // The text inside a button is the same thing as the button.
            return same.filter { it.id > 0 }.ifEmpty { same }
        }
        return emptyList()
    }

    /** A field stays a field and a switch a switch. Other controls may have been redrawn as something else. */
    private fun suits(step: SavedStep, e: UiElement): Boolean = when {
        step.action == "type" || step.action == "clear" -> e.editable
        step.action == "set" -> e.changesOption
        step.action == "set_slider" -> e.role == "slider"
        step.role == "field" -> e.editable
        // "Display" as the title of a page is not the "Display" that leads there.
        else -> !e.editable && (e.id > 0 || step.role == "text")
    }

    private fun key(s: String) = s.trim().lowercase().replace(SPACES, " ")
    private val SPACES = Regex("\\s+")
    private const val SEPARATOR = " · "
}

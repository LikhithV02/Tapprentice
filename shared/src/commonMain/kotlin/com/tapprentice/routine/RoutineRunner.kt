package com.tapprentice.routine

import com.tapprentice.agent.AgentAction
import com.tapprentice.agent.AgentLoop
import com.tapprentice.agent.AgentMode
import com.tapprentice.agent.AgentOutcome
import com.tapprentice.agent.AgentState
import com.tapprentice.agent.BrainPort
import com.tapprentice.agent.ConfirmationRequest
import com.tapprentice.agent.PhoneKey
import com.tapprentice.agent.SafetyPolicy
import com.tapprentice.agent.SavedStep
import com.tapprentice.agent.ScreenPort
import com.tapprentice.agent.SendApproval
import com.tapprentice.agent.ScreenSnapshot
import com.tapprentice.agent.ScrollDirection
import com.tapprentice.agent.SettingsPanel
import com.tapprentice.agent.StepRunner
import com.tapprentice.agent.TaskContext
import com.tapprentice.agent.UiElement
import com.tapprentice.agent.UserPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** [improved] is the routine with the way that was found this time, when a step had to be worked out. */
class RoutineOutcome(val outcome: AgentOutcome, val helped: List<Int>, val improved: Routine?)

/** Repeats a routine. Each step is looked for on the live screen, and the model is asked only when one can't be found. */
class RoutineRunner(
    private val screen: ScreenPort,
    private val brain: BrainPort,
    private val user: UserPort,
    private val policy: SafetyPolicy,
    private val now: () -> String = { "" },
    private val waitGap: Long = 400,
) {
    private val helped = mutableListOf<Int>()
    private lateinit var summary: String

    /** The panel says more before something is sent, because nobody has watched how this screen was reached. */
    private val asking = object : UserPort by user {
        override suspend fun confirm(request: ConfirmationRequest): Boolean {
            val check = if (helped.isEmpty()) "" else " Gemini had to work out a step before this, so check that this is the right place."
            return user.confirm(request.copy(reason = listOf(request.reason, summary).filter { it.isNotEmpty() }.joinToString("\n") + check))
        }
    }
    private val steps = StepRunner(screen, asking, policy)

    suspend fun run(routine: Routine, values: Map<String, String>): RoutineOutcome {
        summary = routine.parts.joinToString("\n") { "${it.name}: ${(values[it.name] ?: it.example).let { v -> if (v.length > 200) v.take(199) + "…" else v }}" }
        val filled = routine.filled(values)
        filled.firstOrNull { it.action == "open_app" && nameOf(it) == null }
            ?.let { return end(AgentOutcome.Failed("${it.text} is not on this phone.")) }

        val better = routine.steps.map { listOf(it) }.toMutableList()
        var sent = false
        for ((i, step) in filled.withIndex()) {
            val words = step.inWords()
            fun stopped(o: AgentOutcome) = when (o) {
                is AgentOutcome.Failed -> AgentOutcome.Failed("Stopped at step ${i + 1}, $words. ${o.message}" + doneSoFar(filled, i))
                is AgentOutcome.HandedBack -> AgentOutcome.HandedBack("Stopped at step ${i + 1}, $words. ${o.message}" + doneSoFar(filled, i))
                is AgentOutcome.Done -> o
            }
            // Once Gemini has chosen a step, where it led is for the user to check.
            steps.approval = if (!sent && helped.isEmpty() && SendApproval.isSend(step)) SendApproval.of(filled.take(i)) else null
            when (val r = perform(step, afterOpening = i > 0 && filled[i - 1].action == "open_app")) {
                Did -> { if (SendApproval.isSend(step)) sent = true; user.onStep(words) }
                is Ended -> return end(stopped(r.outcome))
                Lost -> {
                    val task = TaskContext(words, "This is one step of the routine \"${routine.name}\". Its control was not found where it was recorded. Do only this step, then reply done. Do not do what comes after it")
                    val outcome = try {
                        AgentLoop(screen, brain, asking, policy, maxSteps = HELP_STEPS, now = now, alwaysPlan = true).run(task, AgentMode.ACT)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // No internet or no key. The user still has to hear how far it got.
                        AgentOutcome.Failed("I couldn't find it, and Gemini could not help: ${e.message}")
                    }
                    if (outcome !is AgentOutcome.Done) return end(stopped(outcome))
                    helped += i + 1
                    if (task.recorded.isNotEmpty()) better[i] = task.recorded.map { routine.emptied(it, values) }
                }
            }
        }
        val how = if (helped.isEmpty()) "" else " Gemini helped with step ${helped.joinToString()}."
        val improved = better.flatten().takeIf { it != routine.steps }?.let { routine.copy(steps = it) }
        return RoutineOutcome(AgentOutcome.Done("Finished “${routine.name}”.$how"), helped.toList(), improved)
    }

    private fun end(outcome: AgentOutcome) = RoutineOutcome(outcome, helped.toList(), null)

    private fun doneSoFar(steps: List<SavedStep>, count: Int) =
        if (count == 0) " Nothing was done." else " Already done: ${steps.take(count).joinToString("; ") { it.inWords() }}."

    private sealed interface Step
    private data object Did : Step
    private data object Lost : Step
    private class Ended(val outcome: AgentOutcome) : Step

    private suspend fun perform(step: SavedStep, afterOpening: Boolean): Step {
        // The search below scrolls as far as it has to.
        if (step.action == "scroll" || step.action == "scroll_to_end") return Did
        plain(step)?.let { action ->
            val view = steps.look() ?: if (action is AgentAction.OpenApp || action is AgentAction.OpenSettings) EMPTY else return Ended(unreadable())
            return when (val r = steps.act(action, view, goalOf(step))) {
                is StepRunner.Result.Ended -> Ended(r.outcome)
                is StepRunner.Result.Moved -> Ended(unreadable())
                is StepRunner.Result.Did -> if (r.result.ok) Did else Ended(AgentOutcome.Failed("It failed: ${r.result.detail}."))
            }
        }
        repeat(MOVED_TRIES) {
            val (view, target) = when (val f = locate(step, afterOpening)) {
                is Found -> f.view to f.target
                is Nowhere -> return f.why?.let(::Ended) ?: Lost
            }
            if (step.action == "set" && isSet(step, target, view) == true) return Did
            val action = actionOn(step, target, view) ?: return Lost
            when (val r = steps.act(action, view, goalOf(step))) {
                is StepRunner.Result.Ended -> return Ended(r.outcome)
                is StepRunner.Result.Moved -> Unit
                is StepRunner.Result.Did -> {
                    if (!r.result.ok) return Lost
                    // Typing and switches can be checked. Pressing again because a screen looks the same could send twice.
                    if (step.action == "type" && !step.submit && r.problem != null) return Lost
                    if (step.action == "set" && r.after != null && StepMatcher.find(step, r.after)?.let { isSet(step, it, r.after) } == false) return Lost
                    return Did
                }
            }
        }
        return Lost
    }

    // ── Finding ───────────────────────────────────────────────────────────────

    private sealed interface Search
    private class Found(val view: ScreenSnapshot, val target: UiElement) : Search
    private class Nowhere(val why: AgentOutcome?) : Search

    private suspend fun locate(step: SavedStep, afterOpening: Boolean): Search {
        user.onState(AgentState.Observing)
        var view: ScreenSnapshot? = null
        suspend fun check(): Search? {
            view = steps.look()
            val v = view ?: return null
            policy.offLimits(v)?.let { return Nowhere(AgentOutcome.HandedBack(it)) }
            val fits = StepMatcher.all(step, v)
            // Looking further would not tell which one was meant.
            return if (fits.size > 1) Nowhere(null) else fits.firstOrNull()?.let { Found(v, it) }
        }
        // A page may still be loading.
        repeat(WAIT_TRIES) { check()?.let { return it }; delay(waitGap) }
        if (view == null) return Nowhere(unreadable())

        suspend fun scroll(direction: ScrollDirection): Search? {
            repeat(MAX_SCROLLS) {
                val before = view ?: return null
                if (before.packageName != step.app || before.elements.none { it.scrollable }) return null
                if (!screen.perform(AgentAction.Scroll(null, direction), before).ok) return null
                screen.settle()
                check()?.let { return it }
                if (view?.sameStateAs(before) == true) return null
            }
            return null
        }
        scroll(ScrollDirection.DOWN)?.let { return it }
        scroll(ScrollDirection.UP)?.let { return it }

        // An app opens where it was left, which may be deeper than where the recording began.
        if (afterOpening) repeat(MAX_BACKS) {
            if (view?.packageName != step.app) return@repeat
            screen.perform(AgentAction.Back, view!!)
            screen.settle()
            check()?.let { return it }
        }
        return Nowhere(null)
    }

    /** Null when the screen does not say. */
    private fun isSet(step: SavedStep, target: UiElement, view: ScreenSnapshot): Boolean? {
        val switch = if (target.checkable) target else view.elements.firstOrNull { it.checkable && it.label == target.label } ?: return null
        return switch.checked == (step.state == "on")
    }

    // ── Doing ─────────────────────────────────────────────────────────────────

    private fun nameOf(step: SavedStep): String? = screen.apps().let { apps -> (apps.firstOrNull { it.packageName == step.app } ?: apps.firstOrNull { it.label.equals(step.text, ignoreCase = true) })?.label }

    /** Steps that are not about one control. */
    private fun plain(step: SavedStep): AgentAction? = when (step.action) {
        "open_app" -> AgentAction.OpenApp(nameOf(step) ?: step.text)
        "open_settings" -> SettingsPanel.entries.firstOrNull { it.name.equals(step.text, true) }?.let(AgentAction::OpenSettings)
        "swipe" -> direction(step)?.let(AgentAction::Swipe)
        "zoom" -> AgentAction.Zoom(step.text == "in")
        "refresh" -> AgentAction.Refresh
        "press_enter" -> AgentAction.PressEnter
        "back" -> AgentAction.Back
        "home" -> AgentAction.Home
        "phone" -> PhoneKey.entries.firstOrNull { it.name.equals(step.text, true) }?.let(AgentAction::Phone)
        "set_timer" -> step.text.toIntOrNull()?.let(AgentAction::SetTimer)
        "add_event" -> step.text.split('\n').let { AgentAction.AddEvent(it.getOrElse(2) { "" }, it.getOrNull(0)?.ifEmpty { null }, it.getOrNull(1)?.ifEmpty { null }, it.getOrNull(3)?.ifEmpty { null }) }
        "double_tap" -> if (step.label.isEmpty()) AgentAction.DoubleTap(null) else null
        else -> null
    }

    private fun direction(step: SavedStep) = ScrollDirection.entries.firstOrNull { it.name.equals(step.text, true) }

    private fun actionOn(step: SavedStep, e: UiElement, view: ScreenSnapshot): AgentAction? = when (step.action) {
        // Plain text can't be pressed by number, only where it is.
        "tap", "set" -> if (e.id > 0) AgentAction.Tap(e.id) else AgentAction.TapPoint(e.bounds.centerX * 1000 / view.width, e.bounds.centerY * 1000 / view.height)
        "long_press" -> AgentAction.LongPress(e.id).takeIf { e.id > 0 }
        "double_tap" -> AgentAction.DoubleTap(e.id).takeIf { e.id > 0 }
        "type" -> AgentAction.Type(e.id, step.text, step.submit)
        "clear" -> AgentAction.ClearText(e.id)
        "set_slider" -> step.text.toIntOrNull()?.let { AgentAction.SetSlider(e.id, it) }
        else -> null
    }

    /** The user showed this step, so it is asked for. What is on the screen must not be able to say otherwise. */
    private fun goalOf(step: SavedStep) = when (step.action) {
        "set" -> "turn ${step.state} the switch"
        "swipe" -> "swipe ${step.text}"
        "set_slider" -> "set it to ${step.text} percent"
        else -> "tap the control"
    }

    private fun unreadable() = AgentOutcome.Failed("Android is not showing me this screen.")

    private companion object {
        const val HELP_STEPS = 6
        const val MOVED_TRIES = 3
        const val WAIT_TRIES = 6
        const val MAX_SCROLLS = 12
        const val MAX_BACKS = 3
        val EMPTY = ScreenSnapshot("", "", 0, 0, emptyList())
    }
}

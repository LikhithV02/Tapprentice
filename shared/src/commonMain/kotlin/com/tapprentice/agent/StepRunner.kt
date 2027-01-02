package com.tapprentice.agent

import kotlinx.coroutines.delay

/** Touches whatever is on screen, so what is on screen matters. */
internal val AgentAction.isGesture: Boolean
    get() = this is AgentAction.Swipe || this is AgentAction.DoubleTap || this is AgentAction.Zoom || this is AgentAction.PressEnter ||
        this is AgentAction.Refresh || this is AgentAction.ScrollToEnd || this is AgentAction.Scroll

/** The one way to the screen, for planned and for recorded steps: check the rules, find the control again, act, and see what came of it. */
class StepRunner(private val screen: ScreenPort, private val user: UserPort, private val policy: SafetyPolicy) {

    /** What the user has already said yes to, if this task sends something. */
    var approval: SendApproval? = null

    sealed interface Result {
        /** The task is over, for example because the user said no. */
        class Ended(val outcome: AgentOutcome) : Result
        /** The screen changed first, so nothing was done. */
        class Moved(val now: ScreenSnapshot?) : Result
        /** [problem] is null when it visibly worked. [on] is the screen it was done on. */
        class Did(val action: AgentAction, val on: ScreenSnapshot, val after: ScreenSnapshot?, val problem: String?, val result: ActionResult) : Result
    }

    /** [goal] is what the user asked for, which decides what needs no further permission. */
    suspend fun act(action: AgentAction, current: ScreenSnapshot, goal: String, onActed: () -> Unit = {}): Result {
        val target = action.targetId?.let(current::element)
        val label = AgentLoop.describe(action, target)
        refuseToOpen(action)?.let { return Result.Ended(it) }
        val preApproved = action is AgentAction.Tap && policy.isOnlyASend(action, current, goal) && approval?.covers(target, current) == true
        if (!preApproved) judge(action, current, goal, label, target)?.let { return Result.Ended(it) }
        if (screen.isUserBusy()) return Result.Ended(AgentOutcome.HandedBack(ON_CALL))

        // Planning and permission take seconds, and lists move. Act only on the control that was judged above.
        var live = current
        var liveAction = action
        if (target != null || action is AgentAction.TapPoint || action.isGesture) {
            val fresh = look()
            // A payment page may have come up while the model or the user was deciding.
            fresh?.let(policy::offLimits)?.let { return Result.Ended(AgentOutcome.HandedBack(it)) }
            val moved = if (target == null && action.isGesture) action else fresh?.let { relocate(action, target, current, it) }
            if (fresh == null || moved == null) return Result.Moved(fresh)
            live = fresh
            liveAction = moved
        }
        if (preApproved) {
            // Compared again with what is there now. If it changed, it is judged anew.
            if (approval?.covers(liveAction.targetId?.let(live::element), live) != true) return Result.Moved(live)
            approval?.end()
        } else if (action is AgentAction.Tap || action is AgentAction.TapPoint) approval?.watch(targetOf(liveAction, live), live)

        user.onState(AgentState.Executing(label))
        val result = screen.perform(liveAction, live)
        if (result.closed) return Result.Ended(AgentOutcome.HandedBack(result.detail))
        onActed()
        user.onState(AgentState.Verifying)
        awaitApp(result)
        val after = look()
        return Result.Did(liveAction, live, after, verify(liveAction, live, after, result), result)
    }

    private fun targetOf(action: AgentAction, view: ScreenSnapshot) =
        if (action is AgentAction.TapPoint) view.elementAt(action.x, action.y) else action.targetId?.let(view::element)

    /** Null when the step may run, otherwise how the task ends. */
    suspend fun judge(action: AgentAction, current: ScreenSnapshot, goal: String, label: String, target: UiElement?): AgentOutcome? {
        when (val verdict = policy.evaluate(action, current, goal)) {
            Verdict.Allow -> return null
            is Verdict.Block -> return AgentOutcome.HandedBack("${verdict.reason} Next step for you: $label.")
            is Verdict.Confirm -> {
                val request = ConfirmationRequest(label, verdict.reason)
                screen.highlight(target)
                user.onState(AgentState.AwaitingConfirmation(request))
                val approved = user.confirm(request)
                screen.highlight(null)
                return if (approved) null else AgentOutcome.HandedBack("Okay, I stopped before: $label.")
            }
        }
    }

    /** How the task ends if this would open an app that is off limits. */
    fun refuseToOpen(action: AgentAction): AgentOutcome? {
        val app = (action as? AgentAction.OpenApp)?.let { CommandRouter(screen.apps()).findApp(it.name) } ?: return null
        return policy.whyClosed(app)?.let(AgentOutcome::HandedBack)
    }

    /** The same action aimed at the same control on [fresh], or null when that control can't be identified. */
    private fun relocate(action: AgentAction, target: UiElement?, old: ScreenSnapshot, fresh: ScreenSnapshot): AgentAction? {
        if (fresh.packageName != old.packageName) return null
        if (fresh.sameStateAs(old)) return action
        if (target == null) return null
        return fresh.elements.singleOrNull { it.id > 0 && it.stableKey == target.stableKey }?.let { action.withTarget(it.id) }
    }

    /** Null when the action visibly worked, otherwise what went wrong in words the model can use. */
    private fun verify(action: AgentAction, before: ScreenSnapshot, after: ScreenSnapshot?, result: ActionResult): String? = when {
        !result.ok -> "it failed: ${result.detail}"
        after == null -> null
        result.expectPackage != null && after.packageName != result.expectPackage -> "a different app is showing"
        action is AgentAction.Wait -> null
        // Volume, playback, likes and zoom often leave nothing in the text of a screen to compare.
        action is AgentAction.Phone || action is AgentAction.Zoom || action is AgentAction.DoubleTap || action is AgentAction.SetSlider || action is AgentAction.Refresh -> null
        action is AgentAction.OpenApp || action is AgentAction.OpenSettings -> null
        action is AgentAction.Type && !action.submit -> {
            val typed = ScreenSerializer.clean(action.text, 40).trimEnd('…')
            val landed = after.elements.any { it.editable && (it.value?.contains(typed, ignoreCase = true) == true) }
            if (landed) null else "the text did not appear in the field"
        }
        // A game often draws what happened without saying so. The next picture shows it.
        action is AgentAction.TapPoint || action.targetId?.let(before::element)?.hasReadableLabel == false -> null
        after.sameStateAs(before) -> "the screen did not change"
        else -> null
    }

    /** Waits for a launched app to be in front, so the next step is not planned on the screen it is replacing. */
    suspend fun awaitApp(result: ActionResult) {
        if (result.ok && result.expectPackage != null) {
            for (attempt in 1..LAUNCH_TRIES) {
                if (screen.observe()?.packageName == result.expectPackage) break
                delay(LAUNCH_POLL)
            }
        }
        screen.settle()
    }

    suspend fun look(): ScreenSnapshot? {
        var last: ScreenSnapshot? = null
        // A screen that is still opening has no window or no content for a moment.
        repeat(OBSERVE_TRIES) { attempt ->
            last = screen.observe()
            if (last?.elements?.isNotEmpty() == true) return last
            if (attempt < OBSERVE_TRIES - 1) delay(400)
        }
        return last
    }

    companion object {
        const val ON_CALL = "I stopped because you are on a call."
        private const val LAUNCH_TRIES = 12
        private const val LAUNCH_POLL = 300L
        private const val OBSERVE_TRIES = 8
    }
}

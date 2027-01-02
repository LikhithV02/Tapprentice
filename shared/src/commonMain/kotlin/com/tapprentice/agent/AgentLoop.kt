package com.tapprentice.agent

import kotlinx.coroutines.delay

/** [closed] when the user has shut this app off. Then no other way in is looked for, and [detail] is for the user. */
data class ActionResult(val ok: Boolean, val detail: String = "", val expectPackage: String? = null, val closed: Boolean = false)

/** What the agent can see and touch. Implemented by the accessibility service. */
interface ScreenPort {
    /** Null when there is no readable app window, for example on the lock screen. */
    suspend fun observe(): ScreenSnapshot?
    suspend fun screenshot(): ByteArray?
    suspend fun perform(action: AgentAction, screen: ScreenSnapshot): ActionResult
    /** Returns once the screen has stopped changing, or after a short limit. */
    suspend fun settle()
    fun highlight(element: UiElement?)
    fun deviceFact(fact: DeviceFact): String? = null
    /** Set while the user needs the phone for something the agent must not interrupt, such as a call. */
    fun isUserBusy(): Boolean = false
    fun apps(): List<InstalledApp>
}

/** One question for the model. [full] stands alone, because the model remembers nothing between steps. */
class StepRequest(
    val system: String,
    val full: String,
    val image: ByteArray?,
    val kind: StepKind,
    val goal: String,
    val history: List<String>,
    val screen: ScreenSnapshot,
    /** Why the last reply was rejected. */
    val problem: String? = null,
)

/** NEXT wants a command. ANSWER and READ want plain sentences for the user. */
enum class StepKind { NEXT, ANSWER, READ }

fun interface BrainPort {
    suspend fun decide(request: StepRequest): String
}

interface UserPort {
    fun onState(state: AgentState)
    fun onStep(line: String)
    suspend fun confirm(request: ConfirmationRequest): Boolean
    suspend fun ask(question: String): String
}

sealed interface AgentOutcome {
    val message: String
    data class Done(override val message: String) : AgentOutcome
    data class Failed(override val message: String) : AgentOutcome
    /** The user declined a step, or it is one only the user may take. */
    data class HandedBack(override val message: String) : AgentOutcome
}

/** Survives interruptions, so a corrected task continues from where the last one stopped. */
/** [note] is something to know before the first planned step. */
class TaskContext(goal: String, val note: String? = null) {
    var goal: String = goal
        private set
    /** Who gets which message, once the user has seen it in full and pressed Start. A correction ends it. */
    var approval: SendApproval? = null
    val history = mutableListOf<String>()
    /** The steps that worked, for repeating the task. */
    val recorded = mutableListOf<SavedStep>()
    var modelCalls = 0
    var modelMillis = 0L
    var steps = 0
    var ineffectiveActions = 0
    var firstActionMillis: Long? = null
    var amended = false
        private set

    /** Replaces a request that was misheard. What was already done stays known. */
    fun revise(corrected: String) {
        goal = corrected
        approval = null
        recorded.clear()
        history += "The user corrected the request to: $corrected. Steps above used the wrong words"
        amended = true
    }

    fun amend(text: String) {
        approval = null
        goal = "$goal. The user then corrected this: \"$text\""
        amended = true
    }
}

class AgentLoop(
    private val screen: ScreenPort,
    private val brain: BrainPort,
    private val user: UserPort,
    private val policy: SafetyPolicy,
    private val useScreenshots: Boolean = false,
    private val maxSteps: Int = 20,
    private val clock: () -> Long = ::nowMillis,
    private val now: () -> String = { "" },
    private val guidePollMillis: Long = 500,
    private val guideTimeoutMillis: Long = 120_000,
    /** Every task is planned with the model, even one that could be matched without it. */
    private val alwaysPlan: Boolean = false,
    /** The task is in one web page, so there are no apps or settings to go to. */
    private val onlyPage: Boolean = false,
) {
    private val startedAt = clock()
    private val steps = StepRunner(screen, user, policy)

    suspend fun run(task: TaskContext, mode: AgentMode): AgentOutcome {
        steps.approval = task.approval
        try {
            if (!alwaysPlan && mode == AgentMode.ACT && task.history.isEmpty() && !task.amended) quickStart(task)?.let { return it }
            if (task.note != null && task.note !in task.history) task.history += task.note
            return plan(task, mode)
        } finally {
            screen.highlight(null)
        }
    }

    /** Runs whatever needs no model. Returns an outcome only when that was the whole task. */
    private suspend fun quickStart(task: TaskContext): AgentOutcome? {
        if (screen.isUserBusy()) return AgentOutcome.HandedBack(StepRunner.ON_CALL)
        TaskIntent.deviceFact(task.goal)?.let(screen::deviceFact)?.let { return AgentOutcome.Done(it) }
        val router = CommandRouter(screen.apps())
        router.route(task.goal)?.let { action ->
            val label = describe(action, null)
            var view = EMPTY
            if (action.isGesture) {
                // Reading the screen first lets the same rules apply as when the model picks the step.
                view = screen.observe() ?: EMPTY
                if (view !== EMPTY) steps.judge(action, view, task.goal, label, null)?.let { return it }
            }
            steps.refuseToOpen(action)?.let { return it }
            user.onState(AgentState.Executing(label))
            val result = screen.perform(action, view)
            if (result.closed) return AgentOutcome.HandedBack(result.detail)
            markAction(task)
            if (!result.ok) {
                task.history += "$label failed: ${result.detail}"
                return null
            }
            record(task, action, view, result)
            user.onStep(label)
            return AgentOutcome.Done("$label.")
        }
        val page = TaskIntent.settingsPage(task.goal)?.let(AgentAction::OpenSettings)
        val first = router.leading(task.goal)
        // "Open settings and find the Android version" should also land on the right page.
        val lead = if (page != null && (first == null || first is AgentAction.OpenSettings || (first as? AgentAction.OpenApp)?.name == "Settings")) page else first
        lead?.let {
            steps.refuseToOpen(lead)?.let { return it }
            val label = describe(lead, null)
            user.onState(AgentState.Executing(label))
            val result = screen.perform(lead, EMPTY)
            if (result.closed) return AgentOutcome.HandedBack(result.detail)
            markAction(task)
            task.history += if (result.ok) label else "$label failed: ${result.detail}"
            if (result.ok) {
                record(task, lead, EMPTY, result)
                user.onStep(label)
            }
            steps.awaitApp(result)
        }
        return null
    }

    private suspend fun plan(task: TaskContext, mode: AgentMode): AgentOutcome {
        var view: ScreenSnapshot? = null
        var problem: String? = null
        var rejected = 0
        var lastKey = ""
        var repeats = 0
        var unanswered = 0
        val seen = HashMap<String, Int>()

        repeat(maxSteps) {
            if (screen.isUserBusy()) return AgentOutcome.HandedBack(StepRunner.ON_CALL)
            user.onState(AgentState.Observing)
            val current = view ?: steps.look()
                ?: return AgentOutcome.Failed("Android is not showing me this screen. Some pages are hidden from apps like Tapprentice, so this step is yours.")
            view = null

            user.onState(AgentState.Planning)
            if (task.steps == 0 && TaskIntent.isAboutThisScreen(task.goal) && !(useScreenshots && lacksText(current))) {
                task.steps++
                val direct = answer(task, mode, current, alreadyShown = false)
                if (direct != null && !NOT_SHOWN.containsMatchIn(direct) && inventedNumbers(direct, current, task.goal).isEmpty()) {
                    return AgentOutcome.Done(direct)
                }
            }
            val image = if (useScreenshots && lacksText(current)) picture(current) else null
            val t0 = clock()
            val raw = brain.decide(
                StepRequest(
                    system = AgentPrompts.system(mode, image != null, onlyPage),
                    full = AgentPrompts.step(task.goal, task.history, current, now(), problem),
                    image = image,
                    kind = StepKind.NEXT,
                    goal = task.goal,
                    history = task.history.toList(),
                    screen = current,
                    problem = problem,
                )
            )
            task.modelCalls++
            task.modelMillis += clock() - t0
            task.steps++

            val reply = ActionParser.parse(raw, guide = mode == AgentMode.GUIDE, screen = current)
            val action = (reply as? ParsedStep.Ok)?.action
            problem = when {
                reply is ParsedStep.Invalid -> reply.problem
                action?.targetId != null && current.element(action.targetId!!) == null -> "there is no #${action.targetId} on SCREEN"
                action is AgentAction.TapPoint && image == null -> "point is not available, use a number from SCREEN"
                action is AgentAction.Type && current.element(action.id)?.editable != true -> "#${action.id} is not a field"
                TaskIntent.isQuestion(task.goal) && action?.targetId?.let(current::element)?.changesOption == true ->
                    "that would change a setting, but the user only asked a question. Answer it with done"
                else -> null
            }
            if (problem != null || action == null) {
                if (++rejected >= MAX_REJECTED) return AgentOutcome.Failed("I couldn't work out the next step here.")
                view = current
                return@repeat
            }
            rejected = 0

            when (action) {
                is AgentAction.Done -> {
                    if (!TaskIntent.isQuestion(task.goal)) return AgentOutcome.Done(action.message)
                    // What was read off a picture is not in the text, so it can't be worked out again from that.
                    val answer = if (image != null) action.message else answer(task, mode, current) ?: action.message
                    // Text in a picture can't be checked this way.
                    val invented = if (image != null) emptyList() else inventedNumbers(answer, current, task.goal)
                    if (invented.isEmpty() && !NOT_SHOWN.containsMatchIn(answer)) return AgentOutcome.Done(answer)
                    if (++unanswered > MAX_UNANSWERED) {
                        return if (invented.isEmpty()) AgentOutcome.Done(answer) else AgentOutcome.Failed("I couldn't find a reliable answer on the screen.")
                    }
                    task.history += if (invented.isEmpty()) "This screen does not show the answer. Look further: scroll down or open the item that names it"
                        else "${invented.first()} is not on SCREEN. Answer only with what SCREEN says, or look further"
                    view = current
                    return@repeat
                }
                is AgentAction.GiveUp -> return AgentOutcome.Failed(action.reason)
                is AgentAction.Ask -> {
                    user.onState(AgentState.AwaitingAnswer(action.question))
                    val answer = user.ask(action.question)
                    task.history += "Asked \"${action.question}\". The user answered: \"$answer\""
                    return@repeat
                }
                else -> Unit
            }

            val target = action.targetId?.let(current::element)
            val label = describe(action, target)
            val key = "$label|${current.elements.map { it.stateKey }.hashCode()}"
            repeats = if (key == lastKey) repeats + 1 else 0
            lastKey = key
            // Also catches going back and forth, where the screen changes every time but nothing is achieved.
            val times = (seen[label] ?: 0) + 1
            seen[label] = times
            // A number can have the same digit many times.
            val digit = current.isKeypad && target?.label?.length == 1
            // Going through short videos or photos is the same swipe each time. If nothing moves, the line above sees it.
            val onward = action is AgentAction.Scroll || action is AgentAction.Swipe
            if (repeats >= MAX_REPEATS || (times > MAX_SAME_STEP && !onward && !digit)) return AgentOutcome.Failed("I got stuck repeating \"$label\".")

            if (mode == AgentMode.GUIDE) {
                val why = (reply as ParsedStep.Ok).why.ifEmpty { label }
                screen.highlight(target)
                markAction(task)
                user.onState(AgentState.AwaitingUser(why))
                user.onStep(why)
                view = waitForUser(current, target)
                    ?: return AgentOutcome.HandedBack("I stopped waiting. Last step: $why")
                screen.highlight(null)
                task.history += "The user was told: $why. The screen then changed."
                return@repeat
            }

            val did = when (val step = steps.act(action, current, task.goal) { markAction(task) }) {
                is StepRunner.Result.Ended -> return step.outcome
                is StepRunner.Result.Moved -> {
                    task.history += "The screen changed before \"$label\" could run, so it was not done"
                    view = step.now
                    return@repeat
                }
                is StepRunner.Result.Did -> step
            }
            val note = did.problem
            if (note != null) task.ineffectiveActions++ else record(task, did.action, did.on, did.result)
            task.history += if (note == null) label else "$label, but $note"
            user.onStep(if (note == null) label else "$label ($note)")
            if (note == null && TaskIntent.isWholeOf(task.goal, action)) return AgentOutcome.Done("$label.")
            view = did.after
        }
        return AgentOutcome.Failed("I stopped after $maxSteps steps without finishing.")
    }

    /**
     * Asks for the answer on its own. A small model that is also choosing commands tends to reply
     * with a heading or a fragment instead of what the user asked.
     */
    private suspend fun answer(task: TaskContext, mode: AgentMode, current: ScreenSnapshot, alreadyShown: Boolean = true): String? {
        val t0 = clock()
        val raw = brain.decide(
            StepRequest(
                system = if (alreadyShown) AgentPrompts.system(mode, screenshots = false, onlyPage) else AgentPrompts.READER,
                full = if (alreadyShown) AgentPrompts.answer(task.goal, current) else AgentPrompts.read(task.goal, current),
                image = null,
                kind = if (alreadyShown) StepKind.ANSWER else StepKind.READ,
                goal = task.goal,
                history = task.history.toList(),
                screen = current,
            )
        )
        task.modelCalls++
        task.modelMillis += clock() - t0
        return raw.lines().map { it.trim() }.filterNot { it.isEmpty() || it.startsWith("plan:", true) }.joinToString(" ")
            .replace(Regex("^(do:\\s*)?(done|answer:)\\s+", RegexOption.IGNORE_CASE), "").takeIf { it.isNotBlank() }
    }

    /** A picture of [current], or null when something else has come up that must not leave the phone. */
    private suspend fun picture(current: ScreenSnapshot): ByteArray? {
        if (policy.offLimits(current) != null) return null
        val image = screen.screenshot() ?: return null
        val now = screen.observe() ?: return null
        return image.takeIf { now.packageName == current.packageName && policy.offLimits(now) == null && now.elements.none { it.isSecret } }
    }

    /** True for photos, games and maps, where only the toolbar can be read, and where several controls have no name. */
    private fun lacksText(s: ScreenSnapshot) = s.elements.count { it.id > 0 && !it.hasReadableLabel && it.viewId.isNullOrEmpty() } >= NAMELESS_CONTROLS ||
        !s.isKeypad && s.elements.count { it.hasReadableLabel && !it.scrollable && it.role != "button" && it.role != "icon" } < SPARSE_SCREEN

    /** Numbers in an answer that are neither on the screen nor in the question, so must be made up. */
    private fun inventedNumbers(answer: String, current: ScreenSnapshot, goal: String): List<String> {
        fun numbers(s: String) = NUMBER.findAll(s.replace(",", "")).map { it.value.trimStart('0').ifEmpty { "0" } }
        val known = (numbers(current.elements.joinToString(" ") { "${it.label} ${it.value.orEmpty()}" }) + numbers(goal)).toSet()
        return numbers(answer).filterNot { it in known }.toList()
    }

    private suspend fun waitForUser(before: ScreenSnapshot, target: UiElement?): ScreenSnapshot? {
        val deadline = clock() + guideTimeoutMillis
        while (clock() < deadline) {
            delay(guidePollMillis)
            val s = screen.observe() ?: continue
            if (s.movedOnFrom(before, target)) {
                screen.settle()
                return screen.observe() ?: s
            }
        }
        return null
    }

    private fun record(task: TaskContext, action: AgentAction, on: ScreenSnapshot, result: ActionResult) {
        SavedStep.of(action, on, result.expectPackage)?.let(task.recorded::add)
    }

    private fun markAction(task: TaskContext) {
        if (task.firstActionMillis == null) task.firstActionMillis = clock() - startedAt
    }

    companion object {
        private const val MAX_REJECTED = 3
        private const val MAX_REPEATS = 2
        private val NUMBER = Regex("\\d+(?:\\.\\d+)?")
        private const val MAX_SAME_STEP = 3
        private const val MAX_UNANSWERED = 3
        private val NOT_SHOWN = Regex("\\b(not (?:explicitly |directly )?shown|does not (?:explicitly )?(?:show|state|mention|display|say|contain|provide)|doesn't (?:show|say|state))\\b", RegexOption.IGNORE_CASE)
        private const val SPARSE_SCREEN = 4
        private const val NAMELESS_CONTROLS = 3
        private val EMPTY = ScreenSnapshot("", "", 0, 0, emptyList())

        fun describe(action: AgentAction, target: UiElement?): String {
            val name = target?.label?.let { if (it.length > 50) it.take(49) + "…" else it } ?: "this spot"
            return when (action) {
                is AgentAction.OpenApp -> "Opened ${action.name}"
                is AgentAction.OpenSettings -> "Opened ${action.panel.name.lowercase()} settings"
                is AgentAction.Tap -> "Tap \"$name\""
                is AgentAction.Phone -> action.key.words
                is AgentAction.Swipe -> "Swipe ${action.direction.name.lowercase()}"
                is AgentAction.ScrollToEnd -> if (action.direction == ScrollDirection.UP) "Scroll to the top" else "Scroll to the bottom"
                is AgentAction.DoubleTap -> if (action.id == null) "Double-tap the screen" else "Double-tap \"$name\""
                is AgentAction.Zoom -> if (action.closer) "Zoom in" else "Zoom out"
                AgentAction.Refresh -> "Pull down to refresh"
                AgentAction.PressEnter -> "Press Enter"
                is AgentAction.ClearText -> "Clear \"$name\""
                is AgentAction.SetSlider -> "Set \"$name\" to ${action.percent}%"
                is AgentAction.LongPress -> "Long-press \"$name\""
                is AgentAction.TapPoint -> "Tap the screen at ${action.x}, ${action.y}"
                is AgentAction.Type -> "Type \"${action.text}\" in \"$name\"" + if (action.submit) " and submit" else ""
                is AgentAction.Scroll -> "Scroll ${action.direction.name.lowercase()}"
                AgentAction.Back -> "Went back"
                AgentAction.Home -> "Went to the home screen"
                AgentAction.Wait -> "Waited"
                is AgentAction.SetTimer -> "Set a timer for ${duration(action.seconds)}"
                is AgentAction.AddEvent -> "Opened a calendar draft for \"${action.title}\""
                is AgentAction.Ask -> "Ask: ${action.question}"
                is AgentAction.Done -> action.message
                is AgentAction.GiveUp -> action.reason
            }
        }

        private fun duration(s: Int): String {
            fun unit(n: Int, u: String) = if (n == 1) "1 $u" else "$n ${u}s"
            return listOfNotNull(
                (s / 3600).takeIf { it > 0 }?.let { unit(it, "hour") },
                (s / 60 % 60).takeIf { it > 0 }?.let { unit(it, "minute") },
                (s % 60).takeIf { it > 0 }?.let { unit(it, "second") },
            ).joinToString(" ")
        }
    }
}

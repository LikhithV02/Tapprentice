package com.tapprentice.trial

import com.tapprentice.agent.ActionResult
import com.tapprentice.agent.AgentAction
import com.tapprentice.agent.AgentLoop
import com.tapprentice.agent.AgentMode
import com.tapprentice.agent.AgentOutcome
import com.tapprentice.agent.AgentState
import com.tapprentice.agent.Bounds
import com.tapprentice.agent.CommandRouter
import com.tapprentice.agent.ConfirmationRequest
import com.tapprentice.agent.InstalledApp
import com.tapprentice.agent.SafetyPolicy
import com.tapprentice.agent.ScreenPort
import com.tapprentice.agent.ScreenSerializer
import com.tapprentice.agent.ScreenSnapshot
import com.tapprentice.agent.ScrollDirection
import com.tapprentice.agent.TaskContext
import com.tapprentice.agent.UiElement
import com.tapprentice.agent.UiNode
import com.tapprentice.agent.UserPort
import com.tapprentice.gemini.GeminiBrain
import com.tapprentice.gemini.GeminiHttpApi
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/*
 * A trial, not part of the app. It runs the same agent as on Android against an iPhone simulator, with Apple's UI test
 * runner as its eyes and hands. See docs/specs/2027-01-01-iphone-agent-trial.md.
 */

/** One thing on the screen, as Apple describes it. Positions are in points. */
class TrialNode(
    val kind: String, val label: String, val value: String?, val placeholder: String?, val identifier: String,
    val x: Int, val y: Int, val width: Int, val height: Int, val enabled: Boolean, val selected: Boolean, val focused: Boolean, val visible: Boolean, val children: List<TrialNode>,
)

class TrialScreen(val app: String, val name: String, val width: Int, val height: Int, val root: TrialNode)

/** The eyes and hands, in Swift. */
interface TrialPhone {
    fun look(): TrialScreen?
    fun tap(x: Int, y: Int, seconds: Double)
    fun drag(x1: Int, y1: Int, x2: Int, y2: Int)
    /** Into whatever has the keyboard. */
    fun type(text: String)
    /** Turns the time or date wheel at this place. False when it has no such value. */
    fun turn(x: Int, y: Int, to: String): Boolean
    fun open(app: String): Boolean
    fun home()
}

private class TrialScreenPort(private val phone: TrialPhone, private val apps: List<InstalledApp>) : ScreenPort {
    override fun apps() = apps
    override fun highlight(element: UiElement?) = Unit
    override suspend fun screenshot(): ByteArray? = null
    /** The test runner itself waits until an app is idle. */
    override suspend fun settle() = delay(600)

    override suspend fun observe(): ScreenSnapshot? = phone.look()?.let { s ->
        ScreenSerializer.snapshot(node(s.root), s.app, s.name, s.width, s.height, maxElements = 150, maxChars = 10_000)
    }

    private fun node(n: TrialNode): UiNode {
        if (n.kind == "pickerWheel") return wheel(n)
        val children = n.children.map(::node)
        val editable = n.kind in FIELDS
        val scrolls = n.kind in LISTS
        val switch = n.kind == "switch" || n.kind == "toggle"
        // A row often only wraps the button that does the work.
        val pressable = n.kind in BUTTONS || (n.kind == "cell" && children.none(::acts))
        return UiNode(
            handle = 0,
            className = when { switch -> "Switch"; n.selected && pressable -> "RadioButton"; n.kind in BUTTONS -> "Button"; n.kind == "image" -> "Image"; else -> n.kind },
            text = if (editable) n.value?.takeIf { it.isNotEmpty() && it != n.placeholder } else n.label.takeIf { it.isNotEmpty() },
            description = if (editable) n.label.ifEmpty { n.placeholder } else if (n.label.isEmpty()) n.value else null,
            hint = if (editable) n.label.ifEmpty { n.placeholder.orEmpty() }.ifEmpty { null } else null,
            viewId = n.identifier.ifEmpty { null },
            bounds = Bounds(n.x, n.y, n.x + n.width, n.y + n.height),
            clickable = pressable || switch, editable = editable, scrollable = scrolls,
            checkable = switch || (n.selected && pressable), checked = if (switch) n.value == "1" else n.selected,
            enabled = n.enabled, password = n.kind == "secureTextField", focused = n.focused,
            sliderPercent = if (n.kind == "slider") n.value?.filter { it.isDigit() }?.toIntOrNull()?.coerceIn(0, 100) else null,
            visible = n.visible, children = children,
        )
    }

    /** Android has no such wheels. For the agent it is a field that holds one value. */
    private fun wheel(n: TrialNode): UiNode {
        val v = n.value.orEmpty()
        val what = when {
            "clock" in v -> "Hour wheel, takes a number"
            "minute" in v -> "Minute wheel, takes a number"
            v == "AM" || v == "PM" -> "AM or PM wheel"
            else -> "Wheel"
        }
        return UiNode(handle = 0, className = "Wheel", text = v, hint = what, viewId = WHEEL, bounds = Bounds(n.x, n.y, n.x + n.width, n.y + n.height), editable = true, visible = n.visible)
    }

    private fun acts(n: UiNode): Boolean = (n.actionable && !n.scrollable) || n.children.any(::acts)

    override suspend fun perform(action: AgentAction, screen: ScreenSnapshot): ActionResult {
        fun target(id: Int) = screen.element(id)?.bounds
        fun tap(b: Bounds?, seconds: Double = 0.0) = if (b == null) ActionResult(false, "it is gone") else { phone.tap(b.centerX, b.centerY, seconds); ActionResult(true) }
        fun drag(d: ScrollDirection): ActionResult {
            val w = screen.width; val h = screen.height
            when (d) {
                ScrollDirection.DOWN -> phone.drag(w / 2, h * 60 / 100, w / 2, h * 25 / 100)
                ScrollDirection.UP -> phone.drag(w / 2, h * 30 / 100, w / 2, h * 65 / 100)
                ScrollDirection.LEFT -> phone.drag(w * 80 / 100, h / 2, w * 20 / 100, h / 2)
                ScrollDirection.RIGHT -> phone.drag(w * 20 / 100, h / 2, w * 80 / 100, h / 2)
            }
            return ActionResult(true)
        }
        fun open(app: InstalledApp) = if (phone.open(app.packageName)) ActionResult(true, expectPackage = app.packageName) else ActionResult(false, "it did not open")
        return when (action) {
            is AgentAction.Tap -> tap(target(action.id))
            is AgentAction.LongPress -> tap(target(action.id), 0.9)
            is AgentAction.TapPoint -> { phone.tap(action.x * screen.width / 1000, action.y * screen.height / 1000, 0.0); ActionResult(true) }
            is AgentAction.Type -> {
                val field = screen.element(action.id)
                if (field?.viewId == WHEEL) return if (phone.turn(field.bounds.centerX, field.bounds.centerY, action.text.trim())) ActionResult(true) else ActionResult(false, "the wheel has no ${action.text}")
                tap(field?.bounds).also {
                    if (!it.ok) return@also
                    delay(400)
                    field?.fullText?.length?.takeIf { n -> n > 0 }?.let { n -> phone.type(DELETE.repeat(n)) }
                    phone.type(action.text + if (action.submit) "\n" else "")
                }
            }
            is AgentAction.ClearText -> tap(target(action.id)).also { phone.type(DELETE.repeat(screen.element(action.id)?.fullText?.length ?: 0)) }
            AgentAction.PressEnter -> { phone.type("\n"); ActionResult(true) }
            is AgentAction.Scroll -> drag(action.direction)
            is AgentAction.Swipe -> drag(action.direction)
            AgentAction.Back -> { phone.drag(1, screen.height / 2, screen.width * 70 / 100, screen.height / 2); ActionResult(true) }
            AgentAction.Home -> { phone.home(); ActionResult(true) }
            AgentAction.Wait -> { delay(1_000); ActionResult(true) }
            is AgentAction.OpenApp -> CommandRouter(apps).findApp(action.name)?.let(::open) ?: ActionResult(false, "there is no single installed app called ${action.name}")
            // There is no link to one page of it, so it starts from the top.
            is AgentAction.OpenSettings -> open(apps.first { it.packageName == SETTINGS })
            is AgentAction.AddEvent -> ActionResult(false, "this phone can't do that in one step. Open Calendar and add it there")
            else -> ActionResult(false, "this phone can't do that")
        }
    }

    private companion object {
        const val WHEEL = "wheel"
        const val SETTINGS = "com.apple.Preferences"
        const val DELETE = "\u0008"
        val BUTTONS = setOf("button", "link", "tab", "menuItem", "popUpButton", "segmentedControl", "icon", "key")
        val FIELDS = setOf("textField", "secureTextField", "searchField", "textView")
        val LISTS = setOf("scrollView", "table", "collectionView")
    }
}

/** [done] gets how it ended, in capitals, and what was said. [log] gets each step. Nobody is there, so what needs a yes gets a no. */
@OptIn(ExperimentalTime::class)
fun runAgentTrial(goal: String, key: String, phone: TrialPhone, names: List<String>, ids: List<String>, log: (String) -> Unit, done: (String, String) -> Unit) {
    val apps = names.zip(ids) { n, i -> InstalledApp(n, i) }
    val policy = SafetyPolicy("com.likhith.tapprentice")
    val http = HttpClient(Darwin) { engine { configureSession { timeoutIntervalForRequest = 20.0 } } }
    val brain = GeminiBrain(GeminiHttpApi(http, log) { key }, policy, { apps }, trace = { log(it()) })
    val user = object : UserPort {
        override fun onState(state: AgentState) = Unit
        override fun onStep(line: String) = log("STEP $line")
        override suspend fun confirm(request: ConfirmationRequest): Boolean { log("STEP asked: ${request.action}, because: ${request.reason}"); return false }
        override suspend fun ask(question: String): String { log("STEP asked the user: $question"); return "No answer. Use your best judgement." }
    }
    MainScope().launch {
        try {
            brain.prepare()
            brain.startTask()
            val now = { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).let { "${it.date.dayOfWeek} ${it.date} ${it.time.toString().take(5)}" } }
            val outcome = AgentLoop(TrialScreenPort(phone, apps), brain, user, policy, now = now).run(TaskContext(goal), AgentMode.ACT)
            done(when (outcome) { is AgentOutcome.Done -> "DONE"; is AgentOutcome.Failed -> "FAILED"; is AgentOutcome.HandedBack -> "HANDED BACK" }, outcome.message)
        } catch (e: Exception) {
            done("ERROR", e.message.orEmpty())
        } finally {
            http.close()
        }
    }
}

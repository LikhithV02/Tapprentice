package com.tapprentice.web

import com.tapprentice.agent.ActionResult
import com.tapprentice.agent.AgentAction
import com.tapprentice.agent.Bounds
import com.tapprentice.agent.InstalledApp
import com.tapprentice.agent.ScreenPort
import com.tapprentice.agent.ScreenSerializer
import com.tapprentice.agent.ScreenSnapshot
import com.tapprentice.agent.ScrollDirection
import com.tapprentice.agent.UiElement
import com.tapprentice.agent.UiNode
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A page in the phone's own web view. Use on the main thread. */
interface WebPage {
    /** Null when it was opened, otherwise why not. */
    suspend fun load(url: String): String?
    /** What the script answers, when that is text. */
    suspend fun eval(script: String): String?
    /** False when there is nothing to go back to. */
    fun back(): Boolean
    /** A real touch, in the pixels of the view. False where the phone can't make one. */
    suspend fun touch(x: Float, y: Float): Boolean
}

/** Lets the agent work in a web page with the same rules as in an app. The address takes the place of the app's name. */
class WebScreen(private val page: WebPage) : ScreenPort {
    private var capture = 0L

    override fun apps(): List<InstalledApp> = emptyList()
    override fun highlight(element: UiElement?) = Unit
    override suspend fun screenshot(): ByteArray? = null

    override suspend fun observe(): ScreenSnapshot? = ask(PageScript.LOOK)?.let { runCatching { read(it) }.getOrNull() }

    internal fun read(json: String): ScreenSnapshot {
        val o = Json.parseToJsonElement(json).jsonObject
        val host = hostOf(o.text("url"))
        val w = o.number("w"); val h = o.number("h")
        val nodes = o.getValue("items").jsonArray.map { node(it.jsonObject) }
        val title = o.text("title").takeIf { it.isNotBlank() }?.let { UiNode(handle = -1, className = "Title", text = "Page: $it", bounds = Bounds(0, 0, w, 1)) }
        val all = UiNode(
            handle = -1, className = "Page", bounds = Bounds(0, 0, w, h), description = "page".takeIf { o.yes("up") || o.yes("down") }, scrollable = o.yes("up") || o.yes("down"), children = listOfNotNull(title) + nodes,
        )
        return ScreenSerializer.snapshot(all, host, host, w, h, ++capture, maxElements = 150, maxChars = 10_000)
    }

    private fun node(o: JsonObject): UiNode {
        val kind = o.text("k"); val label = o.text("l")
        val field = kind == "field" || kind == "select"
        val option = kind == "checkbox" || kind == "radio" || kind == "switch"
        return UiNode(
            handle = o.number("i"),
            className = when (kind) { "button" -> "Button"; "checkbox" -> "CheckBox"; "radio" -> "RadioButton"; "switch" -> "Switch"; else -> kind },
            text = if (field) o.text("v").ifEmpty { null } else label, hint = if (field) label else null, viewId = o.text("d").ifEmpty { null },
            bounds = Bounds(o.number("x"), o.number("y"), o.number("r"), o.number("b")),
            clickable = kind == "button" || kind == "item" || option, editable = field, checkable = option, checked = o.yes("c"), enabled = !o.yes("off"), password = o.yes("p"), focused = o.yes("f"),
        )
    }

    /** At least long enough for a page to start answering, and at most a few seconds for one that never rests. */
    override suspend fun settle() {
        delay(MIN_SETTLE)
        withTimeoutOrNull(MAX_SETTLE) { while ((ask(PageScript.QUIET)?.toIntOrNull() ?: 0) < QUIET_MILLIS) delay(150) }
    }

    override suspend fun perform(action: AgentAction, screen: ScreenSnapshot): ActionResult {
        fun ref(id: Int) = screen.element(id)?.handle
        suspend fun done(script: String) = when (val answer = ask(script)) { "ok" -> ActionResult(true); null, "" -> ActionResult(false, "it is gone"); else -> ActionResult(false, answer) }
        suspend fun fill(id: Int, text: String, submit: Boolean) = ref(id)?.let { done(PageScript.fill(it, JsonPrimitive(text).toString(), submit)) } ?: ActionResult(false, "it is gone")
        return when (action) {
            is AgentAction.Tap -> {
                val ref = ref(action.id) ?: return ActionResult(false, "it is gone")
                val at = ask(PageScript.aim(ref))?.split(' ')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 2 } ?: return ActionResult(false, "it is gone")
                delay(150)
                if (page.touch(at[0], at[1])) ActionResult(true) else done(PageScript.press(ref))
            }
            is AgentAction.Type -> fill(action.id, action.text, action.submit)
            is AgentAction.ClearText -> fill(action.id, "", false)
            AgentAction.PressEnter -> done(PageScript.ENTER)
            is AgentAction.Scroll -> if (action.direction.isSideways) NOT_HERE else if (ask(PageScript.scroll(action.direction == ScrollDirection.DOWN)) == "ok") ActionResult(true) else ActionResult(false, "this is the end of the page")
            AgentAction.Back -> if (page.back()) ActionResult(true) else ActionResult(false, "this is the first page")
            AgentAction.Wait -> { delay(1_500); ActionResult(true) }
            else -> NOT_HERE
        }
    }

    private suspend fun ask(script: String): String? = withTimeoutOrNull(ANSWER_MILLIS) { page.eval(script) }

    private fun JsonObject.text(name: String) = this[name]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.number(name: String) = this[name]?.jsonPrimitive?.intOrNull ?: 0
    private fun JsonObject.yes(name: String) = this[name]?.jsonPrimitive?.booleanOrNull == true

    companion object {
        private const val MIN_SETTLE = 700L
        private const val MAX_SETTLE = 3_500L
        private const val QUIET_MILLIS = 400
        private const val ANSWER_MILLIS = 5_000L
        private val NOT_HERE = ActionResult(false, "only this website can be used here")

        fun hostOf(url: String): String = url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').substringBefore(':').lowercase().removePrefix("www.")
        /** Nothing else may be opened. Other kinds of link start payments and apps. */
        fun isAllowed(url: String): Boolean = url.startsWith("https://", ignoreCase = true) || url == "about:blank"
    }
}

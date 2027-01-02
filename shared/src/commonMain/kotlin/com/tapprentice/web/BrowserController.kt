package com.tapprentice.web

import com.tapprentice.agent.AgentLoop
import com.tapprentice.agent.AgentMode
import com.tapprentice.agent.AgentOutcome
import com.tapprentice.agent.AgentState
import com.tapprentice.agent.ConfirmationRequest
import com.tapprentice.agent.SafetyPolicy
import com.tapprentice.agent.TaskContext
import com.tapprentice.agent.UserPort
import com.tapprentice.chat.TaskReport
import com.tapprentice.chat.TaskState
import com.tapprentice.gemini.GeminiApi
import com.tapprentice.gemini.GeminiBrain
import com.tapprentice.offer.Offer
import com.tapprentice.offer.OfferAgent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class BrowserUi(
    val host: String, val goal: String, val now: String = "Opening the page…", val running: Boolean = true,
    val confirm: ConfirmationRequest? = null, val question: String? = null,
    /** How it ended. The page stays open until the user closes it. */
    val result: String? = null, val state: TaskState = TaskState.RUNNING,
)

/** One website at a time, in the app's own browser, with the user watching. Use on the main thread. */
class BrowserController(private val scope: CoroutineScope, private val api: GeminiApi, private val now: () -> String, private val log: (String) -> Unit = {}) : OfferAgent {
    private val _ui = MutableStateFlow<BrowserUi?>(null)
    /** Null when the browser is closed. */
    val ui: StateFlow<BrowserUi?> = _ui.asStateFlow()

    private var page = CompletableDeferred<WebPage>()
    private var job: Job? = null
    private var onEnd: ((TaskReport) -> Unit)? = null
    private val steps = mutableListOf<String>()
    private var allowed: CompletableDeferred<Boolean>? = null
    private var answered: CompletableDeferred<String>? = null

    /** The web view is ready. It is made by the screen, which appears once [ui] is set. */
    fun attach(view: WebPage) { page.complete(view) }

    override fun run(offer: Offer, onEnd: (TaskReport) -> Unit): String? {
        if (_ui.value?.running == true) return "Another website is still open. Close it first."
        val url = offer.values.getValue("url"); val goal = offer.values.getValue("goal")
        close()
        page = CompletableDeferred()
        steps.clear()
        this.onEnd = onEnd
        _ui.value = BrowserUi(WebScreen.hostOf(url), goal)
        job = scope.launch {
            try {
                val view = withTimeoutOrNull(VIEW_MILLIS) { page.await() } ?: return@launch end(TaskState.FAILED, "The browser did not open.")
                view.load(url)?.let { return@launch end(TaskState.FAILED, it) }
                val screen = WebScreen(view)
                screen.settle()
                // No app of ours is a website, so there is no own page to keep away from.
                val policy = SafetyPolicy(ownPackage = "", optionsAreFree = true)
                val brain = GeminiBrain(api, policy, apps = { emptyList() }, trace = { log(it()) }, onlyPage = true)
                brain.startTask()
                val outcome = AgentLoop(screen, brain, user, policy, maxSteps = MAX_STEPS, now = now, alwaysPlan = true, onlyPage = true).run(TaskContext(goal), AgentMode.ACT)
                end(when (outcome) { is AgentOutcome.Done -> TaskState.DONE; is AgentOutcome.Failed -> TaskState.FAILED; is AgentOutcome.HandedBack -> TaskState.HANDED_BACK }, outcome.message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                end(TaskState.FAILED, e.message ?: "Something went wrong.")
            }
        }
        return null
    }

    fun stop() {
        if (_ui.value?.running != true) return
        job?.cancel()
        end(TaskState.STOPPED, "You stopped it.")
    }

    fun close() {
        stop()
        _ui.value = null
    }

    fun answer(allow: Boolean) { allowed?.complete(allow) }
    fun answer(words: String) { if (words.isNotBlank()) answered?.complete(words.trim()) }

    private fun end(state: TaskState, message: String) {
        val tell = onEnd ?: return
        onEnd = null
        _ui.update { it?.copy(running = false, confirm = null, question = null, result = message, state = state) }
        tell(TaskReport(state, message, steps.toList()))
    }

    private val user = object : UserPort {
        override fun onState(state: AgentState) {
            val words = when (state) { AgentState.Observing -> "Looking at the page…"; AgentState.Planning -> "Thinking…"; is AgentState.Executing -> state.description; AgentState.Verifying -> "Checking…"; else -> return }
            _ui.update { it?.copy(now = words) }
        }
        override fun onStep(line: String) { steps += line; if (steps.size > KEPT_STEPS) steps.removeAt(0) }
        override suspend fun confirm(request: ConfirmationRequest): Boolean {
            val answer = CompletableDeferred<Boolean>().also { allowed = it }
            _ui.update { it?.copy(confirm = request) }
            return answer.await().also { _ui.update { u -> u?.copy(confirm = null) } }
        }
        override suspend fun ask(question: String): String {
            val answer = CompletableDeferred<String>().also { answered = it }
            _ui.update { it?.copy(question = question) }
            return answer.await().also { _ui.update { u -> u?.copy(question = null) } }
        }
    }

    private companion object {
        const val VIEW_MILLIS = 10_000L
        const val MAX_STEPS = 40
        const val KEPT_STEPS = 30
    }
}

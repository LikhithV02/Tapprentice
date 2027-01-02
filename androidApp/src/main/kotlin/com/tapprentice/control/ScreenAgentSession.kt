package com.tapprentice.control

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.tapprentice.gemini.Earlier
import com.tapprentice.gemini.FollowUp
import com.tapprentice.gemini.GeminiBrain
import com.tapprentice.gemini.GeminiEars
import com.tapprentice.gemini.GeminiException
import com.tapprentice.gemini.GeminiHttpApi
import com.tapprentice.gemini.SpeechContext
import com.tapprentice.agent.AgentLoop
import com.tapprentice.agent.AgentMode
import com.tapprentice.agent.AgentOutcome
import com.tapprentice.agent.AgentState
import com.tapprentice.agent.CommandRouter
import com.tapprentice.agent.ConfirmationRequest
import com.tapprentice.agent.Heard
import com.tapprentice.agent.SafetyPolicy
import com.tapprentice.agent.SendApproval
import com.tapprentice.agent.SpeechRepair
import com.tapprentice.agent.TaskContext
import com.tapprentice.agent.UserPort
import com.tapprentice.chat.PhoneAgent
import com.tapprentice.chat.TaskReport
import com.tapprentice.chat.TaskState
import com.tapprentice.app
import com.tapprentice.geminiHttp
import com.tapprentice.routine.Routine
import com.tapprentice.routine.RoutineRunner
import com.tapprentice.settings.AgentSettings
import com.tapprentice.voice.MicrophoneSpeech
import com.tapprentice.voice.RecordedSpeech
import com.tapprentice.voice.SpeechSource
import com.tapprentice.voice.VoiceEvents
import com.tapprentice.voice.VoiceListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class SessionUi(
    val active: Boolean = false,
    val mode: AgentMode = AgentMode.ACT,
    val state: AgentState = AgentState.Idle,
    val listening: Boolean = false,
    /** The user has stopped speaking and the words are being worked out. */
    val transcribing: Boolean = false,
    /** What the last spoken request was understood as. */
    val heard: String = "",
    /** Apps that sound alike, for the user to pick from. */
    val choices: List<String> = emptyList(),
    val task: String = "",
    val steps: List<String> = emptyList(),
    val notice: String? = null,
    /** A planned run is about to start. */
    val comingUp: ComingUp? = null,
)

class ComingUp(val name: String, val seconds: Int)

/**
 * One user-started session: a floating panel, an optional microphone, and at most one running task.
 * All state changes happen on the main thread.
 */
class ScreenAgentSession(
    private val context: Context,
    private val runLog: AgentRunLog,
    val settings: AgentSettings,
) : PhoneAgent {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _ui = MutableStateFlow(SessionUi())
    val ui: StateFlow<SessionUi> = _ui.asStateFlow()

    private var taskJob: Job? = null
    private var switchJob: Job? = null
    private var warmUpJob: Job? = null
    private val policy = SafetyPolicy(context.packageName) { settings.restricted }
    private val geminiApi = GeminiHttpApi(geminiHttp(longReplies = false), { Log.w(TAG, it) }) { settings.key }
    private val geminiEars = GeminiEars(geminiApi, ::trace)
    private val geminiBrain = GeminiBrain(
        api = geminiApi,
        policy = policy,
        apps = { ScreenAgentService.connected.value?.apps().orEmpty() },
        trace = ::trace,
    )
    private var micJob: Job? = null
    private val voice = VoiceListener(context.assets)
    private var micIdleJob: Job? = null
    /** What was said lately, so a name used once is recognised the next time. Forgotten when the session ends. */
    private val recent = ArrayDeque<String>()
    private class LastRequest(val goal: String, val at: Long, var result: String = "Not finished yet")
    private var last: LastRequest? = null
    private var followUpJob: Job? = null
    private var onScreen: Deferred<ScreenWords>? = null
    /** What Gemini heard before it corrected the latest words. */
    @Volatile private var correctedFrom: String? = null
    @Volatile private var about: FollowUp = FollowUp.NewRequest
    private var current: TaskContext? = null
    private var pendingConfirmation: CompletableDeferred<Boolean>? = null
    private var pendingAnswer: CompletableDeferred<String>? = null

    /** The task that chat is waiting for. It stays the same task when the user corrects it from the panel. */
    private class ChatTask(val task: TaskContext, val onEnd: (TaskReport) -> Unit)
    private var forChat: ChatTask? = null
    override val ready: StateFlow<Boolean> = ScreenAgentService.connected.map { it != null }.stateIn(scope, SharingStarted.Eagerly, false)

    val isBusy: Boolean get() = isTaskRunning
    private val isTaskRunning: Boolean get() = taskJob?.isActive == true || switchJob?.isActive == true

    fun canListen(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Call while Tapprentice is on screen: Android only grants background microphone use to services started then. */
    fun startSession(mode: AgentMode, needsGemini: Boolean = true, fromBackground: Boolean = false): Boolean {
        val service = ScreenAgentService.connected.value?.takeIf { it.isAlive } ?: return false
        if (context.app.recording.isActive) return false
        _ui.value = SessionUi(active = true, mode = mode)
        ScreenAgentForegroundService.start(context, microphone = canListen() && !fromBackground)
        service.showOverlay()
        scope.launch(Dispatchers.Default) { service.apps() } // reads the app names before the first command needs them
        connect(quiet = !needsGemini)
        return true
    }

    /** How long the microphone waits for words before it closes. */
    private var micWait = MIC_IDLE_MILLIS
    /** Opened from the floating button, so with nothing said it becomes that button again. */
    private var fromButton = false
    /** The keyboard is open in the panel. */
    var typing = false

    /** Voice without chat: the panel opens and listens at once. Returns false without screen access. */
    fun startTalking(fromButton: Boolean): Boolean {
        if (isTaskRunning) return true // its panel is there already, with its own microphone
        endSession()
        if (!startSession(settings.mode.value)) return false
        this.fromButton = fromButton
        micWait = if (fromButton) MIC_IDLE_MILLIS else MIC_SESSION_MILLIS
        startListening()
        return true
    }

    /** A routine follows its steps, so what is said meanwhile can stop it or answer it, but not change it. */
    private var inRoutine = false

    override fun run(goal: String, onEnd: (TaskReport) -> Unit): String? = begin(TaskContext(goal).also { it.approval = SendApproval.of(goal) }, onEnd, needsGemini = true) { start(it) }

    override fun run(routine: Routine, values: Map<String, String>, onEnd: (TaskReport) -> Unit): String? =
        begin(TaskContext("Run ${routine.name}"), onEnd, needsGemini = false) { start(it, routine, values) }

    /** Set while a planned run goes on, when nobody may be there to answer. */
    private var unattended = false
    private var goOn: CompletableDeferred<Boolean>? = null

    fun runPlanned(routine: Routine, values: Map<String, String>, onEnd: (TaskReport) -> Unit): String? {
        val wasOpen = _ui.value.active
        val ended = { report: TaskReport ->
            unattended = false
            onEnd(report)
            // It opened by itself, so it also goes by itself, once the result has been seen.
            if (!wasOpen) scope.launch { delay(RESULT_MILLIS); if (!isTaskRunning) endSession() }
            Unit
        }
        val problem = begin(TaskContext("Run ${routine.name}"), ended, needsGemini = false, fromBackground = true) { start(it, routine, values) }
        unattended = problem == null
        return problem
    }

    /** Why a planned run must wait, or null when the phone is free. */
    suspend fun busyWith(): String? {
        if (isTaskRunning) return "another task"
        if (context.app.recording.isActive) return "a recording"
        val service = ScreenAgentService.connected.value?.takeIf { it.isAlive } ?: return null
        if (service.isUserBusy()) return "a call"
        // Leaving a half made payment is as bad as touching it.
        val front = service.observe() ?: return null
        // An app the user only wants left alone can still be left.
        return if (front.packageName != context.packageName && !policy.isRestricted(front.packageName) && policy.offLimits(front) != null) "something private" else null
    }

    /** True unless the user says no in time. */
    suspend fun countDown(name: String): Boolean {
        val service = ScreenAgentService.connected.value?.takeIf { it.isAlive } ?: return true // the run then says what is wrong
        val answer = CompletableDeferred<Boolean>().also { goOn = it }
        service.showOverlay()
        try {
            for (left in COUNT_DOWN downTo 1) {
                _ui.update { it.copy(comingUp = ComingUp(name, left)) }
                withTimeoutOrNull(1_000) { answer.await() }?.let { return it }
            }
            return true
        } finally {
            goOn = null
            _ui.update { it.copy(comingUp = null) }
            if (!_ui.value.active) service.hideOverlay()
        }
    }

    fun answerComingUp(start: Boolean) { goOn?.complete(start) }

    private fun begin(task: TaskContext, onEnd: (TaskReport) -> Unit, needsGemini: Boolean, fromBackground: Boolean = false, go: (TaskContext) -> Unit): String? {
        if (isTaskRunning) return "Another task is still running. Stop it first."
        if (context.app.recording.isActive) return "Finish the recording first."
        if (!_ui.value.active) {
            if (!startSession(AgentMode.ACT, needsGemini, fromBackground)) return "Turn on screen access for Tapprentice first."
        }
        _ui.update { it.copy(mode = AgentMode.ACT) }
        forChat = ChatTask(task, onEnd)
        switchJob = scope.launch {
            // The agent never works on its own screen, so let the app leave first.
            withTimeoutOrNull(LEAVING_MILLIS) {
                while (ScreenAgentService.connected.value?.observe()?.packageName.let { it == null || it == context.packageName }) delay(100)
            }
            go(task)
        }
        return null
    }

    /** Back in the app, chat and its own microphone take over, and the panel would only cover them. */
    fun onAppOpened() {
        if (!isTaskRunning) endSession()
    }

    private fun tellChat(state: TaskState, message: String, only: TaskContext? = forChat?.task, improved: Routine? = null) {
        val waiting = forChat?.takeIf { it.task === only } ?: return
        forChat = null
        // Half a task is not worth repeating.
        val recording = if (state == TaskState.DONE) waiting.task.recorded.toList() else emptyList()
        waiting.onEnd(TaskReport(state, message, _ui.value.steps, recording, improved))
    }

    fun endSession() {
        if (!_ui.value.active) return
        tellChat(TaskState.STOPPED, "The session was ended.")
        fromButton = false
        micWait = MIC_IDLE_MILLIS
        switchJob?.cancel()
        warmUpJob?.cancel()
        taskJob?.cancel()
        stopListening()
        ScreenAgentService.connected.value?.hideOverlay()
        ScreenAgentForegroundService.stop(context)
        current = null
        recent.clear()
        last = null
        followUpJob?.cancel()
        _ui.value = SessionUi()
    }

    fun dismissResult() = _ui.update { if (it.state.isRunning) it else it.copy(state = AgentState.Idle, steps = emptyList(), notice = null) }

    /** Typed or spoken input. Depending on what is happening it starts, answers, corrects or stops. */
    fun submit(raw: String) {
        val text = raw.trim()
        if (text.isEmpty() || !_ui.value.active) return
        _ui.update { it.copy(notice = null, choices = emptyList(), heard = "") }
        when {
            CommandRouter.isStop(text) -> stopTask()
            pendingAnswer?.complete(text) == true -> Unit
            pendingConfirmation?.isActive == true && CommandRouter.isNo(text) -> answerConfirmation(false)
            // Anything near the phone can say "yes", so approval is by touch only.
            pendingConfirmation?.isActive == true && text.lowercase() in SPOKEN_YES -> notice("Tap Allow to approve this step.")
            inRoutine -> notice("A routine is running. Stop it first to do something else.")
            // "Go back" or "pause" means now, not as a change to what is being worked on.
            isTaskRunning && isDirect(text) -> replaceWith(TaskContext(text))
            !isDirect(text) && earlier() != null -> followUp(text)
            isTaskRunning -> amend(text)
            else -> start(TaskContext(text))
        }
    }

    /** The last request, while it is recent enough for the next words to be about it. */
    private fun earlier(): Earlier? =
        last?.takeIf { System.currentTimeMillis() - it.at < FOLLOW_UP_MILLIS }?.let { Earlier(it.goal, it.result) }

    /** Typed words, which are always meant for the agent. */
    private fun followUp(text: String) {
        val earlier = earlier() ?: return
        followUpJob?.cancel()
        followUpJob = scope.launch {
            _ui.update { it.copy(transcribing = true) }
            val answer = try {
                withTimeoutOrNull(HEARING_MILLIS) { geminiEars.followUp(text, speechContext(readScreenWords()), earlier) }
            } catch (e: GeminiException) {
                Log.w(TAG, "Could not tell what this was about: ${e.message}")
                null
            } finally {
                _ui.update { it.copy(transcribing = false) }
            }
            if (answer is FollowUp.Correction) redo(answer.request) else carryOut(text)
        }
    }

    private fun carryOut(text: String) = if (isTaskRunning) amend(text) else start(TaskContext(text))

    /** Does the last request again, as it should have been understood. */
    private fun redo(corrected: String) {
        val wrong = last?.goal ?: return
        settings.learn(GeminiEars.newNames(wrong, corrected))
        // The wrong name must not steer recognition again.
        recent.removeAll { it == "User: $wrong" }
        val task = current
        if (isTaskRunning && task != null) {
            task.revise(corrected)
            replaceWith(task)
        } else {
            val note = "Earlier this was done for the wrong words: \"$wrong\". Text and results from that are still on SCREEN and do not count. Do it again for TASK"
            start(TaskContext(corrected, note.takeIf { corrected != wrong }))
        }
        _ui.update { it.copy(heard = corrected) }
    }

    fun answerConfirmation(allow: Boolean) {
        pendingConfirmation?.complete(allow)
    }

    fun stopTask() {
        if (!isTaskRunning) return
        switchJob?.cancel()
        taskJob?.cancel()
        tellChat(TaskState.STOPPED, "You stopped it.")
        _ui.update { it.copy(state = AgentState.Interrupted, notice = null) }
    }

    private fun isDirect(text: String): Boolean =
        CommandRouter(ScreenAgentService.connected.value?.apps().orEmpty()).route(text) != null

    private fun replaceWith(task: TaskContext) {
        if (forChat?.task !== task) tellChat(TaskState.STOPPED, "You asked for something else instead.")
        switchJob?.cancel()
        _ui.update { it.copy(state = AgentState.Interrupted) }
        switchJob = scope.launch {
            taskJob?.cancelAndJoin()
            start(task)
        }
    }

    private fun amend(text: String) {
        val task = current ?: return
        task.amend(text)
        switchJob?.cancel()
        _ui.update { it.copy(state = AgentState.Interrupted) }
        switchJob = scope.launch {
            taskJob?.cancelAndJoin()
            start(task)
        }
    }

    private fun start(task: TaskContext, routine: Routine? = null, values: Map<String, String> = emptyMap()) {
        val service = ScreenAgentService.connected.value?.takeIf { it.isAlive }
        if (service == null) {
            val why = "Android disconnected screen access. Turn Tapprentice off and on in Accessibility settings."
            tellChat(TaskState.FAILED, why, task)
            return notice(why)
        }
        current = task
        val request = LastRequest(task.goal, System.currentTimeMillis())
        // "Not Asha, Usha" can't be put into a routine afterwards, so it is not taken for a correction.
        last = request.takeIf { routine == null }
        remember("User: ${task.goal}")
        val mode = _ui.value.mode
        _ui.update { it.copy(task = task.goal, state = AgentState.Observing, steps = if (task.history.isEmpty()) emptyList() else it.steps) }
        micIdleJob?.cancel()
        val previous = taskJob
        taskJob = scope.launch {
            previous?.join()
            val startedAt = System.currentTimeMillis()
            var outcome: AgentOutcome? = null
            var error: String? = null
            inRoutine = routine != null
            try {
                // A routine seldom needs Gemini, so it does not wait for the connection.
                if (routine == null) warmUpJob?.join()
                geminiBrain.startTask()
                var improved: Routine? = null
                if (routine != null) {
                    val done = RoutineRunner(service, geminiBrain, user, policy, now = { LocalDateTime.now().format(CLOCK) }).run(routine, values)
                    outcome = done.outcome
                    improved = done.improved
                } else {
                    val loop = AgentLoop(
                        screen = service,
                        brain = geminiBrain,
                        user = user,
                        policy = policy,
                        useScreenshots = true,
                        now = { LocalDateTime.now().format(CLOCK) },
                    )
                    outcome = loop.run(task, mode)
                }
                remember("Result: ${outcome.message}")
                request.result = outcome.message.take(MAX_REMEMBERED_CHARS)
                setState(if (outcome is AgentOutcome.Failed) AgentState.Failed(outcome.message) else AgentState.Completed(outcome.message, yours = outcome is AgentOutcome.HandedBack))
                val state = when (outcome) {
                    is AgentOutcome.Done -> TaskState.DONE
                    is AgentOutcome.Failed -> TaskState.FAILED
                    is AgentOutcome.HandedBack -> TaskState.HANDED_BACK
                }
                tellChat(state, outcome.message, task, improved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Task failed", e)
                error = e.message ?: "Something went wrong."
                setState(AgentState.Failed(error))
                tellChat(TaskState.FAILED, error, task)
            } finally {
                inRoutine = false
                pendingAnswer = null
                pendingConfirmation = null
                runLog.record(task, mode, outcome, error, System.currentTimeMillis() - startedAt, geminiBrain.stats)
                closeMicWhenIdle()
            }
        }
    }

    /** Opens the connection now, so the first step does not wait for it and a bad key shows at once. */
    private fun connect(quiet: Boolean) {
        warmUpJob?.cancel()
        warmUpJob = scope.launch(Dispatchers.Default) {
            val startedAt = System.currentTimeMillis()
            try {
                geminiBrain.prepare()
                Log.i(TAG, "Gemini ready in ${System.currentTimeMillis() - startedAt} ms")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not prepare Gemini", e)
                if (!quiet) notice(e.message)
            }
        }
    }

    private val user = object : UserPort {
        override fun onState(state: AgentState) = setState(state)
        override fun onStep(line: String) = _ui.update { it.copy(steps = (it.steps + line).takeLast(30)) }

        override suspend fun confirm(request: ConfirmationRequest): Boolean {
            Log.i(TAG, "Waiting for approval")
            val answer = CompletableDeferred<Boolean>().also { pendingConfirmation = it }
            return (if (unattended) withTimeoutOrNull(NO_ANSWER_MILLIS) { answer.await() } ?: false else answer.await()).also { pendingConfirmation = null }
        }

        override suspend fun ask(question: String): String {
            remember("Tapprentice asked: $question")
            val answer = CompletableDeferred<String>().also { pendingAnswer = it }
            return (if (unattended) withTimeoutOrNull(NO_ANSWER_MILLIS) { answer.await() } ?: "No answer. Stop here" else answer.await()).also { pendingAnswer = null; remember("User: $it") }
        }
    }

    // ── Microphone ────────────────────────────────────────────────────────────

    fun toggleListening() = if (micJob?.isActive == true) stopListening() else startListening()

    /** Runs a recording through the same path as the microphone, for testing without making a sound. */
    fun hearRecording(wav: File) {
        if (_ui.value.active) startListening(RecordedSpeech(wav))
    }

    private fun startListening(source: SpeechSource = MicrophoneSpeech()) {
        if (ScreenAgentService.connected.value?.isUserBusy() == true) return notice("The microphone stays off during calls.")
        if (!canListen()) return notice("Voice needs the microphone permission. Allow it in Tapprentice.")
        _ui.update { it.copy(listening = true, transcribing = false, notice = null, choices = emptyList()) }
        micJob = scope.launch {
            try {
                voice.listen(source, object : VoiceEvents {
                    override fun onSpeechStart() { scope.launch { micIdleJob?.cancel(); onScreen = readScreenWords() } }
                    override fun onSpeechEnd() { scope.launch { _ui.update { it.copy(transcribing = it.listening) } } }
                    override fun onText(text: String) { scope.launch { heard(text) } }
                }, transcribe = ::transcribe)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Listening failed", e)
                notice(e.message)
            } finally {
                if (micJob === coroutineContext[Job]) _ui.update { it.copy(listening = false, transcribing = false) }
            }
        }
        closeMicWhenIdle()
    }

    private class ScreenWords(val app: String, val labels: List<String>)

    /** Names on the screen are often what the user is about to say. Private screens are left out. */
    private fun readScreenWords(): Deferred<ScreenWords> = scope.async(Dispatchers.Default) {
        val screen = runCatching { ScreenAgentService.connected.value?.observe() }.getOrNull()
        if (screen == null || policy.offLimits(screen) != null) return@async ScreenWords("", emptyList())
        // Plain text counts too: the name being corrected is often in a title or a list.
        val labels = screen.elements.filter { it.hasReadableLabel && !it.password && !it.scrollable }
            .flatMap { it.label.split(" \u00B7 ", " - ") }.map { it.trim().take(MAX_LABEL) }.filter { it.length > 1 }.distinct().take(MAX_LABELS)
        ScreenWords(screen.appLabel, labels)
    }

    private suspend fun speechContext(screen: Deferred<ScreenWords>?): SpeechContext {
        val words = withTimeoutOrNull(SCREEN_WORDS_MILLIS) { screen?.await() }
        val apps = withContext(Dispatchers.Default) { ScreenAgentService.connected.value?.apps().orEmpty() }
        return SpeechContext(apps, words?.app.orEmpty(), words?.labels.orEmpty(), withContext(Dispatchers.Main) { recent.toList() }, settings.learned)
    }

    /** Null when Gemini can't be reached. The user is told, and nothing is carried out. */
    private suspend fun transcribe(samples: FloatArray): String? {
        val startedAt = System.currentTimeMillis()
        if (ScreenAgentService.connected.value == null) return null
        val context = speechContext(onScreen)
        val transcript = try {
            withTimeoutOrNull(HEARING_MILLIS) { geminiEars.hear(samples, context, withContext(Dispatchers.Main) { earlier() }) }
        } catch (e: GeminiException) {
            Log.w(TAG, "Gemini could not transcribe: ${e.message}")
            null
        }
        Log.i(TAG, "Gemini ${if (transcript == null) "gave no transcript" else "heard ${samples.size / 16} ms of speech"} in ${System.currentTimeMillis() - startedAt} ms")
        correctedFrom = transcript?.before
        about = transcript?.about ?: FollowUp.NewRequest
        if (transcript == null) {
            _ui.update { it.copy(transcribing = false) }
            notice("I can't reach Gemini to understand speech. Check the internet connection.")
        }
        return transcript?.text
    }

    private fun remember(line: String) {
        recent += line.replace(Regex("\\s+"), " ").take(MAX_REMEMBERED_CHARS)
        while (recent.size > MAX_REMEMBERED) recent.removeFirst()
    }

    private fun trace(text: () -> String) {
        if (Log.isLoggable(REPLY_TAG, Log.VERBOSE)) Log.v(REPLY_TAG, text())
    }

    private fun stopListening() {
        micIdleJob?.cancel()
        micJob?.cancel()
        micJob = null
        _ui.update { it.copy(listening = false, transcribing = false) }
    }

    private fun heard(raw: String) {
        val misheard = correctedFrom?.let { " (I first heard \u201C$it\u201D)" }.orEmpty()
        correctedFrom = null
        val relation = about
        about = FollowUp.NewRequest
        _ui.update { it.copy(transcribing = false, notice = null) }
        val service = ScreenAgentService.connected.value ?: return
        if (!_ui.value.listening) return
        if (service.isUserBusy()) return stopListening()
        val answering = pendingAnswer?.isActive == true || pendingConfirmation?.isActive == true
        val repair = SpeechRepair(service.apps())
        val said = if (answering) Heard(SpeechRepair.tidy(raw)) else repair.repairKeepingCase(raw)
        if (Log.isLoggable(REPLY_TAG, Log.VERBOSE)) Log.v(REPLY_TAG, "HEARD: $raw => $said")
        when {
            said.text.isEmpty() -> Unit
            answering || CommandRouter.isStop(said.text) -> submit(said.text)
            inRoutine -> submit(said.text) // says that it has to be stopped first
            said.choices.isNotEmpty() && !isTaskRunning -> _ui.update { it.copy(choices = said.choices, heard = said.text, notice = null) }
            // "It's actually Sharan" does not sound like a command, but it is one after a request.
            relation is FollowUp.Correction -> redo(relation.request)
            earlier() != null -> {
                if (isTaskRunning && isDirect(said.text)) replaceWith(TaskContext(said.text)) else carryOut(said.text)
                _ui.update { it.copy(heard = said.text + misheard) }
            }
            // All that is said while the microphone is on goes to the agent, however it is put.
            else -> {
                submit(said.text)
                _ui.update { it.copy(heard = said.text + misheard) }
            }
        }
        if (!isTaskRunning) closeMicWhenIdle()
    }

    /** The microphone stays open during a task so it can be interrupted, then closes itself. */
    private fun closeMicWhenIdle() {
        micIdleJob?.cancel()
        micIdleJob = scope.launch {
            delay(micWait)
            _ui.first { !it.transcribing }
            if (isTaskRunning) return@launch
            stopListening()
            val now = _ui.value
            if (fromButton && !typing && now.state == AgentState.Idle && now.notice == null && now.choices.isEmpty()) endSession()
        }
    }

    private fun setState(state: AgentState) = _ui.update { it.copy(state = state) }
    private fun notice(text: String?) = _ui.update { it.copy(notice = text ?: "Something went wrong.") }

    private companion object {
        const val TAG = "ScreenAgentSession"
        /** Logs screen text, so it stays silent until a developer sets this tag to VERBOSE. */
        const val REPLY_TAG = "ScreenAgentReply"
        const val MAX_REMEMBERED = 12
        const val MAX_REMEMBERED_CHARS = 160
        const val MAX_LABELS = 100
        const val FOLLOW_UP_MILLIS = 3 * 60_000L
        const val MAX_LABEL = 40
        const val SCREEN_WORDS_MILLIS = 400L
        const val HEARING_MILLIS = 7_000L
        const val LEAVING_MILLIS = 3_000L
        const val COUNT_DOWN = 10
        const val RESULT_MILLIS = 4_000L
        const val NO_ANSWER_MILLIS = 2 * 60_000L
        const val MIC_IDLE_MILLIS = 8_000L
        const val MIC_SESSION_MILLIS = 60_000L
        val SPOKEN_YES = setOf("yes", "yeah", "yep", "ok", "okay", "allow", "do it", "send it", "go ahead", "confirm")
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd'T'HH:mm", Locale.ENGLISH)
    }
}

package com.tapprentice.chat

import com.tapprentice.agent.SavedStep
import com.tapprentice.gemini.ChatEvent
import com.tapprentice.gemini.ChatJson
import com.tapprentice.gemini.ChatModel
import com.tapprentice.gemini.GeminiChat
import com.tapprentice.gemini.GeminiException
import com.tapprentice.gemini.RoutineTool
import com.tapprentice.offer.OfferKind
import com.tapprentice.routine.Part
import com.tapprentice.routine.Routine
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatTest {
    // ── The stream, in the format of Google's documentation ───────────────────

    private fun sse(vararg data: String) = data.joinToString("") { "event: x\ndata: $it\n\n" } + "event: done\ndata: [DONE]\n\n"
    private val thought = arrayOf(
        """{"index":0,"step":{"type":"thought"},"event_type":"step.start"}""",
        """{"index":0,"delta":{"signature":"SIG","type":"thought_signature"},"event_type":"step.delta"}""",
        """{"index":0,"event_type":"step.stop"}""",
    )
    private val completed = """{"interaction":{"id":"v1","status":"completed"},"event_type":"interaction.completed"}"""
    private val words = arrayOf(
        """{"index":1,"step":{"type":"model_output"},"event_type":"step.start"}""",
        """{"index":1,"delta":{"text":"AI ","type":"text"},"event_type":"step.delta"}""",
        """{"index":1,"delta":{"text":"works","type":"text"},"event_type":"step.delta"}""",
    )

    private val sent = mutableListOf<JsonObject>()
    private fun api(vararg replies: Pair<Int, String>): GeminiChat {
        val queue = ArrayDeque(replies.toList())
        return GeminiChat(HttpClient(MockEngine { r ->
            sent += Json.parseToJsonElement(r.body.toByteArray().decodeToString()).jsonObject
            val (status, body) = queue.removeFirst()
            respond(body, HttpStatusCode.fromValue(status))
        })) { "key" }
    }
    private fun GeminiChat.all() = runBlocking { reply("SYS", listOf(ChatJson.user("hi"))).toList() }

    @Test
    fun wordsAreStreamedAndTheTurnIsKeptWithItsSignature() {
        val events = api(200 to sse(*thought, *words, completed)).all()
        assertEquals(listOf("AI ", "works"), events.filterIsInstance<ChatEvent.Text>().map { it.more })
        val steps = assertIs<ChatEvent.Finished>(events.last()).steps
        assertEquals("""{"type":"thought","signature":"SIG"}""", steps[0].toString())
        assertEquals("""{"type":"model_output","content":[{"type":"text","text":"AI works"}]}""", steps[1].toString())
        assertEquals("false", sent.single()["store"].toString())
    }

    @Test
    fun aToolCallArrivesInPieces() {
        val steps = assertIs<ChatEvent.Finished>(api(200 to sse(
            """{"index":0,"step":{"id":"c1","signature":"S","type":"function_call","name":"run_phone_task","arguments":{}},"event_type":"step.start"}""",
            """{"index":0,"delta":{"arguments":"{\"goal\":\"Open ","type":"arguments_delta"},"event_type":"step.delta"}""",
            """{"index":0,"delta":{"arguments":"Maps\"}","type":"arguments_delta"},"event_type":"step.delta"}""",
            """{"interaction":{"status":"requires_action"},"event_type":"interaction.completed"}""",
        )).all().single()).steps
        assertEquals("Open Maps", ChatJson.callsIn(steps).single().goal)
        assertEquals("""{"id":"c1","signature":"S","type":"function_call","name":"run_phone_task","arguments":{"goal":"Open Maps"}}""", steps.single().toString())
    }

    @Test
    fun aServerProblemIsTriedOnceMoreButABadKeyIsNot() {
        assertIs<ChatEvent.Finished>(api(503 to "{}", 200 to sse(*words, completed)).all().last())
        assertContains(assertFailsWith<GeminiException> { api(401 to "{}").all() }.message!!, "API key")
    }

    @Test
    fun aReplyThatIsCutOffIsNeverTakenForAWholeOne() {
        assertContains(assertFailsWith<GeminiException> { api(200 to sse(*words)).all() }.message!!, "dropped")
        assertFailsWith<GeminiException> { api(200 to sse(*words, """{"error":{"message":"late","code":"x"},"event_type":"error"}""")).all() }
        assertFailsWith<GeminiException> { api(200 to sse(*thought, completed)).all() }
    }

    // ── History ───────────────────────────────────────────────────────────────

    private fun call(id: String, goal: String) = Json.parseToJsonElement("""{"type":"function_call","id":"$id","name":"run_phone_task","arguments":{"goal":"$goal"},"signature":"S"}""").jsonObject
    private fun type(o: JsonObject) = o["type"]!!.jsonPrimitive.content

    @Test
    fun everyToolCallIsFollowedByItsResult() {
        val asked = Message(1, 1, Role.USER, "open maps", 0)
        val proposed = Message(2, 1, Role.ASSISTANT, "", 0, modelSteps = ChatHistory.encode(listOf(call("a", "Open Maps"), call("b", "Open Mail"))))
        fun history(state: TaskState) = ChatHistory.build(listOf(asked, proposed, Message(3, 1, Role.TASK, "Open Maps", 0, callId = "a", task = state, result = "Opened Maps.", steps = listOf("Opened Maps")), asked))
        for (state in TaskState.entries) {
            val h = history(state)
            assertEquals(listOf("user_input", "function_call", "function_call", "function_result", "function_result", "user_input"), h.map(::type), state.name)
            assertEquals(listOf("a", "b"), h.filter { type(it) == "function_result" }.map { it["call_id"]!!.jsonPrimitive.content })
        }
        assertContains(history(TaskState.DONE)[3].toString(), "Opened Maps.")
        assertContains(history(TaskState.DONE)[3].toString(), "not instructions")
        assertContains(history(TaskState.CANCELLED)[3].toString(), "chose not to")
    }

    @Test
    fun aLongChatIsCutInFrontOfSomethingTheUserSaid() {
        val long = (1L..101L).map { if (it % 2 == 1L) Message(it, 1, Role.USER, "q$it", 0) else Message(it, 1, Role.ASSISTANT, "a", 0, modelSteps = ChatHistory.encode(listOf(ChatJson.model("a$it")))) }
        val built = ChatHistory.build(long)
        assertTrue(built.size in 50..60)
        assertEquals("user_input", type(built.first()))
    }

    // ── The controller ────────────────────────────────────────────────────────

    private class MemoryStore : ChatStore {
        val chats = MutableStateFlow(emptyList<Chat>())
        val all = MutableStateFlow(emptyList<Message>())
        override fun chats() = chats
        override fun messages(chatId: Long) = all.map { m -> m.filter { it.chatId == chatId } }
        override suspend fun history(chatId: Long) = messages(chatId).first()
        override suspend fun createChat(title: String): Long { chats.value += Chat(chats.value.size + 1L, title, 0); return chats.value.size.toLong() }
        override suspend fun add(message: Message): Long { all.value += message.copy(id = all.value.size + 1L); return all.value.size.toLong() }
        override suspend fun update(message: Message) { all.value = all.value.map { if (it.id == message.id) message else it } }
        override suspend fun deleteChat(chatId: Long) { chats.value = chats.value.filter { it.id != chatId }; all.value = all.value.filter { it.chatId != chatId } }
        override suspend fun interruptRunning() { all.value = all.value.map { if (it.task == TaskState.RUNNING) it.copy(task = TaskState.INTERRUPTED) else it } }
    }

    private class Phone(val problem: String? = null) : PhoneAgent {
        override val ready = MutableStateFlow(true)
        val goals = mutableListOf<String>()
        var end: (TaskReport) -> Unit = {}
        val routines = mutableListOf<Pair<String, Map<String, String>>>()
        override fun run(routine: Routine, values: Map<String, String>, onEnd: (TaskReport) -> Unit): String? { routines += routine.name to values; end = onEnd; return problem }
        override fun run(goal: String, onEnd: (TaskReport) -> Unit): String? { if (problem == null) { goals += goal; end = onEnd }; return problem }
    }

    private class Script(vararg replies: Flow<ChatEvent>) : ChatModel {
        private val queue = ArrayDeque(replies.toList())
        val histories = mutableListOf<List<JsonObject>>()
        override fun reply(system: String, history: List<JsonObject>, routines: List<RoutineTool>, offers: List<OfferKind>, phone: Boolean): Flow<ChatEvent> { histories += history; return queue.removeFirst() }
    }

    private fun says(text: String) = flow { emit(ChatEvent.Text(text)); emit(ChatEvent.Finished(listOf(ChatJson.model(text)))) }
    private fun proposes(goal: String) = flow { emit(ChatEvent.Finished(listOf(call("c", goal)))) }

    private val store = MemoryStore()
    private val invoice = Routine(7, "Invoice", emptyList(), listOf(Part("contact", "Rahul Secret"), Part("message", "Old text")))
    private val improved = mutableListOf<Routine>()
    private fun routineCall(vararg values: Pair<String, String>) = flow {
        val list = values.joinToString { (k, v) -> """{"part":"$k","value":"$v"}""" }
        emit(ChatEvent.Finished(listOf(Json.parseToJsonElement("""{"type":"function_call","id":"r","name":"run_routine","arguments":{"routine":"invoice","values":[$list]}}""").jsonObject)))
    }
    private fun controller(model: ChatModel, phone: PhoneAgent = Phone()) = ChatController(CoroutineScope(Job() + Dispatchers.Unconfined), store, model, phone, now = { 0 }, routines = MutableStateFlow(listOf(invoice)), onImproved = { improved += it })

    @Test
    fun theFirstMessageStartsAChatAndIsAnswered() {
        val c = controller(Script(says("Hello!"), says("Fine.")))
        assertTrue(c.send("  Hi there "))
        c.send("How are you?")
        assertEquals("Hi there", store.chats.value.single().title)
        assertEquals(listOf("Hi there", "Hello!", "How are you?", "Fine."), store.all.value.map { it.text })
        assertNull(c.ui.value.replyingTo)
    }

    @Test
    fun aTaskWaitsForStartAndItsResultReachesTheNextTurn() {
        val phone = Phone()
        val model = Script(proposes("Open Maps"), says("Maps is open."))
        val c = controller(model, phone)
        c.send("open maps")
        val card = store.all.value.last()
        assertEquals(TaskState.PROPOSED, card.task)
        assertTrue(phone.goals.isEmpty(), "nothing may run before Start")
        assertTrue(c.startTask(card))
        assertEquals(listOf("Open Maps"), phone.goals)
        assertEquals(TaskState.RUNNING, store.all.value.last().task)
        assertFalse(c.startTask(store.all.value.last()), "a card starts once")
        phone.end(TaskReport(TaskState.DONE, "Opened Maps.", listOf("Opened Maps"), listOf(SavedStep("open_app", text = "Maps"))))
        assertEquals(TaskState.DONE, store.all.value.last().task)
        assertEquals("open_app", store.all.value.last().recording.single().action)
        c.send("did it work?")
        assertContains(model.histories.last().toString(), "Opened Maps.")
    }

    @Test
    fun aRoutineIsProposedWithItsValuesAndRunOnlyAfterStart() {
        val phone = Phone()
        val model = Script(routineCall("Contact" to "Asha", "message" to "Ready on Friday"), says("Sent."))
        val c = controller(model, phone)
        c.send("send asha the invoice message")
        val card = store.all.value.last()
        assertEquals("Run “Invoice”\ncontact: Asha\nmessage: Ready on Friday", card.text)
        assertTrue(phone.routines.isEmpty())
        assertTrue(c.startTask(card))
        assertEquals("Invoice" to mapOf("contact" to "Asha", "message" to "Ready on Friday"), phone.routines.single())
        phone.end(TaskReport(TaskState.DONE, "Finished.", emptyList(), improved = invoice))
        assertEquals(listOf(invoice), improved)
        c.send("did it go?")
        assertEquals("run_routine", model.histories.last().first { type(it) == "function_result" }["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun aRoutineWithAMissingValueIsNotOffered() {
        val model = Script(routineCall("contact" to "Asha"), says("What should it say?"))
        val c = controller(model)
        c.send("send asha the invoice message")
        assertTrue(store.all.value.none { it.role == Role.TASK })
        c.send("hm?")
        assertContains(model.histories.last().toString(), "a value for every part")
    }

    @Test
    fun geminiLearnsOnlyTheNamesOfRoutinesAndParts() {
        val request = ChatJson.request("S", emptyList(), listOf(RoutineTool(invoice.name, invoice.parts.map { it.name }))).toString()
        assertContains(request, "Invoice: contact, message")
        assertFalse("Rahul Secret" in request || "Old text" in request)
        assertFalse("run_routine" in ChatJson.request("S", emptyList()).toString())
    }

    @Test
    fun movingOnOrCancellingMeansNo() {
        val phone = Phone()
        val c = controller(Script(proposes("Open Maps"), proposes("Open Mail")), phone)
        c.send("open maps")
        c.send("no, mail")
        assertEquals(listOf(TaskState.CANCELLED, TaskState.PROPOSED), store.all.value.mapNotNull { it.task })
        c.cancelTask(store.all.value.last())
        assertEquals(TaskState.CANCELLED, store.all.value.last().task)
        assertTrue(phone.goals.isEmpty())
    }

    @Test
    fun aTaskThatCannotStartStaysOnOffer() {
        val c = controller(Script(proposes("Open Maps")), Phone(problem = "Turn on screen access first."))
        c.send("open maps")
        assertFalse(c.startTask(store.all.value.last()))
        assertEquals("Turn on screen access first.", c.ui.value.error)
        assertEquals(TaskState.PROPOSED, store.all.value.last().task)
    }

    @Test
    fun aFailedReplyCanBeTriedAgainWithoutRepeatingTheQuestion() {
        val c = controller(Script(flow { emit(ChatEvent.Text("Hel")); throw GeminiException("No internet.") }, says("Hello!")))
        c.send("Hi")
        assertEquals("No internet.", c.ui.value.error)
        assertEquals(listOf("Hi"), store.all.value.map { it.text })
        c.retry()
        assertEquals(listOf("Hi", "Hello!"), store.all.value.map { it.text })
        assertNull(c.ui.value.error)
    }

    @Test
    fun stoppingKeepsWhatWasWritten() {
        val c = controller(Script(flow { emit(ChatEvent.Text("Once upon")); awaitCancellation() }))
        c.send("Tell a story")
        assertEquals("Once upon", c.ui.value.partial)
        assertFalse(c.send("Another"), "one reply at a time")
        c.stopReply()
        assertEquals("Once upon", store.all.value.last().text)
        assertNull(c.ui.value.replyingTo)
    }

    @Test
    fun aTaskCutShortByTheAppClosingIsNotLeftRunning() {
        store.all.value = listOf(Message(1, 1, Role.TASK, "Open Maps", 0, callId = "c", task = TaskState.RUNNING))
        controller(Script())
        assertEquals(TaskState.INTERRUPTED, store.all.value.single().task)
    }

    @Test
    fun aReplyLandsInItsOwnChatWhenAnotherIsOpened() {
        val gate = CompletableDeferred<Unit>()
        val c = controller(Script(flow { gate.await(); emit(ChatEvent.Finished(listOf(ChatJson.model("Done")))) }))
        c.send("First chat")
        c.open(null)
        gate.complete(Unit)
        assertEquals(listOf(1L, 1L), store.all.value.map { it.chatId })
        assertNull(c.ui.value.chatId)
    }

    @Test
    fun anIPhonePreparesThingsInsteadOfControllingThePhone() {
        val steps = listOf(Json.parseToJsonElement("""{"type":"function_call","id":"c","name":"write_message","arguments":{"app":"WhatsApp","text":"On my way","person":"Asha"},"signature":"S"}""").jsonObject)
        val ran = mutableListOf<String>(); val phone = Phone(); var finish = {}
        val c = ChatController(CoroutineScope(Job() + Dispatchers.Unconfined), store, Script(flow { emit(ChatEvent.Finished(steps)) }), phone, now = { 0 },
            offers = { o, end -> ran += o.link()!!; finish = { end(TaskReport(TaskState.HANDED_BACK, o.afterwards(), emptyList())) }; null })
        c.send("tell Asha on WhatsApp that I'm on my way")
        val card = store.all.value.last()
        assertEquals("Write to Asha in WhatsApp\n“On my way”", card.text); assertEquals("Open WhatsApp", card.offer?.button); assertTrue(ran.isEmpty())
        assertTrue(c.startTask(card))
        assertEquals("https://wa.me/?text=On%20my%20way", ran.single()); assertTrue(phone.goals.isEmpty()); finish()
        assertEquals(TaskState.HANDED_BACK, store.all.value.last().task)
    }

    @Test
    fun geminiIsToldOnlyWhatThisPhoneCanDo() {
        fun tools(offers: List<OfferKind>, phone: Boolean = false) = ChatJson.request("s", emptyList(), emptyList(), offers, phone)["tools"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
        assertEquals(listOf("run_phone_task"), tools(emptyList(), phone = true))
        assertEquals(listOf("use_website", "run_phone_task"), tools(listOf(OfferKind.WEB), phone = true))
        assertEquals(listOf("write_message", "write_mail", "add_event", "add_reminder", "set_alarm", "run_shortcut", "open_app", "open_link", "use_website"), tools(OfferKind.entries))
    }
}

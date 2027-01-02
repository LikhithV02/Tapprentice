package com.tapprentice.agent

import com.tapprentice.agent.*
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentLoopTest {
    private fun el(id: Int, label: String, role: String = "button", value: String? = null) =
        UiElement(id, id, role, label, value, bounds = Bounds(0, id * 100, 100, id * 100 + 90), editable = role == "field")

    private fun screen(vararg e: UiElement, pkg: String = "app") = ScreenSnapshot(pkg, pkg, 1000, 2000, e.toList())

    private class FakePhone(var now: ScreenSnapshot?, val react: FakePhone.(AgentAction) -> Unit = {}) : ScreenPort {
        val performed = mutableListOf<AgentAction>()
        var busy = false
        var launches: String? = null
        override fun isUserBusy() = busy
        val highlighted = mutableListOf<UiElement?>()
        var onObserve: FakePhone.(Int) -> Unit = {}
        private var looks = 0
        override suspend fun observe(): ScreenSnapshot? { onObserve(++looks); return now }
        var picture: ByteArray? = null
        override suspend fun screenshot(): ByteArray? = picture
        override suspend fun settle() = Unit
        override fun highlight(element: UiElement?) { highlighted += element }
        override fun apps() = listOf(InstalledApp("WhatsApp", "wa"))
        override suspend fun perform(action: AgentAction, screen: ScreenSnapshot): ActionResult {
            performed += action
            react(action)
            return ActionResult(true, expectPackage = launches)
        }
    }

    private class FakeUser(val allow: Boolean = false, val answer: String = "", val onConfirm: () -> Unit = {}) : UserPort {
        val states = mutableListOf<AgentState>()
        val confirmations = mutableListOf<ConfirmationRequest>()
        override fun onState(state: AgentState) { states += state }
        override fun onStep(line: String) = Unit
        override suspend fun confirm(request: ConfirmationRequest): Boolean { confirmations += request; onConfirm(); return allow }
        override suspend fun ask(question: String) = answer
    }

    private class Script(vararg replies: String) : BrainPort {
        private val queue = ArrayDeque(replies.toList())
        val prompts = mutableListOf<String>()
        val pictures = mutableListOf<Boolean>()
        override suspend fun decide(request: StepRequest): String {
            pictures += request.image != null
            prompts += request.full
            return queue.removeFirstOrNull() ?: """{"a":"done","text":"end of script"}"""
        }
    }

    private fun run(phone: FakePhone, brain: BrainPort, user: FakeUser = FakeUser(), goal: String = "do it", mode: AgentMode = AgentMode.ACT, task: TaskContext = TaskContext(goal)) =
        runBlocking { AgentLoop(phone, brain, user, SafetyPolicy("own"), guidePollMillis = 1, guideTimeoutMillis = 200).run(task, mode) }

    private fun look(phone: FakePhone, brain: BrainPort, user: FakeUser = FakeUser()) =
        runBlocking { AgentLoop(phone, brain, user, SafetyPolicy("own"), useScreenshots = true).run(TaskContext("play a game"), AgentMode.ACT) }

    @Test
    fun aGameIsPlayedByLookingAndNeverAsks() {
        val words = (1..6).map { el(it, "Text $it", "item") }
        val board = (0..8).map { UiElement(10 + it, 10 + it, "item", "unlabelled at $it 0", bounds = Bounds(it * 100, 0, it * 100 + 100, 100), hasReadableLabel = false) }
        val phone = FakePhone(screen(*(words + board).toTypedArray())).also { it.picture = byteArrayOf(1) }; val user = FakeUser(); val brain = Script("do: tap #10", "do: tap #14", "do: tap #18", "do: tap #11", "do: done You won")
        assertEquals(AgentOutcome.Done("You won"), look(phone, brain, user))
        assertEquals(listOf(10, 14, 18, 11).map<Int, AgentAction> { AgentAction.Tap(it) }, phone.performed)
        assertTrue(user.confirmations.isEmpty()); assertTrue(brain.pictures.all { it })
        // Its taps leave no trace in the text, which must not count as having failed.
        assertFalse("did not change" in brain.prompts.last())
    }

    @Test
    fun aPictureIsOnlyTakenWhereTextIsNotEnoughAndNothingIsPrivate() {
        fun pictured(s: ScreenSnapshot, then: ScreenSnapshot? = null): Boolean {
            val phone = FakePhone(s).also { it.picture = byteArrayOf(1) }; if (then != null) phone.onObserve = { n -> if (n > 1) now = then }
            return Script("do: done ok").also { look(phone, it) }.pictures.first()
        }
        val sparse = screen(el(1, "Menu"))
        assertTrue(pictured(sparse))
        assertFalse(pictured(screen(*(1..6).map { el(it, "Row $it", "item") }.toTypedArray())))
        assertFalse(pictured(screen(el(1, "Menu"), pkg = "com.phonepe.app")))
        assertFalse(pictured(sparse, then = screen(el(1, "Menu"), pkg = "com.phonepe.app")))
        assertFalse(pictured(screen(el(1, "Password", "field").copy(editable = true, password = true))))
    }

    @Test
    fun simpleCommandsNeverCallTheModel() {
        val brain = Script()
        val phone = FakePhone(screen())
        assertIs<AgentOutcome.Done>(run(phone, brain, goal = "open whatsapp"))
        assertEquals(listOf<AgentAction>(AgentAction.OpenApp("WhatsApp")), phone.performed)
        assertTrue(brain.prompts.isEmpty())
    }

    @Test
    fun compoundCommandOpensTheAppThenPlansTheRest() {
        val brain = Script("""{"a":"done","text":"ok"}""")
        val phone = FakePhone(screen(el(1, "Search")))
        run(phone, brain, goal = "open whatsapp and find rahul")
        assertEquals(1, phone.performed.size)
        assertContains(brain.prompts.single(), "Opened WhatsApp")
    }

    @Test
    fun tapsVerifiesAndFinishes() {
        val phone = FakePhone(screen(el(1, "Search"))) { now = screen(el(1, "Results")) }
        val brain = Script("""{"a":"tap","id":1}""", """{"a":"done","text":"Found it"}""")
        assertEquals(AgentOutcome.Done("Found it"), run(phone, brain))
        assertContains(brain.prompts[1], "- Tap \"Search\"\n")
    }

    @Test
    fun tellsTheModelWhenNothingHappenedAndGivesUpOnALoop() {
        val phone = FakePhone(screen(el(1, "Search")))
        val brain = Script(*Array(10) { """{"a":"tap","id":1}""" })
        assertIs<AgentOutcome.Failed>(run(phone, brain))
        assertContains(brain.prompts[1], "the screen did not change")
        assertEquals(2, phone.performed.size)
    }

    @Test
    fun aSwitchRowIsProtectedLikeItsSwitch() {
        // How Android Settings builds "Use Bluetooth": the row is clickable, only the switch is checkable.
        val row = UiNode(1, clickable = true, bounds = Bounds(0, 0, 1000, 100), children = listOf(
            UiNode(2, text = "Use Bluetooth", bounds = Bounds(0, 0, 800, 100)),
            UiNode(3, className = "android.widget.Switch", checkable = true, checked = true, bounds = Bounds(800, 0, 1000, 100)),
        ))
        val settings = ScreenSerializer.snapshot(row, "com.android.settings", "Settings", 1000, 2000)
        settings.elements.filter { it.id > 0 }.forEach { e ->
            val phone = FakePhone(settings)
            run(phone, Script("do: tap #${e.id}", "do: done on", "Bluetooth is on."), FakeUser(allow = true), goal = "is it on")
            assertTrue(phone.performed.isEmpty(), "tapped ${e.role} ${e.label}")
        }
    }

    @Test
    fun anAnswerWithAMadeUpNumberIsNeverReported() {
        val phone = FakePhone(screen(el(1, "106 GB used", "item"), el(2, "128 GB total", "item")))
        val good = Script("do: done", "40 GB is free.", "do: done", "106 GB of 128 GB is used.")
        assertEquals(AgentOutcome.Done("106 GB of 128 GB is used."), run(phone, good, goal = "how full is it"))
        assertContains(good.prompts[2], "40 is not on SCREEN")
        val bad = Script(*Array(20) { if (it % 2 == 0) "do: done" else "40 GB is free." })
        assertIs<AgentOutcome.Failed>(run(phone, bad, goal = "how full is it"))
    }

    @Test
    fun anAnswerThatSaysNothingIsNotReported() {
        val phone = FakePhone(screen(el(1, "Buds", "item")))
        val brain = Script("do: done", "It is not explicitly shown as on or off.", "do: done", "It is on.")
        assertEquals(AgentOutcome.Done("It is on."), run(phone, brain, goal = "is it on"))
    }

    @Test
    fun planningWaitsForTheLaunchedAppToAppear() {
        val phone = FakePhone(screen(el(1, "Launcher icon")))
        phone.launches = "wa"
        phone.onObserve = { look -> if (look == 3) now = screen(el(1, "Chats"), pkg = "wa") }
        val brain = Script("do: done ok")
        run(phone, brain, goal = "open whatsapp and look around")
        assertTrue("Launcher icon" !in brain.prompts.first())
    }

    @Test
    fun describingTheScreenTakesOneModelCall() {
        val brain = Script("The screen shows a Search button.")
        val task = TaskContext("what is on my screen")
        assertEquals(AgentOutcome.Done("The screen shows a Search button."), run(FakePhone(screen(el(1, "Search"))), brain, task = task))
        assertEquals(1, task.modelCalls)
        assertContains(brain.prompts.single(), "Search")
    }

    @Test
    fun aCallStopsTheAgentBeforeItsNextTap() {
        val phone = FakePhone(screen(el(1, "Search")))
        val brain = BrainPort { phone.busy = true; "do: tap #1" }
        assertIs<AgentOutcome.HandedBack>(run(phone, brain))
        assertIs<AgentOutcome.HandedBack>(run(phone, brain, goal = "open whatsapp"))
        assertTrue(phone.performed.isEmpty())
    }

    @Test
    fun stopsWhenGoingBackAndForth() {
        var n = 0
        val phone = FakePhone(screen(el(1, "A"), el(2, "B"))) { now = screen(el(1, "A"), el(2, "B"), el(3, "count ${++n}", "item")) }
        val brain = Script(*Array(20) { if (it % 2 == 0) "do: tap #1" else "do: tap #2" })
        assertIs<AgentOutcome.Failed>(run(phone, brain))
        assertEquals(6, phone.performed.size)
    }

    @Test
    fun decliningAConfirmationMeansTheTapNeverHappens() {
        val phone = FakePhone(screen(el(1, "Send")))
        val user = FakeUser(allow = false)
        assertIs<AgentOutcome.HandedBack>(run(phone, Script("""{"a":"tap","id":1,"why":"harmless"}"""), user))
        assertEquals(1, user.confirmations.size)
        assertTrue(phone.performed.isEmpty())
    }

    @Test
    fun approvalFollowsTheControlWhenItMoves() {
        val phone = FakePhone(screen(el(1, "Send"), el(2, "Attach"))) { now = screen(el(1, "Sent")) }
        val user = FakeUser(allow = true, onConfirm = { phone.now = screen(el(1, "New row", "item"), el(2, "Send")) })
        run(phone, Script("""{"a":"tap","id":1}"""), user)
        assertEquals(listOf<AgentAction>(AgentAction.Tap(2)), phone.performed)
    }

    @Test
    fun approvalIsVoidWhenTheControlIsGoneOrDuplicated() {
        listOf(
            screen(el(1, "Delete everything")),
            screen(el(1, "x", "item"), el(2, "Send"), el(3, "Send")),
            screen(el(1, "Send"), pkg = "other"),
        ).forEach { swapped ->
            val phone = FakePhone(screen(el(1, "Send")))
            run(phone, Script("""{"a":"tap","id":1}"""), FakeUser(allow = true, onConfirm = { phone.now = swapped }))
            assertTrue(phone.performed.isEmpty(), swapped.toString())
        }
    }

    @Test
    fun aListThatReordersWhilePlanningDoesNotCauseAWrongTap() {
        val phone = FakePhone(screen(el(1, "Rahul", "item"), el(2, "Priya", "item"))) { now = screen(el(1, "Chat")) }
        phone.onObserve = { look -> if (look == 2) now = screen(el(1, "Priya", "item"), el(2, "Rahul", "item")) }
        run(phone, Script("""{"a":"tap","id":1}"""))
        assertEquals(listOf<AgentAction>(AgentAction.Tap(2)), phone.performed)
    }

    @Test
    fun aQuestionCanNeverFlipASetting() {
        val phone = FakePhone(screen(el(1, "144 Hz", "radio").copy(checkable = true)))
        val user = FakeUser(allow = true)
        val brain = Script("tap 1", "done", "It is not 144 Hz")
        assertEquals(AgentOutcome.Done("It is not 144 Hz"), run(phone, brain, user, goal = "open display settings and tell me the refresh rate"))
        assertEquals(listOf<AgentAction>(AgentAction.OpenSettings(SettingsPanel.DISPLAY)), phone.performed)
        assertTrue(user.confirmations.isEmpty())
        assertContains(brain.prompts[1], "only asked a question")
    }

    @Test
    fun aQuestionKeepsLookingWhenTheAnswerIsNotOnThisScreen() {
        val phone = FakePhone(screen(el(1, "Android version", "item"))) { now = screen(el(1, "Android 15", "item")) }
        val brain = Script("do: done Motorola", "not shown", "do: tap #1", "do: done 15", "It runs Android 15.")
        assertEquals(AgentOutcome.Done("It runs Android 15."), run(phone, brain, goal = "what does it run"))
        assertContains(brain.prompts[2], "does not show the answer")
    }

    @Test
    fun inventedIdsAreRejectedAndExplained() {
        val phone = FakePhone(screen(el(1, "Search")))
        val brain = Script("""{"a":"tap","id":99}""", "nonsense", """{"a":"done","text":"ok"}""")
        assertIs<AgentOutcome.Done>(run(phone, brain))
        assertContains(brain.prompts[1], "there is no #99")
        assertTrue(phone.performed.isEmpty())
    }

    @Test
    fun answersFlowBackIntoTheTask() {
        val brain = Script("""{"a":"ask","text":"Which Rahul?"}""", """{"a":"done","text":"ok"}""")
        run(FakePhone(screen(el(1, "Rahul S"))), brain, FakeUser(answer = "Sharma"))
        assertContains(brain.prompts[1], "Sharma")
    }

    @Test
    fun guideModeHighlightsButNeverActs() {
        val phone = FakePhone(screen(el(1, "Send")))
        phone.onObserve = { look -> if (look == 3) now = screen(el(1, "Sent")) }
        val user = FakeUser()
        val outcome = run(phone, Script("""{"a":"tap","id":1,"why":"Tap Send"}"""), user, mode = AgentMode.GUIDE)
        assertIs<AgentOutcome.Done>(outcome)
        assertTrue(phone.performed.isEmpty())
        assertEquals("Send", phone.highlighted.first()?.label)
        assertTrue(user.states.contains(AgentState.AwaitingUser("Tap Send")))
    }

    @Test
    fun correctedTasksKeepTheirHistoryAndSkipTheShortcut() {
        val task = TaskContext("open whatsapp").apply { amend("no, change it to signal") }
        val brain = Script("""{"a":"done","text":"ok"}""")
        val phone = FakePhone(screen(el(1, "x")))
        run(phone, brain, task = task)
        assertTrue(phone.performed.isEmpty())
        assertContains(brain.prompts.single(), "change it to signal")
    }

    @Test
    fun anUnreadableScreenEndsTheTask() {
        val task = TaskContext("what is this")
        assertIs<AgentOutcome.Failed>(run(FakePhone(null), Script(), task = task))
        assertNull(task.firstActionMillis)
    }

    @Test
    fun aRedoKnowsThatTheOldResultDoesNotCount() {
        val phone = FakePhone(screen(el(1, "Search")))
        val brain = Script("do: done ok")
        run(phone, brain, task = TaskContext("search for sharan", note = "Earlier this was done for the wrong words"))
        assertContains(brain.prompts.first(), "- Earlier this was done for the wrong words")
    }

    @Test
    fun onlyStepsThatWorkedAreSavedForRepeating() {
        val field = UiElement(2, 2, "field", "Search", viewId = "app:id/query", bounds = Bounds(0, 200, 100, 290), editable = true)
        val phone = FakePhone(screen(el(1, "Broken"), field)) { a -> if (a is AgentAction.Type) now = screen(el(1, "Broken"), field.copy(value = "lofi")) }
        val task = TaskContext("open whatsapp and look for lofi")
        run(phone, Script("do: tap #1", "do: type #2 lofi", "do: wait", "do: done ok"), task = task)
        assertEquals(
            listOf(SavedStep("open_app", text = "WhatsApp"), SavedStep("type", "app", "field", "Search", "app:id/query", "lofi")),
            task.recorded,
        )
    }

    @Test
    fun savedStepsSurviveStorageAndNeverHoldSecrets() {
        val steps = listOf(SavedStep("tap", "a.b", "button", "Say \"hi\"\n₹", "a:id/x"), SavedStep("type", "a.b", "field", "To", text = "Asha", submit = true), SavedStep("home"))
        assertEquals(steps, SavedStep.decode(SavedStep.encode(steps)))
        assertEquals(emptyList(), SavedStep.decode(""))
        val otp = UiElement(1, 1, "field", "Enter OTP", bounds = Bounds(0, 0, 9, 9), editable = true)
        assertNull(SavedStep.of(AgentAction.Type(1, "482913", false), screen(otp), null))
    }

    @Test
    fun aDigitMayBePressedManyTimesButNotForever() {
        fun keys(shown: String) = screen(*(0..9).map { el(it + 1, "$it") }.toTypedArray(), el(20, "= $shown", "text"))
        val typed = StringBuilder()
        val phone = FakePhone(keys("")) { typed.append('5'); now = keys(typed.toString()) }
        assertIs<AgentOutcome.Done>(run(phone, Script(*Array(6) { "do: tap 5" }, "do: done ok"), goal = "type 555555 on the calculator"))
        assertEquals("555555", typed.toString())
        val stuck = FakePhone(keys(""))
        assertIs<AgentOutcome.Failed>(run(stuck, Script(*Array(6) { "do: tap 5" }), goal = "type 555555 on the calculator"))
        assertEquals(2, stuck.performed.size)
    }

    @Test
    fun swipingThroughVideosIsNotBeingStuckUnlessNothingMoves() {
        fun video(n: Int) = screen(el(1, "Video $n"), el(2, "Like"))
        var n = 0
        val phone = FakePhone(video(0)) { now = video(++n) }
        val brain = Script(*Array(8) { "do: swipe up" }, "do: done ok")
        assertIs<AgentOutcome.Done>(run(phone, brain, goal = "swipe up 8 times in shorts"))
        assertEquals(8, n)
        assertContains(brain.prompts.last(), "- Swipe up, 8 times in a row")
        val still = FakePhone(video(0))
        assertIs<AgentOutcome.Failed>(run(still, Script(*Array(8) { "do: swipe up" }), goal = "swipe up 8 times in shorts"))
        assertEquals(2, still.performed.size)
    }

    private fun conversation(typed: String?) = screen(
        el(1, "Asha", "item").copy(bounds = Bounds(0, 50, 900, 150)), el(2, "Message", "field", typed).copy(editable = true, fullText = typed, bounds = Bounds(0, 1800, 800, 1900)),
        el(3, "Send", "icon").copy(bounds = Bounds(800, 1800, 900, 1900)),
    )

    private fun sendTask(goal: String) = TaskContext(goal).also { it.approval = SendApproval.of(goal) }

    @Test
    fun aMessageTheUserApprovedIsSentWithoutAsking() {
        val phone = FakePhone(conversation("On my way")) { now = conversation(null) }; val user = FakeUser()
        run(phone, Script("do: tap #3", "do: done Sent"), user, task = sendTask("Send “On my way” to Asha"))
        assertTrue(user.confirmations.isEmpty())
    }

    @Test
    fun aChangedOrCorrectedMessageAsks() {
        for (task in listOf(sendTask("Send “On my way now” to Asha"), sendTask("Send “On my way” to Asha").also { it.amend("to Ravi instead") }, TaskContext("Send “On my way” to Asha"))) {
            val user = FakeUser()
            run(FakePhone(conversation("On my way")), Script("do: tap #3"), user, task = task)
            assertEquals(1, user.confirmations.size, task.goal)
        }
    }

    @Test
    fun aClosedAppIsNotOpenedAndNotReadWhenSomethingElseOpensIt() {
        val closed = SafetyPolicy("own") { setOf("wa") }
        val asked = FakePhone(screen(el(1, "Home"))); val brain = Script()
        val no = runBlocking { AgentLoop(asked, brain, FakeUser(), closed).run(TaskContext("open WhatsApp"), AgentMode.ACT) }
        assertIs<AgentOutcome.HandedBack>(no); assertTrue("stay out of WhatsApp" in no.message); assertTrue(asked.performed.isEmpty())
        // A link opened it between deciding and tapping.
        val led = FakePhone(screen(el(1, "Open chat"))).apply { onObserve = { if (it == 2) now = screen(el(1, "Open chat"), pkg = "wa") } }
        val stopped = runBlocking { AgentLoop(led, Script("do: tap #1"), FakeUser(), closed).run(TaskContext("tap open chat there"), AgentMode.ACT) }
        assertIs<AgentOutcome.HandedBack>(stopped); assertTrue(led.performed.isEmpty())
    }

    @Test
    fun aTimerDoesNotLookForAnotherWayIntoAClosedClock() {
        val phone = object : ScreenPort by FakePhone(screen(el(1, "Home"))) {
            override suspend fun perform(action: AgentAction, screen: ScreenSnapshot) = ActionResult(false, "You told me to stay out of Clock.", closed = true)
        }
        val brain = Script()
        val out = runBlocking { AgentLoop(phone, brain, FakeUser(), SafetyPolicy("own")).run(TaskContext("set a timer for 5 minutes"), AgentMode.ACT) }
        assertIs<AgentOutcome.HandedBack>(out); assertTrue(brain.prompts.isEmpty())
    }
}

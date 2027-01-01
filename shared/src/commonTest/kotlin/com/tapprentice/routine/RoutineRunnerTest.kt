package com.tapprentice.routine

import com.tapprentice.agent.ActionResult
import com.tapprentice.agent.AgentAction
import com.tapprentice.agent.AgentOutcome
import com.tapprentice.agent.AgentState
import com.tapprentice.agent.Bounds
import com.tapprentice.agent.BrainPort
import com.tapprentice.agent.ConfirmationRequest
import com.tapprentice.agent.InstalledApp
import com.tapprentice.agent.SafetyPolicy
import com.tapprentice.agent.SavedStep
import com.tapprentice.agent.ScreenPort
import com.tapprentice.agent.ScreenSnapshot
import com.tapprentice.agent.StepRequest
import com.tapprentice.agent.UiElement
import com.tapprentice.agent.UserPort
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoutineRunnerTest {
    private fun e(id: Int, label: String, role: String = "item", viewId: String? = null, value: String? = null, checked: Boolean = false) =
        UiElement(id, id, role, label, value, viewId, Bounds(0, id * 100, 1000, id * 100 + 90), editable = role == "field", scrollable = role == "list", checkable = role == "switch", checked = checked)

    private fun screen(pkg: String, vararg e: UiElement) = ScreenSnapshot(pkg, pkg, 1000, 2000, e.toList())

    /** [react] moves the phone from one screen to the next. */
    private class Phone(var now: ScreenSnapshot?, val react: Phone.(AgentAction, UiElement?) -> Unit) : ScreenPort {
        val done = mutableListOf<String>()
        override suspend fun observe() = now
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun settle() = Unit
        override fun highlight(element: UiElement?) = Unit
        override fun apps() = listOf(InstalledApp("Chat", "chat"), InstalledApp("PhonePe", "com.phonepe.app"), InstalledApp("Settings", "settings"))
        override suspend fun perform(action: AgentAction, screen: ScreenSnapshot): ActionResult {
            val target = action.targetId?.let(screen::element)
            done += action::class.simpleName + (target?.let { " ${it.label.substringBefore(" · ")}" } ?: "") + ((action as? AgentAction.Type)?.let { " = ${it.text}" } ?: "")
            react(action, target)
            return ActionResult(true)
        }
    }

    private class User(val allow: Boolean = true) : UserPort {
        val asked = mutableListOf<ConfirmationRequest>()
        override fun onState(state: AgentState) = Unit
        override fun onStep(line: String) = Unit
        override suspend fun confirm(request: ConfirmationRequest): Boolean { asked += request; return allow }
        override suspend fun ask(question: String) = ""
    }

    private class Brain(vararg replies: String) : BrainPort {
        private val queue = ArrayDeque(replies.toList())
        val requests = mutableListOf<StepRequest>()
        override suspend fun decide(request: StepRequest): String { requests += request; return queue.removeFirstOrNull() ?: "do: fail no idea" }
    }

    private val routine = Routine(
        name = "Invoice", parts = listOf(Part("contact", "Rahul"), Part("message", "It is ready")),
        steps = listOf(
            SavedStep("open_app", "chat", text = "Chat"), SavedStep("tap", "chat", "item", "Rahul · See you · 10:32"),
            SavedStep("type", "chat", "field", "Message", "c:id/entry", "It is ready"), SavedStep("tap", "chat", "icon", "Send", "c:id/send"),
        ),
    )
    private val asha = mapOf("contact" to "Asha", "message" to "Ready on Friday")

    private val home = screen("home", e(1, "Chat"))
    private fun people(vararg names: String) = screen("chat", *names.mapIndexed { i, n -> e(i + 1, "$n · hello · 09:00") }.toTypedArray(), e(40, "people", "list"))
    private fun talk(text: String? = null, sendLabel: String = "Send") = screen("chat", e(1, "Message", "field", "c:id/entry", text), e(2, sendLabel, "icon", "c:id/send"), e(3, text ?: "No messages"))

    private fun chat(list: ScreenSnapshot = people("Rahul", "Asha"), sendLabel: String = "Send") = Phone(home) { a, t ->
        when {
            a is AgentAction.OpenApp -> now = list
            a is AgentAction.Tap && now == list -> now = talk(sendLabel = sendLabel)
            a is AgentAction.Type -> now = talk(a.text, sendLabel)
            a is AgentAction.Tap && t?.viewId == "c:id/send" -> now = talk(null, sendLabel).let { it.copy(elements = it.elements + e(9, "Sent")) }
        }
    }

    private fun run(phone: Phone, brain: Brain = Brain(), user: User = User(), r: Routine = routine, values: Map<String, String> = asha) =
        runBlocking { RoutineRunner(phone, brain, user, SafetyPolicy("own"), waitGap = 1).run(r, values) }

    @Test
    fun aFamiliarAppNeedsNoModelAndSendingStillAsks() {
        val phone = chat(); val brain = Brain(); val user = User()
        val result = run(phone, brain, user)
        assertIs<AgentOutcome.Done>(result.outcome)
        assertEquals(listOf("OpenApp", "Tap Asha", "Type Message = Ready on Friday", "Tap Send"), phone.done)
        assertTrue(brain.requests.isEmpty())
        assertContains(user.asked.single().reason, "contact: Asha")
        assertContains(user.asked.single().reason, "message: Ready on Friday")
        assertNull(result.improved)
    }

    @Test
    fun refusingToSendEndsTheRunAndSaysWhatWasDone() {
        val phone = chat()
        val outcome = assertIs<AgentOutcome.HandedBack>(run(phone, user = User(allow = false)).outcome)
        assertTrue("Tap Send" !in phone.done)
        assertContains(outcome.message, "step 4")
        assertContains(outcome.message, "Type “Ready on Friday”")
    }

    @Test
    fun twoPeopleWithOneNameAreNeverGuessedBetween() {
        val phone = chat(people("Asha", "Asha", "Rahul"))
        val brain = Brain("do: fail There are two people called Asha")
        val outcome = assertIs<AgentOutcome.Failed>(run(phone, brain).outcome)
        assertContains(outcome.message, "two people")
        assertEquals(listOf("OpenApp"), phone.done.filter { it != "Scroll" })
    }

    @Test
    fun aNameFurtherDownIsScrolledTo() {
        val top = people("Rahul", "Meera"); val bottom = people("Zoya", "Asha")
        val phone = Phone(home) { a, _ ->
            when {
                a is AgentAction.OpenApp -> now = top
                a is AgentAction.Scroll -> now = bottom
                a is AgentAction.Tap && now == bottom -> now = talk()
                a is AgentAction.Type -> now = talk(a.text)
            }
        }
        assertIs<AgentOutcome.Done>(run(phone).outcome)
        assertEquals(listOf("OpenApp", "Scroll", "Tap Asha"), phone.done.take(3))
    }

    @Test
    fun anAppLeftDeepInsideIsBackedOutOf() {
        val phone = Phone(home) { a, _ ->
            when {
                a is AgentAction.OpenApp -> now = screen("chat", e(1, "Group info"))
                a == AgentAction.Back -> now = people("Asha")
                a is AgentAction.Tap && now == people("Asha") -> now = talk()
                a is AgentAction.Type -> now = talk(a.text)
            }
        }
        assertIs<AgentOutcome.Done>(run(phone).outcome)
        assertContains(phone.done, "Back")
    }

    @Test
    fun theModelHelpsWithOneStepAndTheWayIsOffered() {
        val phone = chat(sendLabel = "Deliver").also { }
        val renamed = routine.copy(steps = routine.steps.dropLast(1) + SavedStep("tap", "chat", "icon", "Send", "c:id/old"))
        val brain = Brain("do: tap #2", "do: done ok"); val user = User()
        val result = run(phone, brain, user, renamed)
        assertIs<AgentOutcome.Done>(result.outcome)
        assertEquals(listOf(4), result.helped)
        assertEquals("Tap “Send”", brain.requests.first().goal)
        val improved = assertNotNull(result.improved)
        assertEquals("Deliver", improved.steps.last().label)
        assertEquals(renamed.steps.dropLast(1), improved.steps.dropLast(1))
    }

    @Test
    fun withoutGeminiItStillSaysHowFarItGot() {
        val outcome = runBlocking {
            RoutineRunner(chat(people("Rahul")), { error("No internet.") }, User(), SafetyPolicy("own"), waitGap = 1).run(routine, asha).outcome
        }
        assertIs<AgentOutcome.Failed>(outcome)
        listOf("step 2", "Tap “Asha”", "No internet.", "Already done: Open Chat").forEach { assertContains(outcome.message, it) }
    }

    @Test
    fun theNewWayKeepsThePartsThatChange() {
        val done = SavedStep("type", "chat", "field", "Say something", text = "Ready on Friday")
        assertEquals("It is ready", routine.emptied(done, asha).text)
        assertEquals("Rahul", routine.emptied(SavedStep("tap", label = "Asha"), asha).label)
    }

    @Test
    fun theUserIsWarnedBeforeSendingWhenTheWayThereWasWorkedOut() {
        val other = screen("chat", e(1, "Friends"), e(2, "Ash"))
        val phone = Phone(home) { a, _ ->
            when {
                a is AgentAction.OpenApp -> now = other
                a is AgentAction.Tap && now == other -> now = talk()
                a is AgentAction.Type -> now = talk(a.text)
            }
        }
        val user = User()
        assertIs<AgentOutcome.Done>(run(phone, Brain("do: tap #2"), user).outcome)
        assertContains(user.asked.last().reason, "check that this is the right place")
    }

    @Test
    fun aSwitchThatIsAlreadyRightIsLeftAlone() {
        fun wifi(on: Boolean) = screen("settings", e(1, "Wi-Fi", "switch", checked = on))
        val turnOn = Routine(name = "Wi-Fi", parts = emptyList(), steps = listOf(SavedStep("set", "settings", "switch", "Wi-Fi", state = "on")))
        val already = Phone(wifi(true)) { _, _ -> }
        assertIs<AgentOutcome.Done>(run(already, r = turnOn).outcome)
        assertTrue(already.done.isEmpty())
        val off = Phone(wifi(false)) { _, _ -> now = wifi(true) }
        assertIs<AgentOutcome.Done>(run(off, r = turnOn).outcome)
        assertEquals(listOf("Tap Wi-Fi"), off.done)
    }

    @Test
    fun aPaymentPageOrAMissingAppEndsTheRun() {
        val paying = Phone(home) { a, _ -> if (a is AgentAction.OpenApp) now = screen("chat", e(1, "Order total: ₹90"), e(2, "Proceed to pay", "button"), e(3, "Asha")) }
        assertIs<AgentOutcome.HandedBack>(run(paying).outcome)
        assertEquals(listOf("OpenApp"), paying.done)
        val absent = Phone(home) { _, _ -> }
        assertContains(run(absent, r = routine.copy(steps = listOf(SavedStep("open_app", "x.y", text = "Nowhere")))).outcome.message, "not on this phone")
        val pay = Phone(home) { _, _ -> }
        assertIs<AgentOutcome.HandedBack>(run(pay, r = routine.copy(steps = listOf(SavedStep("open_app", "com.phonepe.app", text = "PhonePe")))).outcome)
        assertTrue(absent.done.isEmpty() && pay.done.isEmpty())
    }

    @Test
    fun aPressIsNeverRepeatedBecauseTheScreenLooksTheSame() {
        val phone = Phone(people("Asha")) { _, _ -> }
        run(phone, r = routine.copy(steps = listOf(routine.steps[1])))
        assertEquals(listOf("Tap Asha"), phone.done)
    }

    @Test
    fun aPageTitleIsNotTakenForTheButtonThatLeadsThere() {
        val main = screen("settings", e(1, "Sound · Volume"), e(2, "Display · Dark theme"))
        val page = screen("settings", e(0, "Display", "text"), e(1, "Dark theme", "switch", checked = true))
        val phone = Phone(page) { a, t ->
            when {
                a == AgentAction.Back -> now = main
                t?.label?.startsWith("Display") == true -> now = page
                t?.label == "Dark theme" -> now = screen("settings", e(0, "Display", "text"), e(1, "Dark theme", "switch"))
            }
        }
        val light = Routine(name = "Light", parts = emptyList(), steps = listOf(
            SavedStep("open_app", "settings", text = "Settings"), SavedStep("tap", "settings", "item", "Display · Dark theme"), SavedStep("set", "settings", "switch", "Dark theme", state = "off"),
        ))
        assertIs<AgentOutcome.Done>(run(phone, r = light).outcome)
        assertEquals(listOf("OpenApp", "Back", "Tap Display", "Tap Dark theme"), phone.done)
    }

    // ── Matching ──────────────────────────────────────────────────────────────

    @Test
    fun controlsAreFoundByWhatTheyAre() {
        fun find(step: SavedStep, vararg e: UiElement) = StepMatcher.find(step, screen("chat", *e))?.id
        val rahul = routine.steps[1]
        assertEquals(2, find(rahul, e(1, "Meera · hi"), e(2, "Rahul · something else · 11:00")))
        assertEquals(1, find(rahul, e(1, "3 unread · Rahul · hi")))
        assertNull(find(rahul, e(1, "Rahul Sharma · hi")), "a longer name is someone else")
        assertNull(StepMatcher.find(rahul, screen("other", e(1, "Rahul"))), "the same words in another app are not the same thing")
        val send = routine.steps[3]
        assertEquals(2, find(send, e(1, "Send", "text", viewId = "c:id/title").copy(id = 0), e(2, "Send", "button", viewId = "c:id/new")))
        assertNull(find(send, e(1, "Delete", "icon", viewId = "c:id/send")), "the same place with another name is not trusted")
        assertEquals(1, find(routine.steps[2], e(1, "Type a message", "field", viewId = "c:id/entry")))
        assertEquals(1, find(SavedStep("tap", "chat", "icon", "new chat", "c:id/new_chat"), e(1, "new chat", "icon", viewId = "c:id/new_chat")))
    }

    /** A conversation that says above the messages whose it is. */
    private fun named(title: String, list: ScreenSnapshot = people("Rahul", "Asha")) = Phone(home) { a, t ->
        fun open(text: String?) = talk(text).let { s -> s.copy(elements = s.elements.map { it.copy(bounds = Bounds(0, 1000 + it.id * 100, 1000, 1090 + it.id * 100)) } + e(0, title, "text").copy(bounds = Bounds(0, 100, 1000, 190))).withFullText() }
        when {
            a is AgentAction.OpenApp -> now = list
            a is AgentAction.Tap && now == list -> now = open(null)
            a is AgentAction.Type -> now = open(a.text)
            a is AgentAction.Tap && t?.viewId == "c:id/send" -> now = open(null).let { it.copy(elements = it.elements + e(9, "Sent")) }
        }
    }
    private fun ScreenSnapshot.withFullText() = copy(elements = elements.map { if (it.editable) it.copy(fullText = it.value) else it })

    @Test
    fun whatTheUserAgreedToIsSentWithoutAskingAgain() {
        val phone = named("Asha"); val user = User(allow = false)
        assertIs<AgentOutcome.Done>(run(phone, user = user).outcome)
        assertEquals("Tap Send", phone.done.last()); assertTrue(user.asked.isEmpty())
    }

    @Test
    fun theWrongConversationStillAsks() {
        val phone = named("Rahul"); val user = User(allow = false)
        assertIs<AgentOutcome.HandedBack>(run(phone, user = user).outcome)
        assertEquals(1, user.asked.size); assertTrue("Tap Send" !in phone.done)
    }

    @Test
    fun aSecondMessageInTheSameRunAsks() {
        val twice = routine.copy(steps = routine.steps + routine.steps.takeLast(2)); val user = User()
        val phone = named("Asha")
        assertIs<AgentOutcome.Done>(run(phone, user = user, r = twice).outcome)
        assertEquals(1, user.asked.size)
    }
}

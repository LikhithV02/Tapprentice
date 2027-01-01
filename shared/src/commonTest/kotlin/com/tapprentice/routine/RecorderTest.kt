package com.tapprentice.routine

import com.tapprentice.agent.Bounds
import com.tapprentice.agent.SafetyPolicy
import com.tapprentice.agent.SavedStep
import com.tapprentice.agent.ScreenSnapshot
import com.tapprentice.agent.UiElement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecorderTest {
    private val policy = SafetyPolicy("own")
    private val recorder = Recorder(policy::offLimits) { it == "home" }

    /** Each element is a row 100 high, so [row] n is at y = n * 100 + 50. */
    private fun e(row: Int, label: String, role: String = "button", id: Int = row + 1, viewId: String? = null, value: String? = null, focused: Boolean = false, checked: Boolean = false, readable: Boolean = true) =
        UiElement(id, row, role, label, value, viewId, Bounds(0, row * 100, 1000, row * 100 + 100), editable = role == "field", checkable = role in setOf("switch", "radio"),
            checked = checked, focused = focused, hasReadableLabel = readable, fullText = value)

    private fun screen(pkg: String, vararg e: UiElement) = ScreenSnapshot(pkg, pkg.uppercase(), 1000, 2000, e.toList())
    private fun tap(row: Int, on: ScreenSnapshot, long: Boolean = false) = recorder.touch(Touch.Tap(500, row * 100 + 50, long), on)
    private fun steps(last: ScreenSnapshot) = recorder.finish(last).map { it.step }
    private val home = screen("home", e(0, "Chat"), e(1, "Maps"))

    @Test
    fun sendingAMessageBecomesPlainSteps() {
        val list = screen("chat", e(0, "Rahul · See you · 10:32", "item"))
        fun talk(text: String?, focused: Boolean = true) = screen("chat", e(0, "Message", "field", viewId = "c:id/entry", value = text, focused = focused), e(1, "Send", "icon"))
        tap(0, home)
        tap(0, list)
        tap(0, talk(null, focused = false))
        listOf("Y", "Your", "Your invoise", "Your invoice is ready").forEach { recorder.look(talk(it)) }
        tap(1, talk("Your invoice is ready"))
        assertEquals(
            listOf("Open CHAT", "Tap “Rahul”", "Type “Your invoice is ready” in “Message”", "Tap “Send”"),
            steps(talk(null)).map { it.inWords() },
        )
    }

    @Test
    fun theKeyboardsOwnEnterKeyIsNoticed() {
        fun search(text: String?) = screen("web", e(0, "Search", "field", value = text, focused = true))
        recorder.look(search(null)); recorder.look(search("lo")); recorder.look(search("lofi"))
        recorder.look(screen("web", e(0, "Results")))
        val typed = steps(screen("web", e(0, "Results"))).single()
        assertEquals("lofi" to true, typed.text to typed.submit)
    }

    @Test
    fun deletingWhatWasTypedIsNotAStep() {
        fun note(text: String?) = screen("notes", e(0, "Title", "field", value = text, focused = true))
        listOf(null, "h", "hi", "h", null).forEach { recorder.look(note(it)) }
        assertTrue(steps(note(null)).isEmpty())
    }

    @Test
    fun longTextIsKeptWhole() {
        val long = "Line one \"quoted\"\n" + "x".repeat(400)
        fun note(text: String?) = screen("notes", e(0, "Body", "field", value = text, focused = true))
        recorder.look(note(null)); recorder.look(note(long))
        assertEquals(long, steps(note(long)).single().text)
    }

    @Test
    fun aSwitchKeepsTheStateItWasLeftIn() {
        fun settings(on: Boolean) = screen("settings", e(0, "Wi-Fi", "switch", checked = on), e(1, "60 Hz", "radio", checked = true))
        tap(0, settings(false))
        tap(1, settings(true))
        assertEquals(listOf("open_app" to "", "set" to "on", "tap" to ""), steps(settings(true)).map { it.action to it.state })
    }

    @Test
    fun backIsAStepButGoingHomeIsNot() {
        val a = screen("chat", e(0, "A")); val b = screen("chat", e(0, "B"))
        tap(0, a)
        recorder.touch(Touch.System, b)   // back to a
        recorder.touch(Touch.System, a)   // home
        tap(1, home)
        tap(0, screen("maps", e(0, "Go there")))
        assertEquals(listOf("Open CHAT", "Tap “A”", "Go back", "Open MAPS", "Tap “Go there”"), steps(screen("maps", e(0, "Done"))).map { it.inWords() })
    }

    @Test
    fun anAppOpenedByATapIsNotOpenedAgain() {
        tap(0, screen("chat", e(0, "Open link")))
        tap(0, screen("web", e(0, "Accept")))
        assertEquals(listOf("open_app", "tap", "tap"), steps(screen("web", e(0, "Page"))).map { it.action })
    }

    @Test
    fun scrollingIsLeftOutAndSidewaysSwipesCountOnlyWhenTheyDidSomething() {
        val one = screen("photos", e(0, "One")); val two = screen("photos", e(0, "Two"))
        recorder.touch(Touch.Swipe(10, -900), one)
        recorder.touch(Touch.Swipe(-600, 20), two)
        recorder.touch(Touch.Swipe(-600, 20), one)
        assertEquals(listOf("open_app" to "PHOTOS", "swipe" to "left"), steps(one).map { it.action to it.text })
    }

    @Test
    fun anUnclearTapIsAskedAboutOnlyIfSomethingHappened() {
        val grid = screen("cal", e(0, "Today"), e(1, "unlabelled", "icon", readable = false), e(2, "Create", "icon", readable = false, viewId = "cal:id/create"))
        recorder.touch(Touch.Tap(500, 1900), grid)
        tap(1, grid)
        val items = recorder.finish(screen("cal", e(0, "New event")))
        assertEquals(listOf("open_app", RecordedItem.UNCLEAR), items.map { it.step.action })
        assertEquals(listOf("Today", "Create"), items.last().options.map { it.label })
    }

    @Test
    fun aTapOnAScreenThatCannotBeReadIsNotLostSilently() {
        tap(0, screen("chat", e(0, "A")))
        recorder.touch(Touch.Tap(5, 5), null)
        assertEquals(listOf("open_app", "tap", RecordedItem.UNCLEAR), steps(screen("chat", e(0, "B"))).map { it.action })
    }

    @Test
    fun secretsAndPaymentsAreNeverRecorded() {
        fun login(pin: String?, focused: Boolean) = screen("shop", e(0, "Enter OTP", "field", value = pin, focused = focused), e(1, "Continue"), e(2, "Pay ₹500"))
        tap(0, login(null, false))
        recorder.look(login("482913", true))
        tap(1, login("482913", true))
        tap(2, login("482913", true))
        tap(0, screen("com.phonepe.app", e(0, "To mobile number")))
        assertNotNull(recorder.blocked)
        tap(0, screen("shop", e(0, "Order total: ₹90", "text", id = 0), e(1, "Proceed to pay")))
        val all = steps(screen("shop", e(0, "Thanks")))
        assertEquals(listOf("open_app", "tap"), all.map { it.action })
        assertFalse("482913" in SavedStep.encode(all))
        assertTrue(recorder.leftOutSecret && recorder.leftOutPayment)
    }

    // ── Routines ──────────────────────────────────────────────────────────────

    private val message = listOf(
        SavedStep("open_app", "chat", text = "Chat"), SavedStep("type", "chat", "field", "Search", text = "Rahul"),
        SavedStep("tap", "chat", "item", "Rahul · Annual report · 10:32"), SavedStep("type", "chat", "field", "Message", text = "Hi Rahul, it is ready"),
    )

    @Test
    fun aPartIsReplacedEverywhereAndOnlyAsAWholeWord() {
        val r = Routine(name = "x", steps = message, parts = listOf(Part("contact", "Rahul"), Part("message", "Hi Rahul, it is ready")))
        val filled = r.filled(mapOf("contact" to "Asha", "message" to "Hello, Rahul says Friday"))
        assertEquals(listOf("Chat", "Asha", "", "Hello, Rahul says Friday"), filled.map { it.text })
        assertEquals("Asha · Annual report · 10:32", filled[2].label)
        assertEquals("Annual", Routine.replaceParts("Annual", listOf(Part("n", "Ann"))) { "X" })
        assertEquals(message, r.filled(emptyMap()))
        assertEquals("Type “[contact]” in “Search”", message[1].inWords(r.parts))
    }

    private class Store : RoutineStore {
        val all = MutableStateFlow(emptyList<Routine>())
        override fun routines() = all
        override suspend fun save(routine: Routine): Long { all.value += routine; return 1 }
        override suspend fun deleteRoutine(id: Long) = Unit
    }

    @Test
    fun aDraftIsSavedOnlyOnceEverythingIsClear() {
        val store = Store()
        val c = RoutineController(CoroutineScope(Job() + Dispatchers.Unconfined), store, now = { 5 })
        val options = listOf(SavedStep("tap", "cal", "button", "Today"))
        c.review(Draft(message.map { RecordedItem(it) } + RecordedItem(SavedStep(RecordedItem.UNCLEAR, "cal"), options)))
        assertFalse(c.save("Invoice"))
        c.identify(4, options.single())
        assertTrue(c.mark("Rahul", "contact"))
        assertFalse(c.mark("Hi Rahul, it is ready", "Contact"), "two parts can't share a name")
        assertFalse(c.save("  "))
        c.remove(1)
        assertEquals(1, c.draft.value!!.parts.size)
        assertTrue(c.save(" Invoice "))
        assertNull(c.draft.value)
        val saved = store.all.value.single()
        assertEquals("Invoice" to 4, saved.name to saved.steps.size)
        assertEquals(listOf(Part("contact", "Rahul")), saved.parts)
    }
}

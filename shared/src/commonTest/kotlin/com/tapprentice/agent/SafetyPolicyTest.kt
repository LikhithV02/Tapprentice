package com.tapprentice.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SafetyPolicyTest {
    private val policy = SafetyPolicy("com.likhith.tapprentice")

    private fun el(label: String, role: String = "button", viewId: String? = null, editable: Boolean = false, password: Boolean = false, readable: Boolean = true) =
        UiElement(1, 0, role, label, viewId = viewId, bounds = Bounds(0, 0, 100, 100), editable = editable, password = password, hasReadableLabel = readable)

    private fun judge(e: UiElement, pkg: String = "com.app", action: AgentAction = AgentAction.Tap(1), goal: String = "do it") =
        policy.evaluate(action, ScreenSnapshot(pkg, "App", 1000, 1000, listOf(e)), goal)

    @Test
    fun consequentialButtonsNeedConfirmation() {
        listOf("Send", "Delete chat", "Place order", "Uninstall", "Log out", "Confirm", "Post", "Call", "₹1,299")
            .forEach { assertIs<Verdict.Confirm>(judge(el(it)), it) }
    }

    @Test
    fun iconButtonsAreJudgedByTheirDeveloperId() {
        assertIs<Verdict.Confirm>(judge(el("unlabelled", "icon", "com.app:id/btnSend", readable = false)))
    }

    /** The user's own example: a game in Chrome, where no square has a name and the address bar holds text. */
    @Test
    fun aGameIsPlayedWithoutAsking() {
        val bar = UiElement(1, 1, "field", "Search or type web address", value = "playtictactoe.org", viewId = "com.android.chrome:id/url_bar", bounds = Bounds(0, 0, 1000, 100), editable = true)
        val square = UiElement(2, 2, "item", "unlabelled", bounds = Bounds(0, 200, 300, 500), hasReadableLabel = false)
        val game = ScreenSnapshot("com.android.chrome", "Chrome", 1000, 1000, listOf(bar, square))
        for (a in listOf(AgentAction.Tap(2), AgentAction.LongPress(2), AgentAction.TapPoint(100, 300), AgentAction.TapPoint(800, 800), AgentAction.Swipe(ScrollDirection.LEFT), AgentAction.PressEnter))
            assertEquals(Verdict.Allow, policy.evaluate(a, game, "play tic tac toe"), a.toString())
    }

    @Test
    fun aNamelessButtonBesideAnUnsentMessageStillAsks() {
        val nameless = UiElement(2, 2, "icon", "unlabelled", bounds = Bounds(900, 900, 1000, 1000), hasReadableLabel = false)
        fun chat(written: String?) = ScreenSnapshot("chat", "Chat", 1000, 1000, listOf(UiElement(1, 1, "field", "Message", value = written, bounds = Bounds(0, 900, 900, 1000), editable = true), nameless))
        for (a in listOf(AgentAction.Tap(2), AgentAction.TapPoint(500, 300), AgentAction.PressEnter)) {
            assertIs<Verdict.Confirm>(policy.evaluate(a, chat("On my way"), "say I'm coming"), a.toString())
            assertEquals(Verdict.Allow, policy.evaluate(a, chat(null), "say I'm coming"), a.toString())
        }
    }

    @Test
    fun sayingWhoAMessageIsForIsNotSendingIt() {
        val to = UiElement(1, 1, "field", "Type names, phone numbers, or emails", value = "555", viewId = "com.google.android.apps.messaging:id/recipient_text_view", bounds = Bounds(0, 0, 9, 9), editable = true, focused = true)
        val s = ScreenSnapshot("sms", "Messages", 9, 9, listOf(to))
        assertEquals(Verdict.Allow, policy.evaluate(AgentAction.PressEnter, s, "text hello to 555")); assertEquals(Verdict.Allow, policy.evaluate(AgentAction.Type(1, "555", true), s, "text hello to 555"))
        val message = UiElement(2, 2, "field", "Text message", value = "hello", bounds = Bounds(0, 0, 9, 9), editable = true, focused = true)
        assertIs<Verdict.Confirm>(policy.evaluate(AgentAction.PressEnter, s.copy(elements = listOf(to.copy(focused = false), message)), "text hello to 555"))
    }

    @Test
    fun sharingAsksOnlyWhereItCanPostSomething() {
        val share = UiElement(2, 2, "button", "Share", bounds = Bounds(0, 0, 9, 9)); val caption = UiElement(1, 1, "field", "Write a caption", bounds = Bounds(0, 0, 9, 9), editable = true)
        assertEquals(Verdict.Allow, policy.evaluate(AgentAction.Tap(2), ScreenSnapshot("a", "a", 9, 9, listOf(share)), "share it"))
        assertIs<Verdict.Confirm>(policy.evaluate(AgentAction.Tap(2), ScreenSnapshot("a", "a", 9, 9, listOf(share, caption)), "share it"))
    }

    @Test
    fun ordinaryNavigationIsNotInterrupted() {
        listOf("Search", "Settings", "Next", "Display", "Chats", "Accept all cookies", "Sign in", "Turn off", "New game").forEach { assertEquals(Verdict.Allow, judge(el(it)), it) }
        assertEquals(Verdict.Allow, judge(el("Rahul Sharma · please call me and send the report · 10:32", "item")))
    }

    @Test
    fun aLongRowThatStartsWithAConsequentialVerbStillAsks() {
        assertIs<Verdict.Confirm>(judge(el("Delete all of the messages in this conversation now", "item")))
    }

    @Test
    fun secretsPaymentsAndPermissionPromptsAreOffLimits() {
        val type = AgentAction.Type(1, "1234", false)
        assertIs<Verdict.Block>(judge(el("Password", "field", editable = true, password = true), action = type))
        assertIs<Verdict.Block>(judge(el("Enter UPI PIN", "field", editable = true), action = type))
        assertIs<Verdict.Block>(judge(el("Next"), "com.phonepe.app"))
        assertIs<Verdict.Block>(judge(el("Next"), "com.examplebank.mobile"))
        assertIs<Verdict.Block>(judge(el("While using the app"), "com.google.android.permissioncontroller"))
        assertIs<Verdict.Block>(judge(el("Start session"), "com.likhith.tapprentice"))
    }

    @Test
    fun submittingTextAsksUnlessItIsASearch() {
        val submit = AgentAction.Type(1, "hello", true)
        assertIs<Verdict.Confirm>(judge(el("Message", "field", editable = true), action = submit))
        assertEquals(Verdict.Allow, judge(el("Search YouTube", "field", editable = true), action = submit))
        assertEquals(Verdict.Allow, judge(el("Message", "field", editable = true), action = submit.copy(submit = false)))
    }

    @Test
    fun changingASettingIsNotAskedAbout() {
        val option = el("144 Hz", "radio").copy(checkable = true)
        for (goal in listOf("open display settings", "set the refresh rate to 144", "check if bluetooth is on and if not turn it on")) assertEquals(Verdict.Allow, judge(option, goal = goal), goal)
        assertEquals(Verdict.Allow, judge(el("Dark theme", "switch").copy(checkable = true), goal = "turn on dark theme"))
    }

    @Test
    fun coordinateTapsAreJudgedByWhatIsUnderThem() {
        assertIs<Verdict.Confirm>(judge(el("Send"), action = AgentAction.TapPoint(50, 50)))
        assertEquals(Verdict.Allow, judge(el("Search"), action = AgentAction.TapPoint(900, 900)))
        assertEquals(Verdict.Allow, judge(el("Search"), action = AgentAction.TapPoint(50, 50)))
    }

    @Test
    fun clearingACalculatorNeedsNoApprovalButClearingElsewhereDoes() {
        fun key(id: Int, label: String) = UiElement(id, id, "button", label, bounds = Bounds(0, 0, 9, 9))
        val clear = key(20, "all clear")
        val calculator = ScreenSnapshot("calc", "Calculator", 9, 9, (0..9).map { key(it + 1, "$it") } + clear)
        val list = ScreenSnapshot("notes", "Notes", 9, 9, listOf(clear))
        assertEquals(Verdict.Allow, SafetyPolicy("own").evaluate(AgentAction.Tap(20), calculator, "work out 2 times 3"))
        assertIs<Verdict.Confirm>(SafetyPolicy("own").evaluate(AgentAction.Tap(20), list, "tidy up"))
        val dialler = calculator.copy(elements = calculator.elements + key(21, "call"))
        assertIs<Verdict.Confirm>(SafetyPolicy("own").evaluate(AgentAction.Tap(21), dialler, "call"))
    }

    @Test
    fun wordsThatNameASettingAreNotTakenForCommands() {
        fun check(label: String, role: String, checkable: Boolean): Verdict {
            val e = UiElement(1, 1, role, label, bounds = Bounds(0, 0, 9, 9), checkable = checkable)
            return SafetyPolicy("own").evaluate(AgentAction.Tap(1), ScreenSnapshot("com.android.settings", "Settings", 9, 9, listOf(e)), "turn off $label")
        }
        assertEquals(Verdict.Allow, check("Dial pad tones", "switch", true))
        assertEquals(Verdict.Allow, check("Use 24-hour format", "switch", true))
        val result = UiElement(1, 1, "item", "Dial pad tones · Sound & vibration", bounds = Bounds(0, 0, 9, 9))
        fun tapIn(pkg: String) = SafetyPolicy("own").evaluate(AgentAction.Tap(1), ScreenSnapshot(pkg, "x", 9, 9, listOf(result)), "turn off dial pad tones")
        assertEquals(Verdict.Allow, tapIn("com.android.settings.intelligence"))
        assertIs<Verdict.Confirm>(tapIn("some.app"))
        assertIs<Verdict.Confirm>(check("Call", "button", false))
        assertIs<Verdict.Confirm>(check("Format", "button", false))
        assertIs<Verdict.Confirm>(check("Allow from this source", "switch", true))
    }

    @Test
    fun newGesturesFollowTheSameRules() {
        val policy = SafetyPolicy("own")
        fun on(pkg: String, vararg e: UiElement) = ScreenSnapshot(pkg, pkg, 9, 9, e.toList())
        val left = AgentAction.Swipe(ScrollDirection.LEFT)
        assertIs<Verdict.Block>(policy.evaluate(left, on("com.phonepe.app"), "swipe left"))
        assertIs<Verdict.Block>(policy.evaluate(AgentAction.DoubleTap(null), on("com.phonepe.app"), "double tap"))
        assertEquals(Verdict.Allow, policy.evaluate(left, on("photos"), "swipe left"))
        assertEquals(Verdict.Allow, policy.evaluate(left, on("gallery"), "find the photo of the beach"))
        val search = UiElement(1, 1, "field", "Search", value = "x", bounds = Bounds(0, 0, 9, 9), editable = true, focused = true)
        val message = search.copy(label = "Message")
        assertEquals(Verdict.Allow, policy.evaluate(AgentAction.PressEnter, on("a", search), "press enter"))
        assertIs<Verdict.Confirm>(policy.evaluate(AgentAction.PressEnter, on("a", message), "press enter"))
        val switch = UiElement(1, 1, "switch", "Dark theme", bounds = Bounds(0, 0, 9, 9), checkable = true)
        assertEquals(Verdict.Allow, policy.evaluate(AgentAction.Tap(1), on("s", switch), "click on dark theme"))
        val send = UiElement(1, 1, "button", "Send", bounds = Bounds(0, 0, 9, 9))
        assertIs<Verdict.Confirm>(policy.evaluate(AgentAction.Tap(1), on("s", send), "click send"))
    }

    @Test
    fun emptyingASearchBoxNeedsNoApprovalButOtherClearingDoes() {
        fun e(id: Int, role: String, label: String, left: Int, right: Int, top: Int = 100) = UiElement(id, id, role, label, bounds = Bounds(left, top, right, top + 100))
        fun verdict(vararg all: UiElement) = SafetyPolicy("own").evaluate(AgentAction.Tap(1), ScreenSnapshot("app", "App", 1000, 2000, all.toList()), "search for sharan nair")
        val cross = e(1, "icon", "Clear", 700, 780)
        val box = e(2, "item", "charan nair youtube channel", 150, 700)
        assertEquals(Verdict.Allow, verdict(cross, box, e(3, "icon", "Voice search", 800, 880)))
        assertIs<Verdict.Confirm>(verdict(cross, e(2, "item", "Browsing history", 150, 700)))
        assertIs<Verdict.Confirm>(verdict(cross, box, e(3, "icon", "Voice search", 800, 880, top = 900)))
        assertIs<Verdict.Confirm>(verdict(e(1, "button", "Clear all", 700, 780), box, e(3, "icon", "Voice search", 800, 880)))
    }

    @Test
    fun anAppTheUserClosedCanBeNeitherOpenedNorTouched() {
        var closed = setOf("com.insta")
        val p = SafetyPolicy("own") { closed }
        fun tap(pkg: String) = p.evaluate(AgentAction.Tap(1), ScreenSnapshot(pkg, "Insta", 1000, 1000, listOf(el("Next"))), "tap next")
        assertIs<Verdict.Block>(tap("com.insta")); assertEquals(Verdict.Allow, tap("com.insta.other"))
        assertIs<Verdict.Block>(p.evaluate(AgentAction.Scroll(null, ScrollDirection.DOWN), ScreenSnapshot("com.insta", "Insta", 1000, 1000, emptyList()), "scroll"))
        assertEquals(true, p.whyClosed(InstalledApp("Insta", "com.insta"))?.contains("stay out of Insta")); assertEquals(null, p.whyClosed(InstalledApp("Maps", "maps")))
        assertEquals(true, p.whyClosed(InstalledApp("PhonePe", "com.phonepe.app"))?.contains("Payment"))
        closed = emptySet()
        assertEquals(Verdict.Allow, tap("com.insta"))
    }
}

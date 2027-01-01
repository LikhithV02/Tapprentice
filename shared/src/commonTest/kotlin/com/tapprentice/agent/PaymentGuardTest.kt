package com.tapprentice.agent

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PaymentGuardTest {
    private val policy = SafetyPolicy("own")

    private fun text(label: String) = UiElement(0, 0, "text", label, bounds = Bounds(0, 0, 9, 9))
    private fun button(label: String, id: Int = 1) = UiElement(id, id, "button", label, bounds = Bounds(0, 0, 9, 9))
    private fun field(label: String, viewId: String? = null, password: Boolean = false) =
        UiElement(9, 9, "field", label, viewId = viewId, bounds = Bounds(0, 0, 9, 9), editable = true, password = password)
    private fun screen(vararg e: UiElement, pkg: String = "com.shop") = ScreenSnapshot(pkg, "Shop", 1000, 2000, e.toList())
    private fun keypad() = (0..9).map { button("$it", it + 1) }.toTypedArray()

    private fun blocked(name: String, s: ScreenSnapshot) {
        assertNotNull(policy.offLimits(s), name)
        listOf(AgentAction.Tap(1), AgentAction.Scroll(null, ScrollDirection.DOWN), AgentAction.PressEnter, AgentAction.Refresh)
            .forEach { assertIs<Verdict.Block>(policy.evaluate(it, s, "pay for it"), "$name: $it") }
    }

    @Test
    fun paymentPagesInsideOtherAppsAreBlocked() {
        blocked("UPI PIN with keypad", screen(text("Demo Bank"), text("ENTER 6-DIGIT UPI PIN"), *keypad(), pkg = "com.whatsapp"))
        blocked("UPI PIN field", screen(text("Enter your UPI PIN"), field("unlabelled", password = true)))
        blocked("UPI PIN page with nothing else readable", screen(text("Enter UPI PIN"), button("Submit")))
        blocked("card form", screen(field("Card number"), text("Expiry date"), text("Name on card"), button("Continue")))
        blocked("saved card", screen(text("Visa ending 1234"), field("CVV"), button("Continue")))
        blocked("checkout", screen(text("To Pay · ₹450"), button("Proceed to Pay")))
        blocked("Amazon checkout", screen(text("Order total: ₹1,299.00"), text("Amazon Pay UPI"), button("Place your order and pay"), pkg = "in.amazon.mShop.android.shopping"))
        blocked("choosing how to pay", screen(text("Select a payment method"), button("UPI"), button("Credit or debit card", 2)))
        blocked("payment options without a title", screen(button("UPI"), button("Net Banking", 2), button("Cash on Delivery", 3)))
        blocked("money hub", screen(button("Scan any QR"), button("Send money", 2), button("Check balance", 3), button("Self transfer", 4)))
    }

    @Test
    fun screensThatOnlyMentionPaymentsStayUsable() {
        fun usable(name: String, s: ScreenSnapshot) = assertNull(policy.offLimits(s), name)
        usable("chat about UPI", screen(text("Can you send it by UPI?"), text("Never share your UPI PIN"), text("Enter UPI PIN"), text("Pay ₹500"), field("Message"), pkg = "com.whatsapp"))
        usable("chat about cards", screen(text("Credit card bill came"), text("Debit card is lost"), text("UPI is down"), field("Type a message")))
        usable("home screen", screen(button("Google Pay"), button("PhonePe", 2), button("Paytm", 3), button("WhatsApp", 4)))
        usable("app store results", screen(field("Search apps"), button("PhonePe UPI, Payment, Recharge"), button("Google Pay: Secure UPI payment", 2), button("Paytm: Secure UPI Payments", 3)))
        usable("shop home", screen(button("Amazon Pay"), button("Send money", 2), button("Scan any QR", 3), button("Deals", 4)))
        usable("product", screen(text("₹1,299"), button("Add to Cart"), button("Buy Now", 2)))
        usable("news", screen(text("UPI payments rose 40% this year, with credit card spending flat")))
        usable("calculator", screen(*keypad()))
        usable("login", screen(field("Email"), field("Password", password = true), button("Log in")))
    }

    @Test
    fun theAgentNeverPressesPayOrEntersAPaymentArea() {
        listOf("Pay ₹500", "Pay now", "Proceed to pay", "Slide to pay", "Confirm and pay", "PAY Rs. 1,200", "Pay ₹500 securely", "Pay with GPay", "Pay via UPI", "Pay ₹500 · Google Pay", "Amazon Pay", "Send money", "Scan any QR", "UPI")
            .forEach { assertIs<Verdict.Block>(policy.evaluate(AgentAction.Tap(1), screen(button(it)), "do it"), it) }
        assertIs<Verdict.Confirm>(policy.evaluate(AgentAction.Tap(1), screen(button("Pay attention to this")), "do it"))
        listOf("Payroll", "Display", "Paying guests").forEach { assertEquals(Verdict.Allow, policy.evaluate(AgentAction.Tap(1), screen(button(it)), "do it"), it) }
        // Cash on delivery is possible, so an order is the user's to approve, not forbidden.
        assertIs<Verdict.Confirm>(policy.evaluate(AgentAction.Tap(1), screen(button("Place order")), "order it"))
    }

    @Test
    fun paymentAppsAreKnownByPackageOrName() {
        fun app(label: String, pkg: String = "com.unknown.thing") = policy.whyClosed(InstalledApp(label, pkg)) != null
        listOf("com.phonepe.app", "com.snapwork.hdfc", "com.sbi.lotusintouch", "com.axis.mobile", "com.dreamplug.androidapp", "com.zerodha.kite3", "in.upstox.app", "com.coindcx.btc")
            .forEach { assertTrue(app("x", it), it) }
        listOf("Google Pay", "PhonePe", "Kotak Bank", "BHIM", "iMobile Pay", "Samsung Wallet", "SBI UPI", "Groww", "MetaTrader 5").forEach { assertTrue(app(it), it) }
        listOf("WhatsApp", "Amazon", "Google Play Store", "Payroll Notes", "Maps").forEach { assertFalse(app(it), it) }
        assertNotNull(policy.offLimits(ScreenSnapshot("com.unknown.thing", "Kotak Bank", 9, 9, emptyList())))
    }

    @Test
    fun paymentWordsBelowTheCutOffStillCount() {
        val rows = (1..60).map { UiNode(it, text = "Item $it") } + UiNode(90, text = "Order total: ₹90") + UiNode(91, text = "Proceed to pay", className = "android.widget.Button", clickable = true)
        val s = ScreenSerializer.snapshot(UiNode(0, children = rows), "com.shop", "Shop", 1000, 2000, maxElements = 10)
        assertTrue(s.truncated)
        assertNotNull(policy.offLimits(s))
    }

    @Test
    fun codesTypedIntoPlainFieldsAreNeverShown() {
        fun rendered(hint: String?, viewId: String?) = ScreenSerializer.render(
            ScreenSerializer.snapshot(UiNode(0, children = listOf(UiNode(1, text = "482913", hint = hint, viewId = viewId, editable = true))), "a", "A", 9, 9)
        )
        listOf("Enter OTP" to null, "UPI PIN" to null, "CVV" to null, null to "a:id/etOtp1", null to "a:id/verification_code").forEach { (hint, id) ->
            assertFalse("482913" in rendered(hint, id), "$hint $id")
        }
        assertContains(rendered("Order number", null), "482913")
    }

    // ── In the loop ───────────────────────────────────────────────────────────

    private class Phone(var now: ScreenSnapshot) : ScreenPort {
        val performed = mutableListOf<AgentAction>()
        override suspend fun observe() = now
        override suspend fun screenshot(): ByteArray? = null
        override suspend fun perform(action: AgentAction, screen: ScreenSnapshot): ActionResult { performed += action; return ActionResult(true) }
        override suspend fun settle() = Unit
        override fun highlight(element: UiElement?) = Unit
        override fun apps() = listOf(InstalledApp("PhonePe", "com.phonepe.app"), InstalledApp("WhatsApp", "wa"))
    }

    private class User(val onConfirm: () -> Unit = {}) : UserPort {
        override fun onState(state: AgentState) = Unit
        override fun onStep(line: String) = Unit
        override suspend fun confirm(request: ConfirmationRequest): Boolean { onConfirm(); return true }
        override suspend fun ask(question: String) = ""
    }

    private fun run(phone: Phone, goal: String, user: User = User(), brain: BrainPort) =
        runBlocking { AgentLoop(phone, brain, user, policy).run(TaskContext(goal), AgentMode.ACT) }

    @Test
    fun aPaymentAppIsNeverOpened() {
        for (goal in listOf("open phonepe", "open phone pe and send 500 to rahul", "settle my bill")) {
            val phone = Phone(screen(button("Search")))
            val outcome = run(phone, goal) { "do: open PhonePe" }
            assertIs<AgentOutcome.HandedBack>(outcome, goal)
            assertTrue(phone.performed.isEmpty(), goal)
        }
    }

    @Test
    fun aPaymentPageThatAppearsWhileWaitingIsNotTouched() {
        val payment = screen(text("Order total: ₹90"), button("Confirm"), button("Pay now", 2))
        val approving = Phone(screen(button("Confirm")))
        assertIs<AgentOutcome.HandedBack>(run(approving, "confirm it", User { approving.now = payment }) { "do: tap #1" })
        assertTrue(approving.performed.isEmpty())
        for (command in listOf("scroll down", "swipe up", "refresh")) {
            val planning = Phone(screen(button("Confirm")))
            assertIs<AgentOutcome.HandedBack>(run(planning, "look around") { planning.now = payment; "do: $command" }, command)
            assertTrue(planning.performed.isEmpty(), command)
        }
    }
}

package com.tapprentice.web

import com.tapprentice.agent.AgentAction
import com.tapprentice.agent.PaymentGuard
import com.tapprentice.agent.SafetyPolicy
import com.tapprentice.agent.ScreenSerializer
import com.tapprentice.agent.ScreenSnapshot
import com.tapprentice.agent.ScrollDirection
import com.tapprentice.agent.Verdict
import com.tapprentice.gemini.DecisionOptions
import com.tapprentice.agent.StepKind
import com.tapprentice.agent.StepRequest
import com.tapprentice.offer.Offer
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebScreenTest {
    private class Page(var look: String = "", val touches: Boolean = true) : WebPage {
        val asked = mutableListOf<String>()
        val touched = mutableListOf<Pair<Float, Float>>()
        override suspend fun load(url: String): String? = null
        override suspend fun eval(script: String): String? { asked += script; return when { script == PageScript.LOOK -> look; "return [(x" in script -> "100.5 200"; else -> "ok" } }
        override fun back() = false
        override suspend fun touch(x: Float, y: Float) = touches.also { if (it) touched += x to y }
    }

    private fun item(i: Int, kind: String, label: String, more: String = "") = """{"i":$i,"k":"$kind","l":"$label","d":"","x":0,"y":${i * 50},"r":300,"b":${i * 50 + 40}$more}"""
    private fun json(url: String, vararg items: String) = """{"url":"$url","title":"T","w":390,"h":700,"up":false,"down":true,"items":[${items.joinToString(",")}]}"""
    private fun read(url: String, vararg items: String) = WebScreen(Page()).read(json(url, *items))
    private val policy = SafetyPolicy("", optionsAreFree = true)
    private fun judge(s: ScreenSnapshot, label: String) = policy.evaluate(AgentAction.Tap(s.elements.first { it.label == label }.id), s, "do it")

    @Test
    fun aBoardIsReadSquareBySquare() {
        val s = read("https://playtictactoe.org/", item(0, "item", "square in row 1, column 1, marked x"), item(1, "item", "square in row 1, column 2, empty"), item(2, "text", "Player 0"))
        val seen = ScreenSerializer.render(s)
        assertContains(seen, "App: playtictactoe.org"); assertContains(seen, "#2 square in row 1, column 1, marked x"); assertContains(seen, "#3 square in row 1, column 2, empty"); assertContains(seen, "- Player 0")
        assertEquals(Verdict.Allow, judge(s, "square in row 1, column 2, empty"))
    }

    @Test
    fun fieldsListsAndSecretsAreKnown() {
        val s = read("https://a.b/", item(0, "field", "Name", ""","v":"Asha","f":true"""), item(1, "field", "Password", ""","p":true"""), item(2, "select", "Size (choose: S, M)", ""","v":"S""""), item(3, "checkbox", "Onions", ""","c":true"""))
        val (name, secret, size, onions) = s.elements.filter { it.id > 0 && !it.scrollable }
        assertEquals("Asha", name.value); assertTrue(name.focused); assertTrue(secret.isSecret); assertNull(secret.value); assertTrue(size.editable); assertTrue(onions.checked)
        assertIs<Verdict.Block>(policy.evaluate(AgentAction.Type(secret.id, "x", false), s, "sign in"))
    }

    @Test
    fun sendingAndOrderingAskAndCaptchasAreForPeople() {
        val s = read("https://shop.example/", item(0, "button", "Submit order"), item(1, "button", "Post comment"), item(2, "button", "Captcha: prove you are a person"), item(3, "checkbox", "I'm not a robot"), item(4, "item", "About us"), item(5, "radio", "Medium"), item(6, "checkbox", "I agree to the terms"))
        assertEquals(Verdict.Allow, judge(s, "Medium")); assertIs<Verdict.Confirm>(judge(s, "I agree to the terms"))
        assertIs<Verdict.Confirm>(judge(s, "Submit order")); assertIs<Verdict.Confirm>(judge(s, "Post comment"))
        assertIs<Verdict.Block>(judge(s, "Captcha: prove you are a person")); assertIs<Verdict.Block>(judge(s, "I'm not a robot")); assertEquals(Verdict.Allow, judge(s, "About us"))
    }

    @Test
    fun banksAndCheckoutsAreOffLimits() {
        for (host in listOf("netbanking.hdfcbank.com", "retail.onlinesbi.sbi", "paypal.com", "checkout.stripe.com", "api.razorpay.com", "pay.google.com", "kite.zerodha.com", "binance.com", "phonepe.com")) {
            assertTrue(PaymentGuard.isPaymentSite(host), host)
            assertNotNull(policy.offLimits(read("https://$host/x", item(0, "text", "Hi"))), host)
        }
        for (host in listOf("playtictactoe.org", "en.wikipedia.org", "duckduckgo.com", "weather.com", "paypay-corner.example", "github.com")) assertFalse(PaymentGuard.isPaymentSite(host), host)
        assertNotNull(policy.offLimits(read("https://shop.example/", item(0, "field", "Card number"), item(1, "field", "CVV"))))
    }

    @Test
    fun theAddressIsTheRealOne() {
        assertEquals("evil.example", WebScreen.hostOf("https://paypal.com@evil.example:8443/a?b=https://x.y")); assertEquals("a.b", WebScreen.hostOf("https://www.A.b#c"))
        assertTrue(WebScreen.isAllowed("https://a.b")); for (bad in listOf("upi://pay", "intent://x", "http://a.b", "javascript:1", "file:///etc", "tel:1")) assertFalse(WebScreen.isAllowed(bad), bad)
    }

    @Test
    fun aRealTouchIsUsedWhereThereIsOne() = runBlocking {
        for (touches in listOf(true, false)) {
            val page = Page(json("https://a.b/", item(0, "button", "Go")), touches); val screen = WebScreen(page); val s = screen.observe()!!
            assertTrue(screen.perform(AgentAction.Tap(s.elements.first { it.label == "Go" }.id), s).ok)
            assertEquals(if (touches) listOf(100.5f to 200f) else emptyList(), page.touched); assertEquals(!touches, page.asked.any { "pointerdown" in it })
        }
    }

    @Test
    fun whatIsTypedCannotBecomeCode() = runBlocking {
        val page = Page(json("https://a.b/", item(0, "field", "Name"))); val screen = WebScreen(page); val s = screen.observe()!!
        screen.perform(AgentAction.Type(s.elements.first { it.editable }.id, "\"); alert(1); (\"", false), s)
        assertContains(page.asked.last(), """s = "\"); alert(1); (\"";""")
    }

    @Test
    fun onlyThePageIsOffered() {
        val s = read("https://a.b/", item(0, "button", "Go"))
        val keys = DecisionOptions.next(StepRequest("", "", null, StepKind.NEXT, "play", emptyList(), s), onlyPage = true).map { it.key }
        assertTrue("scroll_down" in keys && "wait" in keys && keys.any { it.startsWith("tap_") })
        assertTrue(keys.none { it in setOf("go_home", "open_app", "open_settings", "volume_up", "screenshot") })
        runBlocking { assertFalse(WebScreen(Page()).perform(AgentAction.OpenApp("Settings"), s).ok); assertFalse(WebScreen(Page()).perform(AgentAction.Scroll(null, ScrollDirection.LEFT), s).ok) }
    }

    @Test
    fun theCardNamesTheSiteAndTheTask() {
        val o = Offer.of("use_website", mapOf("url" to "https://playtictactoe.org/", "goal" to "Play one game"))!!
        assertEquals("On playtictactoe.org\nPlay one game", o.inWords()); assertEquals("Start", o.button); assertNull(o.link())
        assertNull(Offer.of("use_website", mapOf("url" to "upi://pay", "goal" to "x")))
    }
}

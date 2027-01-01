package com.tapprentice.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SendApprovalTest {
    private fun el(id: Int, label: String, role: String, top: Int, height: Int = 90, text: String? = null, left: Int = 0, width: Int = 900) =
        UiElement(id, id, role, label, text, null, Bounds(left, top, left + width, top + height), editable = role == "field", scrollable = role == "list", fullText = text)

    private val send = el(9, "Send", "icon", 1850)
    private fun talk(title: String = "Asha · online", text: String? = "Running late", vararg more: UiElement) =
        ScreenSnapshot("wa", "WhatsApp", 1000, 2000, listOf(el(1, title, "item", 100), el(2, "messages", "list", 220, 1600), el(3, "Message", "field", 1850, text = text), send) + more)

    private fun goal(s: String) = SendApproval.of(s)
    private val asha = "Send “Running late” to Asha on WhatsApp"
    private fun covered(goal: String, screen: ScreenSnapshot, target: UiElement = send) = SendApproval.of(goal)?.covers(target, screen) == true

    @Test
    fun theExactMessageToTheNamedPersonIsCovered() {
        assertTrue(covered(asha, talk()))
        assertTrue(covered("Open WhatsApp and send Asha “Running late”.", talk()) || covered("Send Asha, “Running late”", talk()))
        assertTrue(covered("Send \"Running late\" to Asha", talk()))
        assertTrue(covered("Send “Running late” to +91 90000 00001", talk(title = "+91 90000 00001")))
    }

    @Test
    fun aDifferentMessageOrPersonIsNot() {
        assertFalse(covered(asha, talk(text = "Running late!")))
        assertFalse(covered(asha, talk(text = "Running")))
        assertFalse(covered(asha, talk(text = null)))
        assertFalse(covered(asha, talk(title = "Ravi")))
        assertFalse(covered(asha, talk(title = "Asha Rao")))
        assertFalse(covered("Send “Running late” to Asha Rao", talk()))
        assertFalse(covered("Send “Running late” to Asha's sister", talk()))
        assertFalse(covered("Send “Running late” to Asha and Ravi", talk()))
        assertFalse(covered("Send “Running late” to Asha, Ravi", talk()))
        assertFalse(covered("Send “Running late” to +91 90000 00001", talk(title = "+91 90000 00002")))
    }

    @Test
    fun aNameInsideTheConversationProvesNothing() {
        assertFalse(covered(asha, talk("Ravi", "Running late", el(5, "Asha", "text", 240))))
        // Scrolled up under the title, but still part of the list.
        val short = talk("Ravi").let { s -> s.copy(elements = s.elements.map { if (it.scrollable) it.copy(bounds = Bounds(0, 190, 900, 1800)) else it } + el(5, "Asha", "text", 200, 40)) }
        assertFalse(covered(asha, short))
    }

    @Test
    fun toMyselfIsOnlyTheChatMarkedAsMine() {
        assertTrue(covered("Send “Running late” to myself on WhatsApp", talk("Asha V (You) · Message yourself")))
        assertFalse(covered("Send “Running late” to myself on WhatsApp", talk()))
        assertFalse(covered("Send “Running late” to myself and Ravi", talk("Asha V (You)")))
    }

    @Test
    fun requestsThatAreNotClearAreNotApprovals() {
        assertNull(goal("Send Asha a message that I'm late"))
        assertNull(goal("Write “Running late” to Asha but don't send it"))
        assertNull(goal("Draft a message “Running late” to Asha"))
        assertNull(goal("Send “One” to Asha and “Two” to Ravi"))
        assertNull(goal("Search for “Running late” in Settings"))
        assertNull(goal("Send “” to Asha"))
    }

    @Test
    fun onlyASendButtonIsCovered() {
        for (label in listOf("Delete", "Send money", "Send to all", "Send payment", "Call", "Post")) assertFalse(covered(asha, talk(), send.copy(label = label)), label)
        for (label in listOf("Send", "Send message", "Send SMS", "Send encrypted message", "Send end-to-end encrypted message")) assertTrue(covered(asha, talk(), send.copy(label = label)), label)
    }

    @Test
    fun anythingExtraOnTheScreenAsks() {
        assertFalse(covered(asha, talk("Asha", "Running late", el(6, "Caption", "field", 1700, text = "see this"))))
        assertFalse(covered(asha, talk("Asha", "Running late", el(6, "report.pdf · 120 KB", "item", 1830, 20))))
        assertFalse(covered(asha, talk().copy(truncated = true)))
    }

    @Test
    fun oneApprovalIsForOneMessage() {
        val a = assertNotNull(goal(asha))
        assertTrue(a.covers(send, talk())); a.end(); assertFalse(a.covers(send, talk()))
    }

    @Test
    fun twoPeopleWithTheNameAsk() {
        fun list(vararg names: String) = ScreenSnapshot("wa", "WhatsApp", 1000, 2000, names.mapIndexed { i, n -> el(i + 1, "$n · hi", "item", 300 + i * 100) })
        val one = goal(asha)!!; list("Asha", "Asha Rao").let { one.watch(it.elements[0], it) }; assertTrue(one.covers(send, talk()))
        val two = goal(asha)!!; list("Asha", "Asha").let { two.watch(it.elements[0], it) }; assertFalse(two.covers(send, talk()))
    }

    private fun mail(to: String = "Asha · asha@example.com", body: String = "See you at five", subject: String = "Meeting", vararg more: UiElement) =
        ScreenSnapshot("mail", "Mail", 1000, 2000, listOf(el(9, "Send", "button", 100), el(0, "To", "text", 300, width = 80), el(2, to, "item", 300, left = 100), el(3, "Subject", "field", 420, text = subject), el(4, "Compose email", "field", 540, 800, text = body)) + more)

    @Test
    fun aMailNeedsItsPersonSubjectAndText() {
        val ask = "Send a mail to Asha with the subject “Meeting” and the text “See you at five”"
        val b = mail().elements[0]
        assertTrue(covered(ask, mail(), b))
        assertTrue(covered("Send a mail to asha@example.com with the subject “Meeting” and the text “See you at five”", mail("asha@example.com"), b))
        assertFalse(covered(ask, mail(to = "Ravi · ravi@example.com"), b))
        assertFalse(covered(ask, mail(subject = "Other"), b))
        assertFalse(covered(ask, mail(body = "See you at five\n-- \nSent from my phone"), b))
        assertFalse(covered(ask, mail(more = arrayOf(el(7, "Ravi · ravi@example.com", "item", 300, left = 500, width = 300))), b))
        assertFalse(covered(ask, mail(more = arrayOf(el(0, "Cc", "text", 360, 50, width = 80), el(7, "Ravi", "item", 360, 50, left = 100))), b))
        assertFalse(covered(ask, mail(more = arrayOf(el(7, "Attached: plan.pdf", "item", 1400))), b))
    }

    @Test
    fun aRoutineApprovesItsOwnValues() {
        val steps = listOf(SavedStep("open_app", "wa", text = "WhatsApp"), SavedStep("tap", "wa", "item", "Asha · See you"), SavedStep("type", "wa", "field", "Message", text = "Running late"))
        val a = assertNotNull(SendApproval.of(steps))
        assertTrue(a.covers(send, talk())); assertFalse(a.covers(send, talk(title = "Ravi"))); assertFalse(a.covers(send, talk(text = "Other")))
        assertNull(SendApproval.of(steps.take(2)))
        assertEquals(true, SendApproval.isSend(SavedStep("tap", "wa", "icon", "Send")))
    }
}

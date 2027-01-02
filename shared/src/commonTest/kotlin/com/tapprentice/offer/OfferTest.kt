package com.tapprentice.offer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class OfferTest {
    private fun of(tool: String, vararg v: Pair<String, String>) = Offer.of(tool, v.toMap())
    private fun link(tool: String, vararg v: Pair<String, String>) = of(tool, *v)!!.link()

    @Test
    fun everyCharacterOfAMessageSurvivesTheLink() {
        assertEquals("https://wa.me/919000000001?text=2%2B2%20%26%20%22ok%22%3F%20%23%0A%E0%B2%A8", link("write_message", "app" to "WhatsApp", "number" to "+91 90000 00001", "text" to "2+2 & \"ok\"? #\nನ"))
        assertEquals("sms:+919000000001&body=Hi%20there", link("write_message", "app" to "Messages", "number" to "+91 90000 00001", "text" to "Hi there"))
        assertEquals("sms:&body=Hi", link("write_message", "app" to "Messages", "text" to "Hi"))
        assertEquals("mailto:?subject=Rent%3F&body=Due%20Friday", link("write_mail", "subject" to "Rent?", "text" to "Due Friday"))
        assertEquals("shortcuts://run-shortcut?name=Log%20water&input=text&text=250%20ml", link("run_shortcut", "name" to "Log water", "text" to "250 ml"))
        assertEquals("shortcuts://run-shortcut?name=Morning", link("run_shortcut", "name" to "Morning"))
    }

    @Test
    fun onlyWebLinksAreOpened() {
        assertNotNull(of("open_link", "url" to "https://maps.apple.com/?q=Mysuru", "title" to "Mysuru"))
        for (bad in listOf("upi://pay?pa=x@y&am=100", "http://example.com", "tel:100", "javascript:alert(1)", "phonepe://pay", "https://a b")) assertNull(of("open_link", "url" to bad, "title" to "x"), bad)
    }

    @Test
    fun onlyListedAppsAreOpenedAndNoneTakesPayments() {
        assertEquals("App-prefs:", link("open_app", "app" to "Settings"))
        assertEquals("Open Settings\nThen tap: General, then About\n(Names can differ on your iPhone)", of("open_app", "app" to "Settings", "steps" to "General, then About")!!.inWords())
        for (bad in listOf("PhonePe", "Google Pay", "Paytm", "settings://x", "")) assertNull(of("open_app", "app" to bad), bad)
        for ((name, link) in IPHONE_APPS) assertEquals(false, com.tapprentice.agent.PaymentGuard.isPaymentApp(link, name), name)
    }

    @Test
    fun anAlarmSaysWhenItRings() {
        fun alarm(vararg v: Pair<String, String>) = of("set_alarm", *v)
        assertEquals("Set an alarm for 07:00\nOnce, the next time it is 07:00", alarm("time" to "07:00")!!.inWords())
        assertEquals("Set an alarm for 06:30\nGym\nEvery Mon, Wed", alarm("time" to "06:30", "title" to "Gym", "days" to "Wed, Mon")!!.inWords())
        assertEquals(listOf(1, 3), alarm("time" to "06:30", "days" to "Wed,Mon")!!.weekdays)
        assertEquals("Set an alarm for 06:30\nEvery day", alarm("time" to "06:30", "days" to "Mon,Tue,Wed,Thu,Fri,Sat,Sun")!!.inWords())
        assertEquals("Set an alarm for 06:30\nOn 2027-01-09", alarm("time" to "06:30", "date" to "2027-01-09")!!.inWords())
        for (bad in listOf("7am", "25:00", "7:00", "")) assertNull(alarm("time" to bad), bad)
        assertNull(alarm("time" to "07:00", "days" to "weekdays"))
    }

    @Test
    fun whatIsMissingOrWrongIsNotOffered() {
        assertNull(of("write_message", "app" to "WhatsApp"))
        assertNull(of("write_message", "app" to "Telegram", "text" to "x"))
        assertNull(of("write_message", "app" to "WhatsApp", "text" to "x", "number" to "Asha"))
        assertNull(of("add_event", "title" to "Dentist", "start" to "tomorrow at 5"))
        assertNotNull(of("add_event", "title" to "Dentist", "start" to "2027-01-04T17:00"))
        assertNotNull(of("add_reminder", "title" to "Milk"))
        assertNull(of("run_phone_task", "goal" to "x"))
    }

    @Test
    fun theCardSaysEverything() {
        assertEquals("Write a mail to a@b.in\nRent\n\nDue Friday", of("write_mail", "to" to "a@b.in", "subject" to "Rent", "text" to "Due Friday")!!.inWords())
        assertEquals("Add “Dentist” to your calendar\n<2027-01-04T17:00>\nMG Road", of("add_event", "title" to "Dentist", "start" to "2027-01-04T17:00", "place" to "MG Road")!!.inWords { "<$it>" })
    }
}

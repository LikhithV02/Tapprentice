package com.tapprentice.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The transcripts are real Whisper output for Indian English voices. */
class SpeechRepairTest {
    private val apps = listOf(
        "WhatsApp", "WhatsApp Business", "YouTube", "YouTube Music", "Settings", "Instagram", "Google Maps", "Swiggy", "PhonePe", "Phone",
        "Photos", "Gmail", "Netflix", "Spotify", "Zomato", "Amazon", "Flipkart", "Chrome", "Camera", "Calculator", "Paytm", "Pinterest",
        "Files", "Messages", "Clock", "Calendar", "Reddit", "Discord", "Telegram", "Uber", "Ola",
    ).map { InstalledApp(it, "pkg.$it") }
    private val repair = SpeechRepair(apps)

    @Test
    fun misheardAppNamesAreMatchedBySound() {
        mapOf(
            "Open WhatsApp." to "WhatsApp", "Open VHARTS app" to "WhatsApp", "Open Butts app" to "WhatsApp", "Open WATS Act" to "WhatsApp",
            "Open Vats App" to "WhatsApp", "Open phone pay." to "PhonePe", "Open phone play" to "PhonePe", "Opened mail" to "Gmail",
            "Open Google Max" to "Google Maps", "Open Switty" to "Swiggy", "Open Sightings" to "Settings", "Open in stargram" to "Instagram",
        ).forEach { (heard, app) -> assertEquals("open $app", repair.repair(heard).text, heard) }
    }

    @Test
    fun googleIsOptionalInFrontOfAGoogleApp() {
        val r = SpeechRepair(listOf("Maps", "Mappls", "Google", "Google TV", "Google One").map { InstalledApp(it, it) })
        assertEquals("open Maps", r.repair("Open google map").text)
        assertEquals("open Google TV", r.repair("Open Google TV").text)
    }

    @Test
    fun theRestOfTheRequestIsKept() {
        assertEquals("open WhatsApp and message rahul", repair.repair("Open VHarts app and message Rahul").text)
        assertEquals("open bluetooth settings", repair.repair("Open Blue tooth settings.").text)
    }

    @Test
    fun appsThatSoundAlikeAreOfferedInsteadOfGuessed() {
        val h = repair.repair("Open phone B")
        assertTrue("PhonePe" in h.choices && "Phone" in h.choices, h.toString())
        assertEquals(emptyList(), repair.repair("Open the pod bay doors").choices)
    }

    @Test
    fun settingsNamesAreRepairedToo() {
        assertEquals("turn off dark theme", repair.repair("Turn off that theme").text)
        assertEquals("turn off dark theme", repair.repair("Turn of the theme.").text)
        assertEquals("turn on bluetooth", repair.repair("turn one Bluetooth").text)
        // "Notifications" is fairly close to "location". Close is not good enough to change a setting.
        assertEquals("turn off notifications", repair.repair("Turn off notifications").text)
        assertEquals("turn off the kitchen lights", repair.repair("Turn off the kitchen lights").text)
    }

    @Test
    fun whisperStuttersAreCollapsed() {
        assertEquals("stop", repair.repair("stop stop stop stop stop stop").text)
        assertEquals("set a timer for 10 minutes", repair.repair("Set our timer for 10 minutes").text)
    }

    @Test
    fun phoneCommandsAreNotMistakenForApps() {
        val repair = SpeechRepair(listOf(InstalledApp("Contacts", "c"), InstalledApp("Maps", "m")))
        for (said in listOf("Open Recent Apps.", "Open notifications", "Open quick settings")) {
            assertEquals(emptyList(), repair.repair(said).choices, said)
            assertEquals(said.lowercase().trimEnd('.'), repair.repair(said).text)
        }
    }

    @Test
    fun capitalsThatMarkNamesAreKept() {
        val repair = SpeechRepair(listOf(InstalledApp("WhatsApp", "w")))
        assertEquals("Search for Sharan Nair", repair.repairKeepingCase("Search for Sharan Nair.").text)
        assertEquals("open WhatsApp", repair.repairKeepingCase("Open Whatsapp.").text)
    }
}

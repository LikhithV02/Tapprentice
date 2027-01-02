package com.tapprentice.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CommandRouterTest {
    private val router = CommandRouter(
        listOf("WhatsApp", "WhatsApp Business", "YouTube", "YouTube Music", "Settings", "Google Maps", "Clock", "Calendar")
            .map { InstalledApp(it, "pkg." + it.filter(Char::isLetter).lowercase()) }
    )

    @Test
    fun opensAppsHoweverSpeechSpellsThem() {
        listOf("Open WhatsApp", "open what's app", "please open whatsapp.", "hey tapprentice, launch whats app please")
            .forEach { assertEquals(AgentAction.OpenApp("WhatsApp"), router.route(it), it) }
        assertEquals(AgentAction.OpenApp("Google Maps"), router.route("open maps"))
        assertEquals(AgentAction.OpenSettings(SettingsPanel.MAIN), router.route("open settings"))
    }

    @Test
    fun ambiguousOrUnknownNamesGoToTheModel() {
        assertNull(router.route("open notes"))
        assertNull(router.route("open the pod bay doors"))
        assertNull(router.findApp("you"))
    }

    @Test
    fun compoundRequestsAreNeverTreatedAsSimpleOnes() {
        assertNull(router.route("open whatsapp and message rahul"))
        assertEquals(AgentAction.OpenApp("WhatsApp"), router.leading("open whatsapp and message rahul"))
        assertEquals(AgentAction.OpenApp("YouTube"), router.leading("Open YouTube, then search for lo-fi"))
        assertEquals(AgentAction.OpenSettings(SettingsPanel.DISPLAY), router.leading("open display settings and tell me the refresh rate"))
        assertNull(router.leading("set a timer for ten minutes and open whatsapp"))
        assertNull(router.leading("message rahul and open whatsapp"))
    }

    @Test
    fun timersUnderstandSpokenNumbers() {
        assertEquals(AgentAction.SetTimer(600), router.route("set a timer for ten minutes"))
        assertEquals(AgentAction.SetTimer(1500), router.route("Set timer for twenty five minutes"))
        assertEquals(AgentAction.SetTimer(3600), router.route("start a timer for an hour"))
        assertEquals(AgentAction.SetTimer(90), router.route("set a timer for 90 seconds"))
        assertNull(router.route("set a timer for a while"))
    }

    @Test
    fun navigationAndSettingsPanels() {
        assertEquals(AgentAction.Home, router.route("go home"))
        assertEquals(AgentAction.Scroll(null, ScrollDirection.DOWN), router.route("scroll down"))
        assertEquals(AgentAction.OpenSettings(SettingsPanel.WIFI), router.route("open wi-fi settings"))
        assertEquals(AgentAction.OpenSettings(SettingsPanel.BLUETOOTH), router.route("show me the bluetooth settings"))
    }

    @Test
    fun settingsTopicsStartOnTheRightPage() {
        assertEquals(SettingsPanel.ABOUT, TaskIntent.settingsPage("find out which Android version this phone has"))
        assertEquals(SettingsPanel.STORAGE, TaskIntent.settingsPage("how much storage is left"))
        assertEquals(SettingsPanel.DISPLAY, TaskIntent.settingsPage("turn off dark theme"))
        assertNull(TaskIntent.settingsPage("what does this say about bluetooth"))
        assertNull(TaskIntent.settingsPage("message rahul that my wifi and bluetooth are broken"))
        assertNull(TaskIntent.settingsPage("open whatsapp and message rahul"))
    }

    @Test
    fun factsAreOnlyForPlainQuestions() {
        assertEquals(DeviceFact.ANDROID_VERSION, TaskIntent.deviceFact("find out which Android version this phone has"))
        assertEquals(DeviceFact.STORAGE, TaskIntent.deviceFact("how much storage is free"))
        assertEquals(DeviceFact.BATTERY_LEVEL, TaskIntent.deviceFact("what is my battery level"))
        assertNull(TaskIntent.deviceFact("tell me the battery level and message it to rahul"))
        assertNull(TaskIntent.deviceFact("what is the display refresh rate"))
    }

    @Test
    fun aRemarkIsNotAQuestion() {
        listOf("my eyes hurt, the screen is too bright", "the music is too loud", "these photos are blurry", "do it", "have a look at my photos").forEach { assertFalse(TaskIntent.isQuestion(it), it); assertFalse(TaskIntent.isAboutThisScreen(it), it) }
        listOf("is bluetooth on", "Can you tell me if wifi is on", "what is on my screen", "are there new messages", "does this phone have NFC").forEach { assertTrue(TaskIntent.isQuestion(it), it) }
    }

    @Test
    fun anAppThatIsNotThereIsNotSwappedForAnother() {
        val others = listOf("JioHotstar", "Disney+ Hotstar", "Docs", "Drive", "Brave").map { InstalledApp(it, it) }
        for (name in listOf("Google Sheets", "Sheets", "Chrome")) assertNull(CommandRouter(others).findApp(name), name)
        val all = CommandRouter(others + InstalledApp("Sheets", "s") + InstalledApp("WhatsApp", "w"))
        for (name in listOf("Google Sheets", "google sheets", "Sheets", "sheet")) assertEquals("s", all.findApp(name)?.packageName, name)
        for (name in listOf("Vats app", "what's app")) assertEquals("w", all.findApp(name)?.packageName, name)
    }

    @Test
    fun stopWordsMatchWholePhrasesOnly() {
        assertTrue(CommandRouter.isStop("Stop."))
        assertTrue(CommandRouter.isStop("cancel that"))
        assertFalse(CommandRouter.isStop("cancel my gym membership"))
        assertFalse(CommandRouter.isStop("stop the timer"))
    }

    @Test
    fun everydayCommandsRunWithoutAModelHoweverTheyArePhrased() {
        val router = CommandRouter(listOf(InstalledApp("Back Market", "bm"), InstalledApp("Home", "gh")))
        val expected = mapOf(
            AgentAction.Back to listOf("go back", "back", "click back button", "Click the back button.", "press back", "tap on back", "hit the back button", "back button",
                "go to the previous page", "please go back", "go back once", "return to the previous screen"),
            AgentAction.Home to listOf("go home", "press the home button", "home screen", "close this app", "close the app", "exit app"),
            AgentAction.Scroll(null, ScrollDirection.DOWN) to listOf("scroll down", "scroll", "scroll down a bit", "scroll more", "scroll down the page"),
            AgentAction.Scroll(null, ScrollDirection.UP) to listOf("scroll up", "scroll back up", "scroll up a little"),
            AgentAction.ScrollToEnd(ScrollDirection.UP) to listOf("scroll to the top", "go to the top", "scroll all the way up to the top"),
            AgentAction.ScrollToEnd(ScrollDirection.DOWN) to listOf("scroll to the bottom", "go to the end of the page"),
            AgentAction.Swipe(ScrollDirection.LEFT) to listOf("swipe left", "swipe to the left"),
            AgentAction.Swipe(ScrollDirection.UP) to listOf("swipe up"),
            AgentAction.DoubleTap(null) to listOf("double tap", "double tap on the screen"),
            AgentAction.Zoom(true) to listOf("zoom in", "zoom in a bit"),
            AgentAction.Refresh to listOf("refresh", "refresh the page", "reload", "pull down to refresh"),
            AgentAction.PressEnter to listOf("press enter", "enter", "hit the enter key"),
            AgentAction.Phone(PhoneKey.RECENTS) to listOf("open recent apps", "show recents", "recent apps"),
            AgentAction.Phone(PhoneKey.PREVIOUS_APP) to listOf("switch to the previous app", "go back to the last app"),
            AgentAction.Phone(PhoneKey.NOTIFICATIONS) to listOf("show notifications", "open my notifications", "pull down the notification bar"),
            AgentAction.Phone(PhoneKey.VOLUME_UP) to listOf("volume up", "increase the volume", "turn the volume up", "turn up the volume", "louder", "raise volume"),
            AgentAction.Phone(PhoneKey.VOLUME_DOWN) to listOf("volume down", "decrease the volume", "turn it down", "lower the volume"),
            AgentAction.Phone(PhoneKey.MUTE) to listOf("mute", "mute the video", "mute the sound"),
            AgentAction.Phone(PhoneKey.PAUSE) to listOf("pause", "pause the video", "pause this song", "stop the music"),
            AgentAction.Phone(PhoneKey.PLAY) to listOf("play", "resume", "resume the video", "play it"),
            AgentAction.Phone(PhoneKey.NEXT_TRACK) to listOf("next song", "skip this song", "play the next track"),
            AgentAction.Phone(PhoneKey.SCREENSHOT) to listOf("take a screenshot", "screenshot", "take a screen shot"),
            AgentAction.Phone(PhoneKey.LOCK) to listOf("lock the phone", "lock my screen"),
            AgentAction.Phone(PhoneKey.TORCH_ON) to listOf("turn on the torch", "turn on the flashlight", "flashlight on"),
        )
        for ((action, phrases) in expected) for (phrase in phrases) {
            assertEquals(action, router.route(phrase), phrase)
        }
    }

    @Test
    fun whatDependsOnTheAppIsLeftToTheModel() {
        val router = CommandRouter(emptyList())
        listOf("next", "skip", "like this video", "click on search", "next video", "open the second email", "scroll to the comments", "go back and open wifi",
            "turn off night light", "play lofi music", "click next", "pause my subscription", "back up my photos", "zoom in on delhi", "stop the timer")
            .forEach { assertNull(router.route(it), it) }
    }

    @Test
    fun oneNamedTouchIsTheWholeTask() {
        assertTrue(TaskIntent.isWholeOf("click on search", AgentAction.Tap(1)))
        assertTrue(TaskIntent.isWholeOf("type hello there", AgentAction.Type(1, "hello there", false)))
        assertFalse(TaskIntent.isWholeOf("click on search", AgentAction.Scroll(null, ScrollDirection.DOWN)))
        assertFalse(TaskIntent.isWholeOf("click on search and type lofi", AgentAction.Tap(1)))
        assertFalse(TaskIntent.isWholeOf("press 5 then 6", AgentAction.Tap(1)))
        assertFalse(TaskIntent.isWholeOf("turn on dark theme", AgentAction.Tap(1)))
        assertTrue(TaskIntent.isWholeOf("set the media volume to 30 percent", AgentAction.SetSlider(1, 30)))
        assertFalse(TaskIntent.isWholeOf("set the volume to 30 percent and open maps", AgentAction.SetSlider(1, 30)))
        val up = AgentAction.Swipe(ScrollDirection.UP)
        for (once in listOf("go to the next video", "next", "next reel", "Skip this video.", "show me another one", "swipe up on this video", "swipe to the next short")) assertTrue(TaskIntent.isWholeOf(once, up), once)
        for (more in listOf("swipe up 6 times", "keep swiping up", "swipe up until video 10", "find the next video about cats", "go to the next video and like it", "next 5 videos")) assertFalse(TaskIntent.isWholeOf(more, up), more)
    }
}

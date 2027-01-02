package com.tapprentice.gemini

import com.tapprentice.agent.AgentAction
import com.tapprentice.agent.AgentLoop
import com.tapprentice.agent.InstalledApp
import com.tapprentice.agent.ScreenSerializer
import com.tapprentice.agent.ScreenSnapshot
import com.tapprentice.agent.SettingsPanel
import com.tapprentice.agent.StepRequest
import com.tapprentice.agent.TaskIntent
import com.tapprentice.agent.UiElement

/** What a picked option leads to. */
sealed interface Pick {
    data class Command(val line: String) : Pick
    /** Needs words, which a decision model can't produce. */
    data class Write(val field: UiElement) : Pick
    data object OpenApp : Pick
    data object OpenSettings : Pick
    data object AskUser : Pick
    data object Think : Pick
    /** Finished, with a result the user wants to hear. */
    data object Report : Pick
}

class Option(val key: String, val description: String, val pick: Pick)

/**
 * Turns a screen into a multiple-choice question. Only moves the agent loop would accept are offered,
 * because a decision model always picks something, even when nothing fits.
 */
object DecisionOptions {
    /** The API allows 255 options in one question. */
    private const val MAX_APPS = 254

    fun next(request: StepRequest, onlyPage: Boolean = false): List<Option> = buildList {
        val screen = request.screen
        val question = TaskIntent.isQuestion(request.goal)
        val holds = HOLD.containsMatchIn(request.goal.lowercase())
        val doubles = DOUBLE.containsMatchIn(request.goal.lowercase())
        for (e in screen.elements) {
            if (e.id <= 0 || !e.enabled) continue
            // Keys are sorted by the API, so numbers are padded to keep the order seen on screen.
            val number = e.id.toString().padStart(3, '0')
            val what = "${ScreenSerializer.describe(e)} [${place(e, screen)}]"
            if (holds && !e.scrollable) add(Option("hold_$number", "Touch and hold: $what", Pick.Command("hold #${e.id}")))
            if (doubles && !e.scrollable) add(Option("double_$number", "Double-tap: $what", Pick.Command("double #${e.id}")))
            when {
                e.editable -> if (!e.password) {
                    add(Option("type_$number", "Write text into: $what", Pick.Write(e)))
                    if (e.value != null) add(Option("clear_$number", "Erase the text in: $what", Pick.Command("clear #${e.id}")))
                }
                e.role == "slider" -> if (!question) {
                    val percent = TaskIntent.percent(request.goal)
                    add(Option("slide_$number", "Move the slider: $what", if (percent != null) Pick.Command("slide #${e.id} $percent") else Pick.Think))
                }
                e.scrollable -> Unit
                question && e.changesOption -> Unit
                exhausted(e, request.history) -> Unit
                else -> add(Option("tap_$number", "Tap: $what", Pick.Command("tap #${e.id}")))
            }
        }
        if (canScroll(screen)) {
            if (!hadNoEffect("Scroll down", request.history)) add(Option("scroll_down", "Scroll down, because what the task needs is probably further down", Pick.Command("scroll down")))
            // What was above has just been seen. Offering it again leads to scrolling up and down forever.
            if (request.history.lastOrNull()?.startsWith("Scroll") != true) add(Option("scroll_up", "Scroll back up", Pick.Command("scroll up")))
        }
        add(Option("go_back", "Go back to the previous screen, because the task asks for that or this screen is the wrong place", Pick.Command("back")))
        if (!onlyPage) add(Option("go_home", "Go to the phone's home screen, because the task asks for that", Pick.Command("home")))
        if (!question && !onlyPage) MOVES.forEach { (key, about, command) -> add(Option(key, about, Pick.Command(command))) }
        if (screen.elements.any { it.editable && it.focused && it.value != null }) {
            add(Option("press_enter", "Press the keyboard's Enter key to submit the text already typed", Pick.Command("submit")))
        }
        add(Option("wait", if (onlyPage) "Wait, because the page is still loading or it is the other side's turn" else "Wait, because the screen is still loading", Pick.Command("wait")))
        if (!onlyPage) add(Option("open_app", "Open a different app that the task needs", Pick.OpenApp))
        if (!onlyPage) add(Option("open_settings", "Open a page of the phone's settings that the task needs", Pick.OpenSettings))
        add(
            Option(
                "finished",
                if (question) "Finished: SCREEN already shows the answer to the task"
                else "Finished: every part of the task is done, as SCREEN or DONE SO FAR shows",
                Pick.Command("done"),
            )
        )
        if (!question) add(Option("finished_with_result", "Finished, and SCREEN shows a result the user asked for, such as a calculated number", Pick.Report))
        add(Option("ask_user", "Ask the user, because several items match equally well or a needed detail is missing", Pick.AskUser))
        add(Option("something_else", if (onlyPage) "None of these fits, or the step needs reasoning, such as the best move in a game" else "None of these fits, or the step needs reasoning, a timer or a calendar event", Pick.Think))
    }

    /** Lets "the one at the top right" or "the last one" be matched to a control. */
    private fun place(e: UiElement, s: ScreenSnapshot): String {
        if (s.width <= 0 || s.height <= 0) return "middle"
        val row = when (e.bounds.centerY * 100 / s.height) { in Int.MIN_VALUE..19 -> "top"; in 20..79 -> "middle"; else -> "bottom" }
        val column = when (e.bounds.centerX * 100 / s.width) { in Int.MIN_VALUE..32 -> " left"; in 33..66 -> ""; else -> " right" }
        return row + column
    }

    private val HOLD = Regex("\\b(?:hold|long[- ]?press(?:ing)?|select (?:several|multiple))\\b")
    private val DOUBLE = Regex("\\bdouble[- ]?(?:tap|click)\\b")

    private val MOVES = listOf(
        Triple("swipe_left", "Swipe left, to the next photo, story, card, page or tab", "swipe left"),
        Triple("swipe_right", "Swipe right, to the previous photo, story, card, page or tab", "swipe right"),
        Triple("swipe_up", "Swipe up, to the next short video, reel or full-screen post", "swipe up"),
        Triple("swipe_down", "Swipe down, to the previous short video, reel or full-screen post", "swipe down"),
        Triple("zoom_in", "Zoom in on a map, photo or page", "zoom in"),
        Triple("zoom_out", "Zoom out of a map, photo or page", "zoom out"),
        Triple("refresh", "Pull down to refresh or reload this screen", "refresh"),
        Triple("double_tap_screen", "Double-tap the middle of the screen, as when liking a post or video", "double"),
        Triple("media_play", "Play or resume the music or video", "phone play"),
        Triple("media_pause", "Pause the music or video", "phone pause"),
        Triple("media_next", "Skip to the next song in the music player", "phone next_track"),
        Triple("media_previous", "Go to the previous song in the music player", "phone previous_track"),
        Triple("volume_up", "Turn the sound volume up", "phone volume_up"),
        Triple("volume_down", "Turn the sound volume down", "phone volume_down"),
        Triple("recent_apps", "Show the recently used apps", "phone recents"),
        Triple("notifications", "Open the notifications", "phone notifications"),
        Triple("quick_settings", "Open the quick settings panel", "phone quick_settings"),
        Triple("screenshot", "Take a screenshot", "phone screenshot"),
    )

    fun apps(installed: List<InstalledApp>): List<Pair<String, InstalledApp>> =
        installed.sortedBy { it.label.lowercase() }.take(MAX_APPS).mapIndexed { i, app -> "app_" + i.toString().padStart(3, '0') to app }

    fun settings(): Map<String, String> = SettingsPanel.entries.associate { p ->
        p.name.lowercase() to when (p) {
            SettingsPanel.MAIN -> "The main list of settings, when no other page fits"
            SettingsPanel.WIFI -> "Wi-Fi networks"
            SettingsPanel.BLUETOOTH -> "Bluetooth devices"
            SettingsPanel.DISPLAY -> "Dark theme, brightness, refresh rate, screen timeout, font size, rotation"
            SettingsPanel.SOUND -> "Volume, ringtone, vibration, do not disturb"
            SettingsPanel.BATTERY -> "Battery percentage, battery saver, battery use"
            SettingsPanel.APPS -> "Installed apps, their permissions and storage"
            SettingsPanel.LOCATION -> "Location access"
            SettingsPanel.STORAGE -> "Used and free storage"
            SettingsPanel.NOTIFICATIONS -> "Notification settings"
            SettingsPanel.DATE -> "Date, time, time zone, 24-hour format"
            SettingsPanel.DEVELOPER -> "Developer options, USB debugging"
            SettingsPanel.ABOUT -> "Phone model, Android version, build number"
        }
    }

    private fun canScroll(s: ScreenSnapshot) = s.truncated || s.elements.any { it.scrollable }

    /** The loop stops the task when a step is repeated too often, so a spent one is no longer offered. */
    private fun exhausted(e: UiElement, history: List<String>): Boolean {
        val label = AgentLoop.describe(AgentAction.Tap(e.id), e)
        return hadNoEffect(label, history) || history.count { it == label } >= MAX_SAME_TAP
    }

    private fun hadNoEffect(label: String, history: List<String>) = history.lastOrNull()?.startsWith("$label, but ") == true

    private const val MAX_SAME_TAP = 3
}

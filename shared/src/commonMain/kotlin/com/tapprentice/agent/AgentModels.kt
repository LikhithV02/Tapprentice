package com.tapprentice.agent

/** GUIDE points at controls and lets the user act. ACT performs the steps itself. */
enum class AgentMode { GUIDE, ACT }

data class InstalledApp(val label: String, val packageName: String)

data class ConfirmationRequest(val action: String, val reason: String)

sealed interface AgentState {
    data object Idle : AgentState
    data object Observing : AgentState
    data object Planning : AgentState
    data class Executing(val description: String) : AgentState
    data object Verifying : AgentState
    data class AwaitingConfirmation(val request: ConfirmationRequest) : AgentState
    data class AwaitingAnswer(val question: String) : AgentState
    /** Guide mode: the control is highlighted and the user performs the step. */
    data class AwaitingUser(val instruction: String) : AgentState
    data object Interrupted : AgentState
    /** [yours] when the rest is for the user to do. */
    data class Completed(val message: String, val yours: Boolean = false) : AgentState
    data class Failed(val reason: String) : AgentState

    val isRunning: Boolean
        get() = when (this) {
            Idle, Interrupted, is Completed, is Failed -> false
            else -> true
        }
}

enum class ScrollDirection {
    UP, DOWN, LEFT, RIGHT;

    val isSideways: Boolean get() = this == LEFT || this == RIGHT
}

enum class SettingsPanel { MAIN, WIFI, BLUETOOTH, DISPLAY, SOUND, BATTERY, APPS, LOCATION, STORAGE, NOTIFICATIONS, DATE, DEVELOPER, ABOUT }

/** Things the phone itself does, whatever app is open. [words] is what the user is told. */
enum class PhoneKey(val words: String) {
    RECENTS("Opened recent apps"), PREVIOUS_APP("Switched to the previous app"), NOTIFICATIONS("Opened notifications"),
    QUICK_SETTINGS("Opened quick settings"), LOCK("Locked the phone"), SCREENSHOT("Took a screenshot"),
    VOLUME_UP("Turned the volume up"), VOLUME_DOWN("Turned the volume down"), MUTE("Muted the sound"), UNMUTE("Unmuted the sound"),
    PLAY("Pressed play"), PAUSE("Pressed pause"), NEXT_TRACK("Skipped to the next track"), PREVIOUS_TRACK("Went to the previous track"),
    TORCH_ON("Turned the torch on"), TORCH_OFF("Turned the torch off"),
}

sealed interface AgentAction {
    data class Phone(val key: PhoneKey) : AgentAction
    /** A finger flick across the middle of the screen, for feeds, stories, photos and tabs. */
    data class Swipe(val direction: ScrollDirection) : AgentAction
    data class ScrollToEnd(val direction: ScrollDirection) : AgentAction
    /** Without an id it lands in the middle of the screen, as when liking a video. */
    data class DoubleTap(val id: Int?) : AgentAction
    data class Zoom(val closer: Boolean) : AgentAction
    data object Refresh : AgentAction
    /** The keyboard's Enter, Search or Send key, in the field being edited. */
    data object PressEnter : AgentAction
    data class ClearText(val id: Int) : AgentAction
    data class SetSlider(val id: Int, val percent: Int) : AgentAction
    data class OpenApp(val name: String) : AgentAction
    data class OpenSettings(val panel: SettingsPanel) : AgentAction
    data class Tap(val id: Int) : AgentAction
    data class LongPress(val id: Int) : AgentAction
    /** Coordinates are normalised to 0..1000 so they do not depend on screen resolution. */
    data class TapPoint(val x: Int, val y: Int) : AgentAction
    data class Type(val id: Int, val text: String, val submit: Boolean) : AgentAction
    data class Scroll(val id: Int?, val direction: ScrollDirection) : AgentAction
    data object Back : AgentAction
    data object Home : AgentAction
    data object Wait : AgentAction
    data class SetTimer(val seconds: Int) : AgentAction
    /** Opens the calendar editor prefilled. The user still presses Save. Times are ISO local date-times. */
    data class AddEvent(val title: String, val start: String?, val end: String?, val location: String?) : AgentAction
    data class Ask(val question: String) : AgentAction
    data class Done(val message: String) : AgentAction
    data class GiveUp(val reason: String) : AgentAction

    val targetId: Int?
        get() = when (this) {
            is Tap -> id
            is LongPress -> id
            is Type -> id
            is Scroll -> id
            is DoubleTap -> id
            is ClearText -> id
            is SetSlider -> id
            else -> null
        }

    fun withTarget(newId: Int): AgentAction = when (this) {
        is Tap -> copy(id = newId)
        is LongPress -> copy(id = newId)
        is Type -> copy(id = newId)
        is Scroll -> copy(id = newId)
        is DoubleTap -> copy(id = newId)
        is ClearText -> copy(id = newId)
        is SetSlider -> copy(id = newId)
        else -> this
    }
}

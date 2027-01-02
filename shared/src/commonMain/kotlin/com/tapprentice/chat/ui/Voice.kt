package com.tapprentice.chat.ui

enum class Hearing {
    OFF, LISTENING,
    /** The user has stopped speaking and the words are being worked out. */
    WORKING,
}

/** The two voice buttons beside the message box, where the phone has them. */
class VoiceButtons(
    val hearing: Hearing,
    /** Why one of them did not work. */
    val problem: Problem?,
    /** Says one message, or stops listening. */
    val onMic: () -> Unit,
    /** Leaves the app and goes on by voice in the floating panel. */
    val onSession: () -> Unit,
    val onProblemSeen: () -> Unit,
) {
    /** [inSettings] when that is where it can be put right. */
    class Problem(val text: String, val inSettings: Boolean = false)
}

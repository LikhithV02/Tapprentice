package com.tapprentice.agent

/** Things Android can report directly, which is instant and never wrong. */
enum class DeviceFact { ANDROID_VERSION, PHONE_MODEL, BATTERY_LEVEL, STORAGE }

/** What the user's own words allow, worked out without the model. */
object TaskIntent {
    private val CHANGE = Regex(
        "\\b(turn|switch|set|change|enable|disable|toggle|make|select|choose|pick|tick|untick|uncheck|mark|activate|deactivate|" +
            "mute|unmute|hide|unhide|increase|decrease|lower|raise|reduce|slide|drag|move|use|connect|disconnect|add|put|start|stop|pause|silence|limit|allow|block)\\b"
    )
    private val QUESTION = Regex(
        "\\b(what|what's|whats|which|who|when|where|why|how|tell me|find out|look up|read|summari[sz]e|explain|describe|check|see if|is|are|does|do i)\\b"
    )

    private val SETTINGS_TOPICS = listOf(
        SettingsPanel.ABOUT to "android version|software version|phone model|model (?:name|number)|which phone",
        SettingsPanel.STORAGE to "storage|free space|space (?:is )?left|disk space",
        SettingsPanel.BATTERY to "battery saver|battery (?:level|percentage|usage|life)",
        SettingsPanel.DISPLAY to "dark (?:mode|theme)|light (?:mode|theme)|brightness|refresh rate|screen timeout|auto[- ]?rotate|font size|night light",
        SettingsPanel.BLUETOOTH to "bluetooth",
        SettingsPanel.WIFI to "wi-?fi",
        SettingsPanel.SOUND to "ringtone|dial ?pad tones?|ring volume|media volume|alarm volume|vibration|do not disturb",
        SettingsPanel.DATE to "time ?zone|time format|24[- ]hour|date and time",
        SettingsPanel.DEVELOPER to "developer options|usb debugging",
    ).map { (panel, words) -> panel to Regex("\\b(?:$words)\\b") }
    private val FACTS = listOf(
        DeviceFact.ANDROID_VERSION to Regex("\\bandroid version\\b|\\bversion of android\\b"),
        DeviceFact.PHONE_MODEL to Regex("\\b(?:phone model|model of (?:this|my) phone|which phone)\\b"),
        DeviceFact.BATTERY_LEVEL to Regex("\\bbattery (?:level|percentage)\\b|\\bhow much battery\\b"),
        DeviceFact.STORAGE to Regex("\\b(?:storage|space) (?:is |do i have )?(?:left|free|available|used)\\b|\\bfree (?:storage|space)\\b"),
    )

    fun deviceFact(goal: String): DeviceFact? {
        val g = goal.lowercase()
        // "... and message it to Rahul" needs more than the fact.
        if (!isQuestion(g) && !g.startsWith("how much")) return null
        if (Regex("\\b(?:then|send|message|email|write|type)\\b").containsMatchIn(g)) return null
        return FACTS.firstOrNull { it.second.containsMatchIn(g) }?.first
    }

    private val ABOUT_THIS_SCREEN = Regex("\\b(this|here|on (?:my|the) screen|in the app)\\b")

    /**
     * The settings page a request is plainly about. Finding it through menus is where a small model
     * gets lost, so the agent starts there and leaves the reading or changing to the model.
     */
    fun settingsPage(goal: String): SettingsPanel? {
        val g = goal.lowercase()
        if (ABOUT_THIS_SCREEN.containsMatchIn(g) && !g.contains("this phone")) return null
        if (!questionWords(g) && !changeWords(g)) return null
        return SETTINGS_TOPICS.filter { it.second.containsMatchIn(g) }.map { it.first }.singleOrNull()
    }

    /**
     * The user plainly asked for a setting or option to be changed. "What is it set to" and "check if
     * it is on, if not turn it on" contain both kinds of word, so they count as neither, and changing
     * something then needs a confirmation.
     */
    fun asksForChange(goal: String): Boolean = (changeWords(goal) || TOUCH.containsMatchIn(CommandRouter.normalise(goal))) && !questionWords(goal)

    private val WHOLE_SCREEN = Regex("\\b(?:on (?:my|the|this) screen|(?:this|my|the) screen|what am i looking at|(?:summari[sz]e|explain|describe|read) this)\\b")

    /** Asks about what is showing right now, so there is nothing to plan or open. */
    fun isAboutThisScreen(goal: String): Boolean = isQuestion(goal) && WHOLE_SCREEN.containsMatchIn(goal.lowercase())

    private val REQUEST = Regex(
        "^(?:open|launch|start|stop|go|show|find|search|look|play|call|message|send|text|email|write|type|reply|add|create|make|set|turn|switch|" +
            "change|enable|disable|increase|decrease|raise|lower|mute|unmute|take|scroll|tap|press|close|read|summari[sz]e|explain|describe|tell|" +
            "check|remind|navigate|book|order|share|delete|remove|save|copy|translate|give|help|use|connect|disconnect|scan|download|" +
            "return|pull|flick|capture|continue|bring|view|see|get|click|press|hit|select|choose|pick|swipe|long|double|hold|pause|resume|unpause|skip|next|previous|refresh|reload|zoom|clear|submit|enter|" +
            "like|unlike|follow|unfollow|subscribe|lock|unlock|paste|cut|undo|redo|fast|rewind|dismiss|expand|collapse|drag|slide|move|volume|louder|quieter|" +
            "hang|answer|accept|decline|reject|join|leave|log|sign|install|update|upload|post|comment|record|minimi[sz]e|exit|back|home|switch|filter|sort|" +
            "what|what's|whats|which|who|who's|when|where|where's|why|how|is|are|do|does|can|could|will)\\b"
    )
    private val CORRECTION = Regex("^(?:wait|no|actually|instead|not|sorry|i meant|i mean|rather|hold on)\\b")

    /**
     * Speech that is addressed to the agent. The microphone also hears people nearby, and their
     * conversation must not become a task. Typed text is never filtered.
     */
    fun soundsLikeRequest(spoken: String, taskRunning: Boolean): Boolean {
        val t = CommandRouter.normalise(spoken)
        if (t.split(' ').size < 2 && !CommandRouter.isStop(t)) return t in ONE_WORD
        return REQUEST.containsMatchIn(t) || (taskRunning && CORRECTION.containsMatchIn(t))
    }

    private val ONE_WORD = setOf(
        "back", "home", "play", "pause", "resume", "next", "previous", "skip", "refresh", "reload", "mute", "unmute", "submit", "enter",
        "send", "search", "louder", "quieter", "like", "copy", "paste", "undo", "close", "screenshot",
    )

    private val PERCENT = Regex("\\b(\\d{1,3}) ?(?:%|percent|per cent)")

    /** The level a slider was asked to go to, when the words give one. */
    fun percent(goal: String): Int? {
        val g = goal.lowercase()
        PERCENT.findAll(g).singleOrNull()?.let { m -> return m.groupValues[1].toInt().takeIf { it <= 100 } }
        return when {
            Regex("\\b(?:half|halfway|middle)\\b").containsMatchIn(g) -> 50
            Regex("\\b(?:max|maximum|full|highest)\\b").containsMatchIn(g) -> 100
            Regex("\\b(?:min|minimum|lowest|zero)\\b").containsMatchIn(g) -> 0
            else -> null
        }
    }

    private val SIDEWAYS = Regex("\\b(?:swipe|slide|flick|next|previous|left|right)\\b")

    fun asksToMoveSideways(goal: String): Boolean = SIDEWAYS.containsMatchIn(goal.lowercase())

    private val TOUCH = Regex("^(?:tap|click|press|hit|select|choose|pick|long[- ]press|press and hold|hold|double[- ](?:tap|click))\\b(.*)")
    private val WRITE = Regex("^(?:type|write|enter)\\b(.*)")
    private val MORE_STEPS = Regex("\\b(?:and|then|after|until|every|all|each|both|twice|times)\\b|,")

    /**
     * True when the user named one single touch and [action] was it, so there is nothing left to work
     * out. Carrying on would risk pressing something they never asked for.
     */
    fun isWholeOf(goal: String, action: AgentAction): Boolean {
        val g = CommandRouter.normalise(goal)
        // Sliders have steps, so 30% may read back as 27% and look unfinished.
        if (action is AgentAction.SetSlider) return percent(g) == action.percent && !MORE_STEPS.containsMatchIn(g)
        val (rest, fits) = TOUCH.find(g)?.let { it.groupValues[1] to (action is AgentAction.Tap || action is AgentAction.LongPress || action is AgentAction.DoubleTap) }
            ?: WRITE.find(g)?.let { it.groupValues[1] to (action is AgentAction.Type && !action.submit) } ?: return false
        return fits && !MORE_STEPS.containsMatchIn(rest)
    }

    /** The user only wants to know something. */
    fun isQuestion(goal: String): Boolean = questionWords(goal) && !changeWords(goal)

    private fun changeWords(goal: String) = CHANGE.containsMatchIn(goal.lowercase())
    private fun questionWords(goal: String) = QUESTION.containsMatchIn(goal.lowercase())
}

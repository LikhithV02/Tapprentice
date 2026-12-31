package com.tapprentice.agent

/**
 * Handles commands that need no model at all. It only matches a whole utterance, so anything it is
 * unsure about falls through to the model.
 */
class CommandRouter(private val apps: List<InstalledApp>) {

    fun route(utterance: String): AgentAction? {
        val t = normalise(utterance)
        direct(t)?.let { return it }
        TIMER.matchEntire(t)?.let { m ->
            val n = number(m.groupValues[1]) ?: return null
            val unit = when (m.groupValues[2][0]) { 'h' -> 3600; 'm' -> 60; else -> 1 }
            return (n * unit).takeIf { it in 1..86_400 }?.let(AgentAction::SetTimer)
        }
        SETTINGS.matchEntire(t)?.let { m -> panel(m.groupValues[1])?.let { return AgentAction.OpenSettings(it) } }
        OPEN.matchEntire(t)?.takeUnless { SEVERAL_STEPS.containsMatchIn(it.groupValues[1]) }?.let { m -> findApp(m.groupValues[1])?.let {
            // Opening Settings as an app returns to whatever page was open last.
            return if (it.label == "Settings") AgentAction.OpenSettings(SettingsPanel.MAIN) else AgentAction.OpenApp(it.label)
        } }
        return null
    }

    /** The opening step of "open X and ...", which can run before the model plans the rest. */
    fun leading(utterance: String): AgentAction? {
        val first = FIRST_STEP.find(normalise(utterance))?.groupValues?.get(1) ?: return null
        return route(first)?.takeIf { it is AgentAction.OpenApp || it is AgentAction.OpenSettings }
    }

    /** Matches app names loosely enough for speech ("what's app"), but never guesses between two apps. */
    fun findApp(name: String): InstalledApp? {
        val q = key(name).removeSuffix("app").ifEmpty { key(name) }
        val full = key(name)
        if (full.length < 2) return null
        fun unique(p: (String) -> Boolean) = apps.filter { p(key(it.label)) }.distinctBy { it.packageName }.singleOrNull()
        apps.firstOrNull { key(it.label) == full }?.let { return it }
        apps.firstOrNull { key(it.label) == q }?.let { return it }
        apps.firstOrNull { key(it.label) == full + "s" || key(it.label) + "s" == full }?.let { return it }
        if (q.length >= 3) unique { it.startsWith(q) }?.let { return it }
        if (q.length >= 4) unique { it.contains(q) }?.let { return it }
        // People say "Google Maps", while the launcher just says "Maps".
        if (name.trim().startsWith("google ", ignoreCase = true)) findApp(name.trim().substring(7))?.let { return it }
        if (full.length < 4) return null
        val match = SoundMatch.best(name, apps.map { it.label }) ?: return null
        return apps.firstOrNull { it.label == match }
    }

    /**
     * Commands with only one possible meaning. "Next" or "like" depend on the app, so they are left
     * to the model.
     */
    private fun direct(t: String): AgentAction? = DIRECT.firstNotNullOfOrNull { (words, action) -> action.takeIf { words.matches(t) } }

    companion object {
        private const val PRESS = "(?:(?:go|tap|click|press|hit|use|do|take me|return|switch|navigate)(?: on)?(?: to)? )?(?:the |my |a )?"
        private const val SOUND = "(?: the| this| my)?(?: video| music| song| audio| playback| track| movie)?"
        private val DIRECT: List<Pair<Regex, AgentAction>> = listOf(
            "$PRESS(?:back|backwards?|previous (?:page|screen))(?: (?:button|key|once|one (?:page|screen|step)|to the (?:previous|last) (?:page|screen)|a (?:page|screen)))?" to AgentAction.Back,
            "$PRESS(?:home|home ?screen|main screen)(?: (?:button|key|page))?|(?:close|exit|leave|minimi[sz]e)(?: (?:the|this))? app" to AgentAction.Home,
            "scroll(?: (?:down|further|more))*(?: (?:the|this)(?: page| screen| list)?)?(?: a (?:bit|little))?" to AgentAction.Scroll(null, ScrollDirection.DOWN),
            "scroll(?: back)? up(?: (?:the|this)(?: page| screen| list)?)?(?: a (?:bit|little))?" to AgentAction.Scroll(null, ScrollDirection.UP),
            "(?:scroll|go)(?: (?:up|all the way|all the way up|back))? to the (?:very )?top(?: of .+)?" to AgentAction.ScrollToEnd(ScrollDirection.UP),
            "(?:scroll|go)(?: (?:down|all the way|all the way down))? to the (?:very )?(?:bottom|end)(?: of .+)?" to AgentAction.ScrollToEnd(ScrollDirection.DOWN),
            "(?:swipe|flick)(?: to the| to)? left" to AgentAction.Swipe(ScrollDirection.LEFT),
            "(?:swipe|flick)(?: to the| to)? right" to AgentAction.Swipe(ScrollDirection.RIGHT),
            "(?:swipe|flick) up" to AgentAction.Swipe(ScrollDirection.UP),
            "(?:swipe|flick) down" to AgentAction.Swipe(ScrollDirection.DOWN),
            "double[- ](?:tap|click)(?: (?:the|on the) (?:screen|video|middle))?" to AgentAction.DoubleTap(null),
            "zoom in(?: a (?:bit|little))?" to AgentAction.Zoom(true),
            "zoom out(?: a (?:bit|little))?" to AgentAction.Zoom(false),
            "(?:refresh|reload)(?: (?:the|this))?(?: page| screen| feed| list)?|pull(?: down)? to refresh" to AgentAction.Refresh,
            "$PRESS(?:enter|return)(?: (?:button|key))?" to AgentAction.PressEnter,
            "(?:open|show|see|view)?(?: me)? ?(?:the |my |all )?(?:recents?|recent apps?|app switcher|open apps)" to AgentAction.Phone(PhoneKey.RECENTS),
            "(?:switch|go)(?: back)? to (?:the |my )?(?:previous|last) app|switch apps?" to AgentAction.Phone(PhoneKey.PREVIOUS_APP),
            "(?:open|show|check|see|pull down)(?: me)? (?:the |my )?(?:notifications?|notification (?:panel|shade|bar))" to AgentAction.Phone(PhoneKey.NOTIFICATIONS),
            "(?:open|show|pull down)(?: me)? (?:the |my )?(?:quick settings|control (?:center|centre|panel))" to AgentAction.Phone(PhoneKey.QUICK_SETTINGS),
            "(?:lock|turn off) (?:the |my )?(?:phone|screen|display)" to AgentAction.Phone(PhoneKey.LOCK),
            "(?:take|capture|grab)?(?: a| the)? ?screen ?shot(?: of .+)?" to AgentAction.Phone(PhoneKey.SCREENSHOT),
            "(?:turn (?:the |up the )?)?volume up|(?:increase|raise|turn up)(?: the)? (?:volume|sound)|turn (?:it|the volume|the sound) up|(?:make it )?louder" to AgentAction.Phone(PhoneKey.VOLUME_UP),
            "(?:turn (?:the |down the )?)?volume down|(?:decrease|reduce|lower|turn down)(?: the)? (?:volume|sound)|turn (?:it|the volume|the sound) down|(?:make it )?quieter" to AgentAction.Phone(PhoneKey.VOLUME_DOWN),
            "mute$SOUND(?: volume| sound| phone)?" to AgentAction.Phone(PhoneKey.MUTE),
            "unmute$SOUND(?: volume| sound| phone)?" to AgentAction.Phone(PhoneKey.UNMUTE),
            "(?:pause|stop)(?: the| this| my)? (?:video|music|song|audio|playback|track|movie)|pause" to AgentAction.Phone(PhoneKey.PAUSE),
            "(?:resume|unpause|continue)$SOUND|play(?: (?:it|again|the (?:video|music|song)))?" to AgentAction.Phone(PhoneKey.PLAY),
            "(?:play |skip to |go to )?(?:the )?next (?:song|track)|skip (?:this |the )?(?:song|track)" to AgentAction.Phone(PhoneKey.NEXT_TRACK),
            "(?:play |go (?:back )?to )?(?:the )?(?:previous|last) (?:song|track)" to AgentAction.Phone(PhoneKey.PREVIOUS_TRACK),
            "(?:turn|switch) on(?: the| my)? (?:torch|flash ?light)|(?:torch|flash ?light) on" to AgentAction.Phone(PhoneKey.TORCH_ON),
            "(?:turn|switch) off(?: the| my)? (?:torch|flash ?light)|(?:torch|flash ?light) off" to AgentAction.Phone(PhoneKey.TORCH_OFF),
        ).map { (words, action) -> Regex(words) to action }

        private val OPEN = Regex("(?:open|launch|start)(?: up)? (?:the |my )?(.+)")
        private val SEVERAL_STEPS = Regex("\\b(?:and|then)\\b")
        private val FIRST_STEP = Regex("^(.+?),? (?:and then|and|then) ")
        private val SETTINGS = Regex("(?:open|show|go to|launch)(?: me)?(?: the| my)? (.+?) settings?")
        private val TIMER = Regex("(?:set|start)(?: a| the)? timer (?:for|to) (.+?) (hours?|minutes?|mins?|seconds?|secs?)")
        private val POLITE = Regex("^(?:(?:hey |ok |okay )?(?:tapprentice|tap apprentice|tap prentice)|please|can you|could you|would you|kindly)[, ]+")
        private val STOP = setOf("stop", "cancel", "stop it", "stop that", "cancel that", "cancel it", "never mind", "nevermind", "abort", "quit")
        private val NO = setOf("no", "nope", "don't", "do not", "no thanks", "don't do it", "no don't")
        private val UNITS = listOf(
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve",
            "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
        )
        private val TENS = listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")

        /** One of the fixed commands for the phone itself, which do not name an app or anything on screen. */
        fun isDirect(text: String) = normalise(text).let { t -> DIRECT.any { it.first.matches(t) } }

        fun isStop(text: String) = normalise(text) in STOP
        fun isNo(text: String) = normalise(text) in NO || isStop(text)

        internal fun normalise(text: String): String {
            var t = text.lowercase().replace('’', '\'').replace(Regex("\\s+"), " ").trim().trimEnd('.', '!', '?', ',')
            while (true) {
                val next = t.replace(POLITE, "")
                if (next == t) break
                t = next
            }
            return t.removeSuffix(" please").trim()
        }

        internal fun number(s: String): Int? {
            s.toIntOrNull()?.let { return it }
            if (s == "a" || s == "an") return 1
            UNITS.indexOf(s).takeIf { it >= 0 }?.let { return it }
            val parts = s.split(' ', '-')
            val tens = TENS.indexOf(parts[0]).takeIf { it >= 0 }?.let { (it + 2) * 10 } ?: return null
            if (parts.size == 1) return tens
            val unit = UNITS.indexOf(parts[1])
            return if (parts.size == 2 && unit in 1..9) tens + unit else null
        }

        private fun panel(name: String): SettingsPanel? = when (name.replace("-", "").replace(" ", "")) {
            "wifi", "internet", "network" -> SettingsPanel.WIFI
            "bluetooth" -> SettingsPanel.BLUETOOTH
            "display", "screen", "brightness" -> SettingsPanel.DISPLAY
            "sound", "volume" -> SettingsPanel.SOUND
            "battery" -> SettingsPanel.BATTERY
            "app", "apps" -> SettingsPanel.APPS
            "location" -> SettingsPanel.LOCATION
            "storage" -> SettingsPanel.STORAGE
            "notification", "notifications" -> SettingsPanel.NOTIFICATIONS
            "developer" -> SettingsPanel.DEVELOPER
            else -> null
        }

        private fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    }
}

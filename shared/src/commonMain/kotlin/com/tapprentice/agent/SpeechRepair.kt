package com.tapprentice.agent

/** What the user most likely said, given what this phone can do. */
data class Heard(
    val text: String,
    /** Apps that fit about equally well. Not empty means the user has to pick. */
    val choices: List<String> = emptyList(),
)

/** Corrects names in a transcript. Only used for speech: typed text is taken as written. */
class SpeechRepair(private val apps: List<InstalledApp>) {
    private val router = CommandRouter(apps)

    /** As [repair], but keeps capitals where nothing was repaired, since they mark names. */
    fun repairKeepingCase(transcript: String): Heard {
        val repaired = repair(transcript)
        val plain = transcript.trim().trimEnd('.', '!', '?', ',')
        return if (repaired.choices.isEmpty() && repaired.text == plain.lowercase()) Heard(plain) else repaired
    }

    fun repair(transcript: String): Heard {
        val t = tidy(transcript)
        // "Open recent apps" and "open notifications" are not app names.
        if (CommandRouter.isDirect(t)) return Heard(t)
        // "Open" is short and easily lost, and nobody says only an app's name for another reason.
        apps.firstOrNull { it.label.equals(t, ignoreCase = true) }?.let { return Heard("open ${it.label}") }
        OPEN.matchEntire(t)?.let { m ->
            // "open whatsapp and message rahul": only the part before "and" is an app name.
            val split = AND.find(m.groupValues[1])
            val name = split?.let { m.groupValues[1].substring(0, it.range.first) } ?: m.groupValues[1]
            val rest = split?.let { m.groupValues[1].substring(it.range.first) }.orEmpty()
            if (name.endsWith(" settings")) return Heard("open $name$rest")
            router.findApp(name)?.let { return Heard("open ${it.label}$rest") }
            val close = SoundMatch.rank(name, apps.map { it.label }).take(MAX_CHOICES).map { it.name }
            return Heard("open $name$rest", if (rest.isEmpty()) close else emptyList())
        }
        TOGGLE.matchEntire(t)?.let { m ->
            val on = m.groupValues[1] in setOf("on", "one", "an")
            // Stricter than for apps: opening the wrong app is harmless, changing the wrong setting is not.
            SoundMatch.best(m.groupValues[2], TOGGLES, limit = 0.30, lead = 0.08)?.let { return Heard("turn ${if (on) "on" else "off"} $it") }
        }
        return Heard(t)
    }

    companion object {
        private const val MAX_CHOICES = 3
        private val OPEN = Regex("(?:open|opened|opens|launch|start)(?: up)?[, ]+(?:the |my )?(?!.*\\btimer\\b)(.+)")
        private val AND = Regex(",? (?:and then|and|then) ")
        private val TOGGLE = Regex("(?:turn|tun|ton|switch) (on|one|an|off|of)(?: the| my)? (.+)")
        private val TOGGLES = listOf(
            "dark theme", "dark mode", "bluetooth", "wifi", "location", "auto rotate", "airplane mode", "mobile data",
            "hotspot", "battery saver", "do not disturb", "flashlight", "adaptive brightness",
        )
        private val PUNCTUATION = Regex("[\"\u201C\u201D.!?;:]+(?= |$)|^[\"\u201C\u201D]+")
        private val STUTTER = Regex("\\b(\\w+)(?:[ ,]+\\1\\b){2,}")

        fun tidy(raw: String): String = raw.lowercase().replace('\u2019', '\'')
            .replace(PUNCTUATION, "")
            // Speech models sometimes repeat a short word many times when the recording is mostly silence.
            .replace(STUTTER, "$1")
            .replace("blue tooth", "bluetooth").replace("wi-fi", "wifi").replace("wi fi", "wifi")
            .replace(Regex("\\bset (?:our|her|the|8) timer"), "set a timer")
            .replace(Regex("\\s+"), " ").trim().trim(',')
    }
}

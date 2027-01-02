package com.tapprentice.offer

import com.tapprentice.chat.TaskReport
import com.tapprentice.web.WebScreen
import io.ktor.http.encodeURLParameter

class OfferValue(val name: String, val about: String, val required: Boolean = true, val choices: List<String> = emptyList())

/**
 * What can be prepared for the user on a phone that lets no app tap in another. [tool] is its name for Gemini.
 * The user sees every value on a card, and finishes most of them in the app that opens.
 */
enum class OfferKind(val tool: String, val about: String, val values: List<OfferValue>) {
    MESSAGE(
        "write_message", "Opens WhatsApp or Messages with a message already written. The user picks the person if no number is given, and presses Send.",
        listOf(
            OfferValue("app", "Where to write it.", choices = listOf("WhatsApp", "Messages")), OfferValue("text", "The whole message, in the user's own words if they gave any."),
            OfferValue("person", "Who it is for, as the user said it. Shown to the user only.", required = false),
            OfferValue("number", "The phone number with country code, only if the user gave one. Never guess it.", required = false),
        ),
    ),
    MAIL(
        "write_mail", "Opens a new mail, filled in. The user presses Send.",
        listOf(OfferValue("to", "The mail address, only if the user gave one. Never guess it.", required = false), OfferValue("subject", "The subject."), OfferValue("text", "The whole mail.")),
    ),
    EVENT(
        "add_event", "Opens a new calendar event, filled in. The user presses Add.",
        listOf(OfferValue("title", "What it is."), OfferValue("start", START), OfferValue("end", "When it ends, in the same form. An hour later if not given.", required = false), OfferValue("place", "Where.", required = false)),
    ),
    REMINDER("add_reminder", "Saves a reminder in the Reminders app.", listOf(OfferValue("title", "What to remember."), OfferValue("start", START, required = false))),
    ALARM(
        "set_alarm", "Sets a real alarm that rings, also in Silent mode. Use this for alarms and for waking up. For a timer, work out the time it ends.",
        listOf(
            OfferValue("time", "When it rings, as 07:00 or 18:30."), OfferValue("title", "What it is for, in a few words. Leave it out if the user gave no reason.", required = false),
            OfferValue("days", "Only if it repeats: the weekdays, as Mon,Tue,Wed,Thu,Fri,Sat,Sun.", required = false),
            OfferValue("date", "Only if it is for one day later than the next time it is that time, as 2027-01-31.", required = false),
        ),
    ),
    SHORTCUT(
        "run_shortcut", "Runs a shortcut the user has made in Apple's Shortcuts app.",
        listOf(OfferValue("name", "Its exact name, as the user said it. Ask if you don't know it."), OfferValue("text", "Text to give it, if it needs any.", required = false)),
    ),
    APP("open_app", "Opens an app on the iPhone. It can only be opened, not used. Only the listed apps can be opened.", listOf(OfferValue("app", "Which one.", choices = IPHONE_APPS.keys.toList()), OfferValue("steps", "Where to tap once it is open, as a short path like: General, then About. Names change between iOS versions, so if you are not sure of one for this version, say to use the search box in that app and what to type. Give this whenever the user wants something done inside the app.", required = false))),
    LINK("open_link", "Opens a web page, or a place or route in Apple Maps with an https://maps.apple.com link.", listOf(OfferValue("url", "The full https address."), OfferValue("title", "What it is, in a few words."))),
    WEB(
        "use_website", "Opens a website in the app's own browser and does something there by itself: reads, searches, taps, fills in, plays. The user watches and can stop it. It is not signed in anywhere, and it can't pay, sign in or solve a captcha.",
        listOf(
            OfferValue("url", "The full https address to start from. Only one you are sure exists. For a search use https://duckduckgo.com/?q=…"),
            OfferValue("goal", "The whole task on that website, as an instruction with everything it needs to know, and when it is finished. It does not see this conversation."),
        ),
    ),
}

/** Apps with a public way to open them. No payment, banking or trading app belongs here. */
internal val IPHONE_APPS = mapOf(
    "Settings" to "App-prefs:", "Messages" to "sms:", "Mail" to "message://", "Calendar" to "calshow://", "Reminders" to "x-apple-reminderkit://", "Notes" to "mobilenotes://",
    "Photos" to "photos-redirect://", "Files" to "shareddocuments://", "Maps" to "maps://", "Music" to "music://", "Health" to "x-apple-health://", "Shortcuts" to "shortcuts://", "App Store" to "itms-apps://",
    "WhatsApp" to "whatsapp://", "Telegram" to "tg://", "Instagram" to "instagram://", "Facebook" to "fb://", "X" to "twitter://", "LinkedIn" to "linkedin://", "YouTube" to "youtube://", "Spotify" to "spotify://",
    "Netflix" to "nflx://", "Gmail" to "googlegmail://", "Google Maps" to "comgooglemaps://", "Chrome" to "googlechrome://", "Slack" to "slack://", "Discord" to "discord://", "Zoom" to "zoomus://",
)

private const val START = "When it starts, in the phone's own time, as 2027-01-31T18:30."

data class Offer(val kind: OfferKind, val values: Map<String, String>) {
    private operator fun get(name: String) = values[name]?.trim().orEmpty()

    /** Everything the user agrees to, in full. */
    fun inWords(time: (String) -> String = { it }): String = when (kind) {
        OfferKind.MESSAGE -> "Write ${if (this["person"].isEmpty() && this["number"].isEmpty()) "a message" else "to ${listOf(this["person"], this["number"]).filter { it.isNotEmpty() }.joinToString(", ")}"} in ${this["app"]}\n“${this["text"]}”"
        OfferKind.MAIL -> "Write a mail${if (this["to"].isEmpty()) "" else " to ${this["to"]}"}\n${this["subject"]}\n\n${this["text"]}"
        OfferKind.EVENT -> "Add “${this["title"]}” to your calendar\n${time(this["start"])}${if (this["place"].isEmpty()) "" else "\n${this["place"]}"}"
        OfferKind.REMINDER -> "Remind you: ${this["title"]}${if (this["start"].isEmpty()) "" else "\n${time(this["start"])}"}"
        OfferKind.ALARM -> "Set an alarm for ${time(this["time"])}${if (this["title"].isEmpty()) "" else "\n${this["title"]}"}\n" + when {
            weekdays.size == 7 -> "Every day"
            weekdays.isNotEmpty() -> "Every " + weekdays.joinToString { DAYS[it - 1] }
            this["date"].isNotEmpty() -> "On ${time(this["date"])}"
            else -> "Once, the next time it is ${time(this["time"])}"
        }
        OfferKind.SHORTCUT -> "Run your shortcut “${this["name"]}”${if (this["text"].isEmpty()) "" else "\nWith: ${this["text"]}"}"
        OfferKind.APP -> "Open ${this["app"]}" + if (this["steps"].isEmpty()) "" else "\nThen tap: ${this["steps"]}\n(Names can differ on your iPhone)"
        OfferKind.WEB -> "On ${WebScreen.hostOf(this["url"])}\n${this["goal"]}"
        OfferKind.LINK -> "Open ${this["title"]}\n${this["url"]}"
    }

    val button: String get() = when (kind) {
        OfferKind.MESSAGE -> "Open ${this["app"]}"
        OfferKind.MAIL -> "Open Mail"
        OfferKind.EVENT -> "Open event"
        OfferKind.REMINDER -> "Save"
        OfferKind.ALARM -> "Set alarm"
        OfferKind.SHORTCUT -> "Run"
        OfferKind.APP, OfferKind.LINK -> "Open"
        OfferKind.WEB -> "Start"
    }

    /** Null for what is done without leaving the app. */
    fun link(): String? = when (kind) {
        OfferKind.MESSAGE -> {
            val number = this["number"].filter { it.isDigit() }
            // WhatsApp wants only digits, Messages also the plus.
            if (this["app"] == "WhatsApp") "https://wa.me/$number?text=${part(this["text"])}" else "sms:${if (number.isEmpty()) "" else "+$number"}&body=${part(this["text"])}"
        }
        OfferKind.MAIL -> "mailto:${part(this["to"])}?subject=${part(this["subject"])}&body=${part(this["text"])}"
        OfferKind.SHORTCUT -> "shortcuts://run-shortcut?name=${part(this["name"])}" + if (this["text"].isEmpty()) "" else "&input=text&text=${part(this["text"])}"
        OfferKind.APP -> IPHONE_APPS[this["app"]]
        OfferKind.LINK -> this["url"]
        OfferKind.EVENT, OfferKind.REMINDER, OfferKind.ALARM, OfferKind.WEB -> null
    }

    /** What is left for the user, or what was done. */
    fun afterwards(): String = when (kind) {
        OfferKind.MESSAGE -> "${this["app"]} has your message ready. ${if (this["number"].isEmpty()) "Choose the person and press Send there." else "Press Send there."}"
        OfferKind.MAIL -> "Your mail is ready. Press Send there."
        OfferKind.EVENT -> "Added to your calendar."
        OfferKind.REMINDER -> "Saved in Reminders."
        OfferKind.ALARM -> "The alarm is set. It isn't shown in the Clock app. To delete it, open Settings in Tapprentice."
        OfferKind.SHORTCUT -> "Started “${this["name"]}” in Shortcuts. I can't see how it went."
        OfferKind.APP -> "Opened ${this["app"]}. Apple lets me open it, but not see or tap inside." + if (this["steps"].isEmpty()) "" else " Tap: ${this["steps"]}."
        OfferKind.LINK, OfferKind.WEB -> "Opened."
    }

    /** For an alarm that repeats, 1 for Monday to 7 for Sunday. */
    val weekdays: List<Int> get() = this["days"].split(',').map { DAYS.indexOf(it.trim()) + 1 }.filter { it > 0 }.distinct().sorted()

    /** True when opening it is the whole task. */
    val endsHere: Boolean get() = kind != OfferKind.MESSAGE && kind != OfferKind.MAIL

    companion object {
        private val DAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        private val CLOCK = Regex("([01]\\d|2[0-3]):[0-5]\\d")
        private val LOCAL_DATE = Regex("\\d{4}-\\d{2}-\\d{2}")
        private val LOCAL_TIME = Regex("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(:\\d{2})?")

        /** Null when something it needs is missing or not allowed. */
        fun of(tool: String, given: Map<String, String>): Offer? {
            val kind = OfferKind.entries.firstOrNull { it.tool == tool } ?: return null
            val values = kind.values.associate { it.name to given[it.name]?.trim().orEmpty() }.filterValues { it.isNotEmpty() }
            val fits = kind.values.all { v ->
                val x = values[v.name] ?: return@all !v.required
                when (v.name) {
                    "start", "end" -> LOCAL_TIME.matches(x)
                    "time" -> CLOCK.matches(x)
                    "date" -> LOCAL_DATE.matches(x)
                    "days" -> x.split(',').all { it.trim() in DAYS }
                    // Anything else could start a payment or reach into an app.
                    "url" -> x.startsWith("https://", ignoreCase = true) && x.none { it.isWhitespace() }
                    "number" -> x.count { it.isDigit() } in 8..15 && x.none { it.isLetter() }
                    else -> v.choices.isEmpty() || x in v.choices
                }
            }
            return if (fits) Offer(kind, values) else null
        }

        private fun part(s: String) = s.encodeURLParameter(spaceToPlus = false)
    }
}

/** Carries out offers. Returns why it can't, or null, and then [onEnd] is called once, on the main thread. */
fun interface OfferAgent {
    fun run(offer: Offer, onEnd: (TaskReport) -> Unit): String?
}

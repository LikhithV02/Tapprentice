package com.tapprentice.offer

import com.tapprentice.chat.TaskReport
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
    SHORTCUT(
        "run_shortcut", "Runs a shortcut the user has made in Apple's Shortcuts app.",
        listOf(OfferValue("name", "Its exact name, as the user said it. Ask if you don't know it."), OfferValue("text", "Text to give it, if it needs any.", required = false)),
    ),
    LINK("open_link", "Opens a web page, or a place or route in Apple Maps with an https://maps.apple.com link.", listOf(OfferValue("url", "The full https address."), OfferValue("title", "What it is, in a few words."))),
}

private const val START = "When it starts, in the phone's own time, as 2027-01-31T18:30."

data class Offer(val kind: OfferKind, val values: Map<String, String>) {
    private operator fun get(name: String) = values[name]?.trim().orEmpty()

    /** Everything the user agrees to, in full. */
    fun inWords(time: (String) -> String = { it }): String = when (kind) {
        OfferKind.MESSAGE -> "Write ${if (this["person"].isEmpty() && this["number"].isEmpty()) "a message" else "to ${listOf(this["person"], this["number"]).filter { it.isNotEmpty() }.joinToString(", ")}"} in ${this["app"]}\n“${this["text"]}”"
        OfferKind.MAIL -> "Write a mail${if (this["to"].isEmpty()) "" else " to ${this["to"]}"}\n${this["subject"]}\n\n${this["text"]}"
        OfferKind.EVENT -> "Add “${this["title"]}” to your calendar\n${time(this["start"])}${if (this["place"].isEmpty()) "" else "\n${this["place"]}"}"
        OfferKind.REMINDER -> "Remind you: ${this["title"]}${if (this["start"].isEmpty()) "" else "\n${time(this["start"])}"}"
        OfferKind.SHORTCUT -> "Run your shortcut “${this["name"]}”${if (this["text"].isEmpty()) "" else "\nWith: ${this["text"]}"}"
        OfferKind.LINK -> "Open ${this["title"]}\n${this["url"]}"
    }

    val button: String get() = when (kind) {
        OfferKind.MESSAGE -> "Open ${this["app"]}"
        OfferKind.MAIL -> "Open Mail"
        OfferKind.EVENT -> "Open event"
        OfferKind.REMINDER -> "Save"
        OfferKind.SHORTCUT -> "Run"
        OfferKind.LINK -> "Open"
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
        OfferKind.LINK -> this["url"]
        OfferKind.EVENT, OfferKind.REMINDER -> null
    }

    /** What is left for the user, or what was done. */
    fun afterwards(): String = when (kind) {
        OfferKind.MESSAGE -> "${this["app"]} has your message ready. ${if (this["number"].isEmpty()) "Choose the person and press Send there." else "Press Send there."}"
        OfferKind.MAIL -> "Your mail is ready. Press Send there."
        OfferKind.EVENT -> "Added to your calendar."
        OfferKind.REMINDER -> "Saved in Reminders."
        OfferKind.SHORTCUT -> "Started “${this["name"]}” in Shortcuts. I can't see how it went."
        OfferKind.LINK -> "Opened."
    }

    /** True when opening it is the whole task. */
    val endsHere: Boolean get() = kind != OfferKind.MESSAGE && kind != OfferKind.MAIL

    companion object {
        private val LOCAL_TIME = Regex("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(:\\d{2})?")

        /** Null when something it needs is missing or not allowed. */
        fun of(tool: String, given: Map<String, String>): Offer? {
            val kind = OfferKind.entries.firstOrNull { it.tool == tool } ?: return null
            val values = kind.values.associate { it.name to given[it.name]?.trim().orEmpty() }.filterValues { it.isNotEmpty() }
            val fits = kind.values.all { v ->
                val x = values[v.name] ?: return@all !v.required
                when (v.name) {
                    "start", "end" -> LOCAL_TIME.matches(x)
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

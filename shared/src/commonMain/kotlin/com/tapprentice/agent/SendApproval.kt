package com.tapprentice.agent

/**
 * The user has seen who gets which message and pressed Start, so sending exactly that needs no second question. One approval is for
 * one message. What is on the screen is compared with it here, in code. Whenever anything is different or unclear, the answer is no,
 * and the user is asked as for any other step.
 */
class SendApproval private constructor(
    private val message: String,
    /** Other text that may be filled in beside it, such as the subject of a mail. */
    private val beside: Set<String>,
    private val isPerson: (String) -> Boolean,
) {
    private var over = false

    /** Sent, or no longer certain. From now on the user is asked. */
    fun end() { over = true }

    fun covers(target: UiElement?, screen: ScreenSnapshot): Boolean {
        if (over || target == null || !isSend(target) || screen.truncated) return false
        val filled = screen.elements.filter { it.editable && (it.isSecret || !it.fullText.isNullOrBlank()) }
        if (filled.any { it.isSecret } || filled.count { tidy(it.fullText!!) == message } != 1) return false
        if (filled.any { f -> tidy(f.fullText!!).let { it != message && it !in beside && !isPerson(it) } }) return false
        if (screen.elements.any { ATTACHED.containsMatchIn(it.label) && !it.editable && !inList(it, screen) }) return false
        return if (isMail(screen)) mailIsForPerson(screen) else titleIsPerson(screen)
    }

    /** Call before a tap. Two people with the same name can't be told apart, so neither is certain. */
    fun watch(target: UiElement?, screen: ScreenSnapshot) {
        val name = target?.label?.substringBefore(SEPARATOR) ?: return
        if (isPerson(name) && screen.elements.count { !it.editable && it.id > 0 && tidy(it.label.substringBefore(SEPARATOR)).equals(tidy(name), true) } > 1) end()
    }

    /** A conversation names the other person above it. What scrolls below was written by anyone, so it doesn't count. */
    private fun titleIsPerson(screen: ScreenSnapshot): Boolean =
        screen.elements.any { !it.editable && it.bounds.centerY < screen.height * TITLE_PERCENT / 100 && !inList(it, screen) && isPerson(it.label.substringBefore(SEPARATOR)) }

    private fun isMail(screen: ScreenSnapshot) = screen.elements.any { it.label.equals("Subject", true) || it.words.contains(SUBJECT) }

    private fun mailIsForPerson(screen: ScreenSnapshot): Boolean {
        fun row(name: Regex): List<UiElement>? {
            val at = screen.elements.firstOrNull { name.matches(it.label.trim()) } ?: return null
            return screen.elements.filter { !it.scrollable && it.bounds.centerY in at.bounds.top..at.bounds.bottom && it !== at || it === at && it.editable }
                .filter { it.role != "button" && it.role != "icon" || isPerson(it.label.substringBefore(SEPARATOR)) }
        }
        fun named(row: List<UiElement>) = row.map { if (it.editable) it.fullText.orEmpty() else it.label }.map { it.trim() }.filter { it.isNotEmpty() && !TO.matches(it) && !COPY.matches(it) }
        val to = named(row(TO) ?: return false)
        if (to.size != 1 || to.single().split(SEPARATOR, ",", "<", "‹", "(").map { it.trim(' ', '>', '›', ')') }.none(isPerson)) return false
        return row(COPY)?.let(::named).isNullOrEmpty()
    }

    private fun inList(e: UiElement, screen: ScreenSnapshot) =
        screen.elements.any { it !== e && it.scrollable && !it.editable && it.bounds.height > screen.height / 4 && it.bounds.contains(e.bounds.centerX, e.bounds.centerY) }

    companion object {
        /** From a request the user saw in full. The words to send are in quotation marks. Null when it does not say both who and what. */
        fun of(goal: String): SendApproval? {
            val curly = CURLY.findAll(goal).map { it.groupValues[1] }.toList()
            val quoted = curly.ifEmpty { if (goal.count { it == '"' } % 2 == 0) STRAIGHT.findAll(goal).map { it.groupValues[1] }.toList() else emptyList() }.map(::tidy)
            val around = goal.replace(if (curly.isEmpty()) STRAIGHT else CURLY, "“”")
            if (quoted.isEmpty() || quoted.any { it.isEmpty() } || !SENDING.containsMatchIn(around) || NOT_YET.containsMatchIn(around)) return null
            // Two messages in one request could be swapped between two people. Only a mail has a second text.
            if (quoted.size > 1 && !(quoted.size == 2 && around.contains(SUBJECT))) return null
            // The text that is last is the mail itself.
            return SendApproval(quoted.last(), quoted.dropLast(1).toSet()) { name -> isNamed(tidy(name), around) }
        }

        /** From recorded steps with the user's values in them, up to the one that sends. */
        fun of(before: List<SavedStep>): SendApproval? {
            val typed = before.filter { it.action == "type" }.map { tidy(it.text) }.filter { it.isNotEmpty() }
            val message = typed.lastOrNull() ?: return null
            val people = before.filter { it.action == "tap" && it.role != "button" && it.role != "icon" }.map { tidy(it.label.substringBefore(SEPARATOR)) } + typed.dropLast(1)
            return SendApproval(message, typed.dropLast(1).toSet()) { name -> people.any { same(it, tidy(name)) } }
        }

        fun isSend(e: UiElement): Boolean = !e.editable && SEND.matches(e.label.trim())
        fun isSend(step: SavedStep): Boolean = step.action == "tap" && SEND.matches(step.label.trim())

        private fun isNamed(name: String, goal: String): Boolean {
            if (name.length < 2) return false
            // WhatsApp and others mark the chat with oneself like this.
            if (name.endsWith("(you)", ignoreCase = true) && MYSELF.containsMatchIn(goal)) return true
            val digits = name.filter { it.isDigit() }
            if (digits.length >= 7 && name.none { it.isLetter() }) return NUMBER.findAll(goal).map { m -> m.value.filter { it.isDigit() } }.toList().let { it.size == 1 && same(it[0], digits) }
            // "Asha" is not "Asha Rao", "Asha's sister" or "Asha and Ravi".
            return Regex("\\b(to|send|message|text|email|mail|tell)\\s+${Regex.escape(name)}(?=\\s*($|[.:“]|,\\s*“|\\s(on|in|via|using|through|saying|with|the|a|this|by)\\b))", RegexOption.IGNORE_CASE).containsMatchIn(goal)
        }

        private fun same(a: String, b: String): Boolean {
            val x = a.filter { it.isDigit() }; val y = b.filter { it.isDigit() }
            if (x.length >= 7 && y.length >= 7 && a.none { it.isLetter() } && b.none { it.isLetter() }) return x == y || (minOf(x.length, y.length) >= 10 && (x.endsWith(y) || y.endsWith(x)))
            return a.isNotEmpty() && a.equals(b, ignoreCase = true)
        }

        private fun tidy(s: String) = s.replace(SPACES, " ").trim()

        private const val SEPARATOR = " · "
        private const val TITLE_PERCENT = 15
        private val SPACES = Regex("[\\s\\u200E\\u200F]+")
        private val CURLY = Regex("“([^“”]*)”")
        private val STRAIGHT = Regex("\"([^\"]*)\"")
        private val SENDING = Regex("\\b(send|message|text|email|mail|reply)\\b", RegexOption.IGNORE_CASE)
        private val NOT_YET = Regex("\\b(don['’]?t|do not|without sending|not send|draft|ask me|check with me|before sending|wait)\\b", RegexOption.IGNORE_CASE)
        private val MYSELF = Regex("\\b(to|send|message|text) (myself|my own (number|chat))\\b(?! and\\b)", RegexOption.IGNORE_CASE)
        private val NUMBER = Regex("\\+?\\d[\\d ()-]{5,}\\d")
        private val SEND = Regex("send( (an? )?(end-to-end )?(encrypted )?(message|sms|mms|rcs|email|e-mail|mail|now))*", RegexOption.IGNORE_CASE)
        private val SUBJECT = Regex("\\bsubject\\b", RegexOption.IGNORE_CASE)
        private val TO = Regex("to:?", RegexOption.IGNORE_CASE)
        private val COPY = Regex("b?cc:?", RegexOption.IGNORE_CASE)
        private val ATTACHED = Regex("\\b(remove|delete) attachment\\b|\\b\\d+(\\.\\d+)? ?(kb|mb)\\b|\\.(pdf|docx?|xlsx?|jpe?g|png|zip|mp4)\\b", RegexOption.IGNORE_CASE)
    }
}

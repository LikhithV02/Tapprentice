package com.tapprentice.agent

sealed interface Verdict {
    data object Allow : Verdict
    /** [sends] when the only thing to ask about is that it sends something. */
    data class Confirm(val reason: String, val sends: Boolean = false) : Verdict
    /** The agent must never do this. The user can still do it by hand. */
    data class Block(val reason: String) : Verdict
}

/**
 * Decides in Kotlin what the model may do. The model reads untrusted screen text, so nothing it
 * outputs, including its own explanation of a step, can relax these rules.
 *
 * It asks only about what is hard to take back: sending, calling, posting, deleting, buying and the like. Being unsure what a
 * control does is no reason to ask, unless something is written that it might send.
 */
class SafetyPolicy(
    private val ownPackage: String,
    /** Packages the user told the agent to stay out of. Asked each time, so a change counts at once, also for a running task. */
    private val restricted: () -> Set<String> = { emptySet() },
) {

    /** [goal] is the user's own request, the only text here that is trusted. */
    fun evaluate(action: AgentAction, screen: ScreenSnapshot, goal: String): Verdict {
        if (isMovement(action)) return offLimits(screen)?.let { Verdict.Block(it) } ?: Verdict.Allow
        val touchesScreen = action is AgentAction.Tap || action is AgentAction.LongPress ||
            action is AgentAction.TapPoint || action is AgentAction.Type || action is AgentAction.Swipe || action is AgentAction.DoubleTap ||
            action is AgentAction.PressEnter || action is AgentAction.ClearText || action is AgentAction.SetSlider
        if (!touchesScreen) return Verdict.Allow

        offLimits(screen)?.let { return Verdict.Block(it) }

        when (action) {
            is AgentAction.Swipe -> return Verdict.Allow
            is AgentAction.DoubleTap -> if (action.id == null) return Verdict.Allow
            is AgentAction.PressEnter -> {
                val field = screen.elements.singleOrNull { it.editable && it.focused }
                return if (if (field == null) !hasDraft(screen) else !field.isSecret && looksUp(field)) Verdict.Allow else Verdict.Confirm("This submits what was typed.")
            }
            else -> Unit
        }
        val target = when (action) {
            is AgentAction.TapPoint -> screen.elementAt(action.x, action.y)
            else -> action.targetId?.let(screen::element)
        }
        if (target == null) return if (hasDraft(screen)) Verdict.Confirm("I can't tell what is at this spot, and it might send what is written.") else Verdict.Allow
        if (action is AgentAction.Type) {
            if (target.isSecret) {
                return Verdict.Block("Passwords, PINs and codes are yours to enter.")
            }
            if (action.submit && !looksUp(target)) return Verdict.Confirm("This submits what was typed.")
            return Verdict.Allow
        }
        if (action is AgentAction.ClearText && target.isSecret) return Verdict.Block("Passwords, PINs and codes are yours to enter.")
        if (target.editable) return Verdict.Allow
        if (PERSON_CHECK.containsMatchIn(target.label)) return Verdict.Block("Showing that you are a person is yours to do.")
        if (PaymentGuard.isPaymentControl(target)) return Verdict.Block("Payments are yours to make.")
        // On a calculator or dialler these only remove digits that were just typed.
        if (screen.isKeypad && target.role == "button" && target.label.lowercase() in KEYPAD_ERASERS) return Verdict.Allow
        if (emptiesSearchBox(target, screen)) return Verdict.Allow
        // A result in the search of Android's Settings only opens a page.
        val isSettingsResult = screen.packageName in SETTINGS_SEARCH && target.role == "item"
        // Beside a switch or option these name the setting: "Dial pad tones", "Use 24-hour format".
        val sensitive = sensitiveWord(target)?.takeUnless { (it in SETTING_NOUNS && (target.changesOption || isSettingsResult)) || (it in OPENS_A_DRAFT && !canWrite(screen)) }
        if (sensitive != null) return Verdict.Confirm("This looks like a \"$sensitive\" action.", sends = SendApproval.isSend(target))
        if (MONEY.containsMatchIn(target.label) && target.role == "button") return Verdict.Confirm("This button shows a price.")
        if (!target.hasReadableLabel && hasDraft(screen)) return Verdict.Confirm("This control has no label, and it might send what is written.")
        return Verdict.Allow
    }

    /** True when a yes to the message itself is all this step needs. Payment pages and the like are never such a step. */
    fun isOnlyASend(action: AgentAction, screen: ScreenSnapshot, goal: String): Boolean = (evaluate(action, screen, goal) as? Verdict.Confirm)?.sends == true

    private fun canWrite(screen: ScreenSnapshot) = screen.elements.any { it.editable && !looksUp(it) }

    /** Something is written that a press could send. A browser's address bar always holds text, and is not such a field. */
    private fun hasDraft(screen: ScreenSnapshot) =
        screen.elements.any { it.editable && !looksUp(it) && (it.isSecret || !it.value.isNullOrBlank() || !it.fullText.isNullOrBlank()) }

    /** The small cross inside a search bar. "Clear" beside anything else may delete something. */
    private fun emptiesSearchBox(e: UiElement, screen: ScreenSnapshot): Boolean {
        if (e.label.lowercase() !in SEARCH_CLEARERS || e.bounds.width > screen.width / 5) return false
        val row = screen.elements.filter { it !== e && it.bounds.centerY in e.bounds.top..e.bounds.bottom }
        val box = row.filter { it.bounds.centerX < e.bounds.centerX }.maxByOrNull { it.bounds.width } ?: return false
        return box.bounds.width > screen.width / 3 && (row + e).any { isSearch(it) }
    }

    /** A search, or the line that says who a message is for. Nothing leaves the phone from either. */
    private fun looksUp(field: UiElement) = isSearch(field) || RECIPIENT.containsMatchIn(field.words)

    /** Pressing Enter in such a field only looks something up. */
    fun isSearch(field: UiElement): Boolean = SEARCH.containsMatchIn(field.words)

    /** These change nothing by themselves, but still act on whatever page is showing. */
    private fun isMovement(action: AgentAction) =
        action is AgentAction.Scroll || action is AgentAction.ScrollToEnd || action is AgentAction.Zoom || action == AgentAction.Refresh

    /** Why this app may not be opened, or null when it may. */
    fun whyClosed(app: InstalledApp): String? = when {
        PaymentGuard.isPaymentApp(app.packageName, app.label) -> "Payment, banking and trading apps are off limits for the agent. Open ${app.label} yourself."
        isRestricted(app.packageName) -> "You told me to stay out of ${app.label}. You can change that in Settings."
        else -> null
    }

    fun isRestricted(packageName: String): Boolean = packageName in restricted()

    /** Why the agent may neither read nor touch this screen, or null when it may. */
    fun offLimits(screen: ScreenSnapshot): String? = when {
        screen.packageName == ownPackage -> "Tapprentice does not operate its own screens."
        screen.packageName in SYSTEM_GATES -> "Permission and install prompts are yours to answer."
        PaymentGuard.isPaymentApp(screen.packageName, screen.appLabel) || ('.' in screen.appLabel && PaymentGuard.isPaymentSite(screen.packageName)) -> "Payment, banking and trading apps are off limits for the agent."
        isRestricted(screen.packageName) -> "You told me to stay out of ${screen.appLabel}. You can change that in Settings."
        screen.isPaymentPage -> "This looks like a payment page, so it is yours to finish."
        else -> null
    }

    /**
     * Long list rows carry content ("Rahul · call me later"), not a command, so there only the
     * leading word and the developer's own id count. Short labels and buttons are checked in full.
     */
    private fun sensitiveWord(e: UiElement): String? {
        val isContent = e.role == "item" && e.label.split(' ').size > 6
        if (!isContent) return SENSITIVE.find(e.words)?.value
        val lead = e.label.lowercase().substringBefore(' ')
        val id = e.viewId.orEmpty().substringAfterLast('/').replace('_', ' ').lowercase()
        return SENSITIVE.find(lead)?.value ?: SENSITIVE.find(id)?.value
    }

    companion object {
        private val SYSTEM_GATES = setOf(
            "com.google.android.permissioncontroller", "com.android.permissioncontroller",
            "com.google.android.packageinstaller", "com.android.packageinstaller",
            // The name the iPhone trial gives to Apple's own questions.
            "com.apple.springboard.alert",
        )
        private val SENSITIVE = Regex(
            "\\b(send|pay|payment|buy|purchase|order|checkout|check out|book|reserve|subscribe|donate|transfer|withdraw|" +
                "delete|remove|erase|clear|discard|uninstall|reset|format|factory|" +
                "post|publish|share|forward|reply|tweet|upload|submit|call|dial|" +
                "confirm|agree|allow|grant|authorize|authorise|approve|install|" +
                "sign out|log out|logout|block|report|unsubscribe|deactivate)\\b"
        )
        private val SETTINGS_SEARCH = setOf("com.android.settings.intelligence", "com.google.android.settings.intelligence")
        /** These open a place to write or a list to choose from. Where there is a field already, they may be what sends it. */
        private val OPENS_A_DRAFT = setOf("share", "forward", "reply")
        private val SETTING_NOUNS = setOf("dial", "call", "format", "order", "book", "post", "reply", "report", "block", "share", "forward")
        private val SEARCH_CLEARERS = setOf("clear", "clear text", "clear search", "clear query", "clear input")
        private val KEYPAD_ERASERS = setOf("clear", "all clear", "clear all", "delete", "backspace")
        private val PERSON_CHECK = Regex("\\bcaptcha\\b|\\bnot a robot\\b|\\bverify (?:that )?you are (?:a )?human\\b", RegexOption.IGNORE_CASE)
        private val SEARCH = Regex("\\b(search|find|url|address bar|web address|location bar|query|filter)\\b")
        private val RECIPIENT = Regex("\\brecipients?\\b|\\b(?:type|enter|add) (?:a |an )?(?:contact )?names?\\b.*\\b(?:numbers?|emails?)\\b|\\bcontact name\\b")
        private val MONEY = Regex("(₹|\\$|€|£|\\brs\\.? ?|\\binr ?)\\s?\\d", RegexOption.IGNORE_CASE)
    }
}

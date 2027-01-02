package com.tapprentice.agent

data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val isEmpty: Boolean get() = width <= 0 || height <= 0
    val area: Long get() = width.toLong() * height
    fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
}

private val SECRET = Regex("\\b(password|passcode|passphrase|pin|otp\\d*|cvv|cvc|upi pin|security code|verification code|card number)\\b")

internal fun plainWords(label: String, viewId: String?): String =
    (label + " " + viewId.orEmpty().substringAfterLast('/')).replace(Regex("([a-z])([A-Z])"), "$1 $2").replace('_', ' ').lowercase()

/** Platform-neutral copy of an accessibility node. [handle] lets the service find the live node again. */
data class UiNode(
    val handle: Int,
    val className: String = "",
    val text: String? = null,
    val description: String? = null,
    val hint: String? = null,
    val viewId: String? = null,
    val bounds: Bounds = Bounds(0, 0, 1, 1),
    val clickable: Boolean = false,
    val longClickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val enabled: Boolean = true,
    val password: Boolean = false,
    val focused: Boolean = false,
    /** Where a slider stands, 0 to 100. Null for anything that can't be slid. */
    val sliderPercent: Int? = null,
    val visible: Boolean = true,
    val children: List<UiNode> = emptyList(),
) {
    val actionable: Boolean get() = clickable || longClickable || editable || scrollable || checkable || sliderPercent != null
}

data class UiElement(
    /** 1-based id shown to the model, or 0 for plain text that cannot be acted on. */
    val id: Int,
    val handle: Int,
    val role: String,
    val label: String,
    val value: String? = null,
    val viewId: String? = null,
    val bounds: Bounds,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val checkable: Boolean = false,
    val checked: Boolean = false,
    val enabled: Boolean = true,
    val password: Boolean = false,
    val focused: Boolean = false,
    /** False when neither the app nor its children say what this control does. */
    val hasReadableLabel: Boolean = true,
    /** This is a row with a switch or option in it, so tapping it may flip that. */
    val holdsOption: Boolean = false,
    /** All that is typed in a field, as it is. Never shown to the model, and null for secrets. */
    val fullText: String? = null,
) {
    /** The label and the developer's own id, as plain words. */
    val words: String get() = plainWords(label, viewId)
    /** Holds a password, PIN or code, whether or not the app marked it as one. */
    val isSecret: Boolean get() = password || (editable && SECRET.containsMatchIn(words))

    /** Tapping this can change a setting. */
    val changesOption: Boolean get() = checkable || holdsOption

    /** Identity that survives a re-capture, used to re-find a target after the user confirms. */
    val stableKey: String get() = "$role|$label|${viewId.orEmpty()}"
    internal val stateKey: String get() = "$stableKey|${value.orEmpty()}|$checked|$enabled"
}

data class ScreenSnapshot(
    val packageName: String,
    val appLabel: String,
    val width: Int,
    val height: Int,
    val elements: List<UiElement>,
    val truncated: Boolean = false,
    val captureId: Long = 0,
    /** Set when signs of a payment page were on the full screen, including parts left out of [elements]. */
    private val paymentSeen: Boolean = false,
) {
    val isPaymentPage: Boolean by lazy { paymentSeen || PaymentGuard.isPaymentPage(elements) }

    fun element(id: Int): UiElement? = if (id <= 0) null else elements.firstOrNull { it.id == id }

    /**
     * Finds what the model referred to: "#12", or a label such as "Search". A bare "12" counts as an
     * item number only when no control is itself labelled with a number, as on a calculator.
     */
    fun resolve(reference: String): Int? {
        val r = reference.trim().trim('[', ']', '"', '.')
        if (r.startsWith("#")) return r.drop(1).toIntOrNull()?.takeIf { it > 0 }
        val actionable = elements.filter { it.id > 0 }
        actionable.filter { e -> e.label.equals(r, true) || e.label.substringBefore(" · ").equals(r, true) }.singleOrNull()?.let { return it.id }
        val number = r.toIntOrNull()?.takeIf { it > 0 } ?: return null
        return number.takeIf { !isKeypad }
    }

    /** True where controls are digits themselves, such as a calculator or dialler. */
    val isKeypad: Boolean by lazy { elements.count { it.id > 0 && it.label.length == 1 && it.label[0].isDigit() } >= 5 }

    fun sameStateAs(other: ScreenSnapshot): Boolean =
        packageName == other.packageName && elements.map { it.stateKey } == other.elements.map { it.stateKey }

    /** True for a new screen, but not for a ticking clock or one updated counter. */
    fun movedOnFrom(other: ScreenSnapshot, target: UiElement?): Boolean {
        if (packageName != other.packageName) return true
        if (target != null) {
            val now = elements.filter { it.stableKey == target.stableKey }
            if (now.isEmpty() || now.none { it.stateKey == target.stateKey }) return true
        }
        val a = elements.mapTo(HashSet()) { it.stateKey }
        val b = other.elements.mapTo(HashSet()) { it.stateKey }
        val union = (a + b).size
        return union > 0 && a.count { it in b }.toDouble() / union < 0.8
    }

    /** Smallest actionable element under a normalised point. */
    fun elementAt(x1000: Int, y1000: Int): UiElement? {
        val x = x1000 * width / 1000
        val y = y1000 * height / 1000
        return elements.filter { it.id > 0 && !it.scrollable && it.bounds.contains(x, y) }.minByOrNull { it.bounds.area }
    }
}

/** Turns an accessibility tree into a short list a small on-device model can read cheaply. */
object ScreenSerializer {
    private const val NAMELESS = "unlabelled"
    private const val MAX_LABEL = 120
    private const val MAX_MERGED = 160
    private const val MAX_ROW = 80

    fun snapshot(
        root: UiNode,
        packageName: String,
        appLabel: String,
        width: Int,
        height: Int,
        captureId: Long = 0,
        maxElements: Int = 45,
        maxChars: Int = 2600,
    ): ScreenSnapshot {
        val out = mutableListOf<UiElement>()
        visit(root, consumed = false, nearby = "", out)
        mergeOptionRows(out)
        var nextId = 1
        var chars = 0
        val kept = mutableListOf<UiElement>()
        for (e in out) {
            var numbered = if (e.id > 0) e.copy(id = nextId) else e
            // Told apart by where they are, in the same measure as a picture of the screen: 0 to 1000 across and down.
            if (e.id > 0 && e.label == NAMELESS && width > 0 && height > 0) {
                numbered = numbered.copy(label = "$NAMELESS at ${e.bounds.centerX * 1000 / width} ${e.bounds.centerY * 1000 / height}")
            }
            chars += describe(numbered).length + 1
            if (kept.size >= maxElements || chars > maxChars) break
            if (numbered.id > 0) nextId++
            kept += numbered
        }
        return ScreenSnapshot(packageName, clean(appLabel, 60), width, height, kept, kept.size < out.size, captureId, PaymentGuard.isPaymentPage(out))
    }

    fun render(s: ScreenSnapshot): String = buildString {
        appendLine("App: ${s.appLabel}")
        if (s.elements.isEmpty()) appendLine("(no readable elements)")
        // Lists are scrolled by command, not by number, so naming them only invites pointless taps.
        val listed = s.elements.filterNot { it.scrollable && !it.editable }
        if (s.isKeypad) {
            // Item numbers beside digit keys make a small model type "12" as item 12.
            val keys = listed.filter { k -> k.id > 0 && k.role == "button" && listed.count { it.label == k.label } == 1 }
            (listed - keys.toSet()).forEach { appendLine(describe(it)) }
            appendLine("KEYS, tap one per turn by name, like tap 7: " + keys.joinToString("  ") { it.label })
        } else listed.forEach { appendLine(describe(it)) }
        if (s.truncated) appendLine("(more items not shown, scroll to see them)")
    }.trimEnd()

    fun describe(e: UiElement): String {
        if (e.id == 0) return "- ${e.label}"
        return buildString {
            append('#').append(e.id).append(' ')
            if (e.role != "item") append(e.role).append(' ')
            append(e.label)
            if (e.password) append(" (password)")
            else if (e.role == "slider" && e.value != null) append(" (at ${e.value})")
            else if (e.value != null) append(" (contains: ${e.value})")
            if (e.role == "radio") { if (e.checked) append(" (CURRENTLY SELECTED)") }
            else if (e.checkable) append(if (e.checked) " (on)" else " (off)")
            if (!e.enabled) append(" (disabled)")
        }
    }

    /** [nearby] is the text beside this node in its row, used to name a bare switch or radio button. */
    private fun visit(node: UiNode, consumed: Boolean, nearby: String, out: MutableList<UiElement>) {
        val shown = node.visible && !node.bounds.isEmpty
        var childrenConsumed = false
        if (shown && node.actionable) {
            val own = ownLabel(node)
            val merged = if (node.scrollable || node.editable) "" else descendantText(node)
            val fits = merged.length <= MAX_MERGED
            val readable = when {
                node.editable -> clean(node.hint ?: node.description.orEmpty(), MAX_LABEL)
                own.isNotEmpty() && merged.isNotEmpty() && fits && !merged.contains(own) -> "$own · $merged"
                own.isNotEmpty() -> own
                merged.isNotEmpty() -> merged
                node.checkable || node.sliderPercent != null -> nearby
                else -> ""
            }.let { clean(it, if (fits) MAX_MERGED else MAX_LABEL) }
            val fromId = node.viewId?.substringAfterLast('/')?.replace('_', ' ').orEmpty()
            // When the text is too long to be a label, leave it to be listed separately so nothing is lost.
            childrenConsumed = fits && !node.scrollable && !node.editable
            // Many apps ask for an OTP in a plain field. Its content is treated like a password.
            val label = readable.ifEmpty { clean(fromId, MAX_LABEL) }.ifEmpty { NAMELESS }
            val secret = node.password || (node.editable && SECRET.containsMatchIn(plainWords(label, node.viewId)))
            out += UiElement(
                id = 1,
                handle = node.handle,
                role = role(node),
                label = label,
                value = if (node.sliderPercent != null) "${node.sliderPercent}%" else if (node.editable && !secret) node.text?.let { clean(it, MAX_LABEL) }?.takeIf { it.isNotEmpty() } else null,
                viewId = node.viewId,
                bounds = node.bounds,
                editable = node.editable,
                scrollable = node.scrollable,
                checkable = node.checkable,
                checked = node.checked,
                enabled = node.enabled,
                password = secret,
                focused = node.focused,
                hasReadableLabel = readable.isNotEmpty() || node.scrollable,
                holdsOption = !node.scrollable && holdsOption(node),
                fullText = if (node.editable && !secret) node.text else null,
            )
        } else if (shown && !consumed) {
            val label = ownLabel(node)
            if (label.isNotEmpty()) {
                out += UiElement(id = 0, handle = node.handle, role = "text", label = label, viewId = node.viewId, bounds = node.bounds)
            }
        }
        val passDown = if (node.actionable) childrenConsumed else consumed
        val rowText = descendantText(node).let { if (it.length in 1..MAX_ROW) it else nearby.takeIf { _ -> it.isEmpty() }.orEmpty() }
        node.children.forEach { visit(it, passDown, rowText, out) }
    }

    /**
     * A radio button or checkbox and the clickable row around it do the same thing. Showing both
     * hides from the model, and from the safety rules, that tapping the row changes the option.
     */
    private fun mergeOptionRows(out: MutableList<UiElement>) {
        val options = out.filter { it.role == "radio" || it.role == "checkbox" }.mapTo(HashSet()) { it.label }
        out.removeAll { (it.role == "item" || it.id == 0) && !it.checkable && it.label in options }
        // A switch can also sit beside its row instead of inside it.
        val switches = out.filter { it.checkable }.mapTo(HashSet()) { it.label }
        for ((i, e) in out.withIndex()) if (e.id > 0 && !e.checkable && e.label in switches) out[i] = e.copy(holdsOption = true)
    }

    private fun holdsOption(node: UiNode): Boolean = node.children.any { it.checkable || (!it.scrollable && holdsOption(it)) }

    private fun ownLabel(node: UiNode): String =
        if (node.password) "" else clean(node.text?.takeIf { it.isNotBlank() } ?: node.description.orEmpty(), 400)

    /** Text of descendants that are not controls in their own right. */
    private fun descendantText(node: UiNode): String {
        val parts = LinkedHashSet<String>()
        fun walk(n: UiNode) {
            if (n.actionable) return
            if (n.visible) ownLabel(n).takeIf { it.isNotEmpty() }?.let(parts::add)
            n.children.forEach(::walk)
        }
        node.children.forEach(::walk)
        return parts.joinToString(" · ")
    }

    private fun role(n: UiNode): String {
        val c = n.className.substringAfterLast('.')
        return when {
            n.editable -> "field"
            c.contains("Switch") || c.contains("Toggle") -> "switch"
            c.contains("CheckBox") -> "checkbox"
            c.contains("RadioButton") -> "radio"
            n.sliderPercent != null || c.contains("SeekBar") -> "slider"
            n.scrollable -> "list"
            c.contains("Button") -> "button"
            c.contains("Image") -> "icon"
            else -> "item"
        }
    }

    /**
     * Screen text is untrusted. Line breaks, quotes and angle brackets are neutralised so it can
     * neither fake another screen line nor inject a model control token such as `<|turn>`.
     */
    fun clean(raw: String, max: Int): String {
        val s = buildString(raw.length) {
            for (ch in raw) when {
                ch == '"' -> append('\'')
                ch == '<' -> append('‹')
                ch == '>' -> append('›')
                ch.isWhitespace() || ch.isISOControl() -> append(' ')
                ch.category == CharCategory.FORMAT -> Unit
                else -> append(ch)
            }
        }.replace(Regex(" {2,}"), " ").trim()
        return if (s.length <= max) s else s.take(max - 1).trimEnd() + "…"
    }
}

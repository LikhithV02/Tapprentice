package com.tapprentice.routine

import com.tapprentice.agent.PaymentGuard
import com.tapprentice.agent.SavedStep
import com.tapprentice.agent.ScreenSnapshot
import com.tapprentice.agent.UiElement

/** What a finger did. Positions are in screen pixels and are used once, to find the control. */
sealed interface Touch {
    data class Tap(val x: Int, val y: Int, val long: Boolean = false) : Touch
    data class Swipe(val dx: Int, val dy: Int) : Touch
    /** Android took the touch for its own back or home swipe. */
    data object System : Touch
}

/** [options] is filled only when it is not known what was tapped, and [step] is then a stand-in. */
data class RecordedItem(val step: SavedStep, val options: List<SavedStep> = emptyList()) {
    val unclear: Boolean get() = step.action == UNCLEAR

    companion object { const val UNCLEAR = "unclear" }
}

/**
 * Turns what the user does into steps that can be repeated. Each touch arrives with the screen as it was
 * just before, which is also how the touch before it turned out.
 */
class Recorder(
    /** Why a screen may not be recorded, or null when it may. */
    private val offLimits: (ScreenSnapshot) -> String?,
    /** Home screens and the notification shade. What is done there is only a way to open an app. */
    private val isLauncher: (String) -> Boolean,
) {
    private class Pending(val touch: Touch, val before: ScreenSnapshot, val target: UiElement?, val item: RecordedItem?)
    private class Editing(val app: String, val field: UiElement, var start: String, var value: String)

    private val recorded = mutableListOf<RecordedItem>()
    private var pending: Pending? = null
    private var editing: Editing? = null
    /** The app the steps are in. */
    private var app = ""
    /** True when the last thing done was a tap in an app, which may have opened another app by itself. */
    private var tappedInApp = false

    val items: List<RecordedItem> get() = recorded
    /** Set while the current screen is private. */
    var blocked: String? = null
        private set
    /** Something was left out on purpose, and the user should know. */
    var leftOutSecret = false
        private set
    var leftOutPayment = false
        private set

    /** Call before the touch is passed on to the app. */
    fun touch(touch: Touch, screen: ScreenSnapshot?) {
        if (screen == null) {
            // Never lose a step silently. Without the screen all that is known is that there was one.
            flush(submit = false)
            if (touch is Touch.Tap && blocked == null) recorded += RecordedItem(SavedStep(RecordedItem.UNCLEAR, app))
            forget()
            return
        }
        if (!look(screen)) return
        settle(screen)
        flush(submit = false)
        if (isLauncher(screen.packageName)) {
            tappedInApp = false
            return
        }
        enter(screen)
        when (touch) {
            is Touch.Tap -> tap(touch, screen)
            is Touch.Swipe -> if (kotlin.math.abs(touch.dx) > 2 * kotlin.math.abs(touch.dy) && kotlin.math.abs(touch.dx) > screen.width / 5) {
                add(touch, screen, null, RecordedItem(SavedStep("swipe", screen.packageName, text = if (touch.dx < 0) "left" else "right")))
            }
            Touch.System -> pending = Pending(touch, screen, null, null)
        }
        tappedInApp = touch is Touch.Tap
    }

    /** Call between touches as the screen changes, to follow typing. False when the screen is private. */
    fun look(screen: ScreenSnapshot): Boolean {
        blocked = offLimits(screen)
        if (blocked != null) {
            if (PaymentGuard.isPaymentApp(screen.packageName, screen.appLabel) || screen.isPaymentPage) leftOutPayment = true
            forget()
            return false
        }
        val e = editing
        if (e != null) {
            val now = screen.elements.firstOrNull { it.editable && it.stableKey == e.field.stableKey }?.fullText.orEmpty()
            if (now.isNotEmpty()) e.value = now
            // Gone without a touch: the keyboard's own Send, Search or Enter key was pressed.
            else if (e.value != e.start && e.value.length > 1) flush(submit = true).also { editing = null }
            else e.value = now
        }
        val focused = screen.elements.firstOrNull { it.editable && it.focused }
        if (focused != null && focused.stableKey != editing?.field?.stableKey) {
            settle(screen)
            flush(submit = false)
            if (focused.isSecret) { leftOutSecret = true; editing = null }
            else editing = focused.fullText.orEmpty().let { Editing(screen.packageName, focused, it, it) }
        }
        return true
    }

    fun finish(screen: ScreenSnapshot?): List<RecordedItem> {
        if (screen != null && look(screen)) settle(screen)
        flush(submit = false)
        return recorded.toList()
    }

    private fun forget() {
        pending = null
        editing = null
        tappedInApp = false
    }

    private fun enter(screen: ScreenSnapshot) {
        if (screen.packageName == app) return
        if (!tappedInApp) recorded += RecordedItem(SavedStep("open_app", app = screen.packageName, text = screen.appLabel))
        app = screen.packageName
    }

    private fun tap(touch: Touch.Tap, screen: ScreenSnapshot) {
        val target = targetAt(screen, touch.x, touch.y)
        if (target?.isSecret == true) { leftOutSecret = true; return }
        if (target != null && PaymentGuard.isPaymentControl(target)) { leftOutPayment = true; return }
        val name = if (touch.long) "long_press" else "tap"
        val item = if (target != null && isKnown(target)) RecordedItem(step(name, screen, target)) else RecordedItem(
            SavedStep(RecordedItem.UNCLEAR, screen.packageName),
            screen.elements.filter { it.id > 0 && !it.scrollable && !it.isSecret && isKnown(it) }.map { step(name, screen, it) }.distinctBy { it.label to it.role }.take(MAX_OPTIONS),
        )
        add(touch, screen, target, item)
    }

    private fun add(touch: Touch, screen: ScreenSnapshot, target: UiElement?, item: RecordedItem) {
        recorded += item
        pending = Pending(touch, screen, target, item)
    }

    /** Now it can be seen what the last touch did. */
    private fun settle(after: ScreenSnapshot) {
        val p = pending ?: return
        pending = null
        val changed = !after.sameStateAs(p.before)
        when {
            p.touch is Touch.System -> if (changed && after.packageName == p.before.packageName) recorded += RecordedItem(SavedStep("back", after.packageName))
            p.item == null -> Unit
            // Touched nothing that matters.
            !changed && (p.item.unclear || p.touch is Touch.Swipe) -> recorded.remove(p.item)
            p.target?.changesOption == true && p.item.step.action == "tap" && p.target.role != "radio" -> {
                val now = after.elements.firstOrNull { it.checkable && it.role != "radio" && it.label == p.target.label } ?: return
                val at = recorded.indexOfLast { it === p.item }
                // Repeating a tap could turn off what was meant to be on.
                if (at >= 0) recorded[at] = RecordedItem(p.item.step.copy(action = "set", state = if (now.checked) "on" else "off"))
            }
        }
    }

    private fun flush(submit: Boolean) {
        val e = editing ?: return
        if (e.value == e.start || e.value.isBlank()) return
        val typed = SavedStep("type", e.app, e.field.role, e.field.label, e.field.viewId.orEmpty(), e.value, submit)
        fun sameField(s: SavedStep) = s.app == typed.app && s.label == typed.label && s.viewId == typed.viewId && s.role == typed.role
        // Typing into a field includes going to it, and a correction replaces what was there.
        recorded.lastOrNull()?.step?.takeIf { it.action in setOf("tap", "type") && !it.submit && sameField(it) }?.let { recorded.removeAt(recorded.lastIndex) }
        recorded += RecordedItem(typed)
        e.start = e.value
    }

    private fun step(action: String, screen: ScreenSnapshot, e: UiElement) = SavedStep(action, screen.packageName, e.role, e.label, e.viewId.orEmpty())

    private fun isKnown(e: UiElement) = (e.id == 0 || e.hasReadableLabel) || e.viewId != null

    /** The smallest control here, or else the text, since some apps don't mark what can be tapped. */
    private fun targetAt(screen: ScreenSnapshot, x: Int, y: Int): UiElement? {
        val here = screen.elements.filter { !it.scrollable && it.bounds.contains(x, y) }
        return here.filter { it.id > 0 }.minByOrNull { it.bounds.area } ?: here.minByOrNull { it.bounds.area }
    }

    private companion object { const val MAX_OPTIONS = 30 }
}

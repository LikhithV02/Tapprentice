package com.tapprentice.ui.theme

import androidx.compose.ui.graphics.Color

/** Colours by what they are for. See docs/specs/2027-01-01-brand-design.md. */
data class AppColors(
    val page: Color,
    val card: Color,
    /** Quiet fills: second buttons, code, the open chat. */
    val sunken: Color,
    val line: Color,
    val ink: Color,
    val inkSoft: Color,
    val action: Color,
    val onAction: Color,
    /** Behind the user's own words, and behind small actions. */
    val tint: Color,
    val done: Color,
    val careful: Color,
    val carefulFill: Color,
    val stop: Color,
    val isDark: Boolean,
) {
    /** Where it is tapping or working now. Too light for text on a light background. */
    val chalk: Color get() = Chalk
}

val Workwear = Color(0xFF1F48C7)
val Chalk = Color(0xFFFFC83D)
val Ink = Color(0xFF101935)

val LightColors = AppColors(
    page = Color(0xFFF4F6FC),
    card = Color(0xFFFFFFFF),
    sunken = Color(0xFFE6EBF8),
    line = Color(0xFFCDD5E8),
    ink = Ink,
    inkSoft = Color(0xFF4B5573),
    action = Workwear,
    onAction = Color(0xFFFFFFFF),
    tint = Color(0xFFE0E8FF),
    done = Color(0xFF0E6847),
    careful = Color(0xFF854800),
    carefulFill = Color(0xFFFFF0D0),
    stop = Color(0xFFB3261E),
    isDark = false,
)

val DarkColors = AppColors(
    page = Color(0xFF0C1224),
    card = Color(0xFF151D36),
    sunken = Color(0xFF222C4D),
    line = Color(0xFF35426A),
    ink = Color(0xFFEEF2FF),
    inkSoft = Color(0xFFAAB5D4),
    action = Color(0xFF9DB4FF),
    onAction = Color(0xFF0C1224),
    tint = Color(0xFF24315C),
    done = Color(0xFF6FD3A6),
    careful = Color(0xFFFFBE78),
    carefulFill = Color(0xFF3A2A18),
    stop = Color(0xFFFF9C94),
    isDark = true,
)

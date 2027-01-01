package com.tapprentice.chat.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp

/** The light Markdown Gemini writes: headings, bold, italics, code and lists. Anything else is shown as it is. */
internal fun markdown(source: String, codeBackground: Color): AnnotatedString = buildAnnotatedString {
    val code = SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)
    var inCode = false
    var first = true
    for (line in source.trim().lines()) {
        if (line.trimStart().startsWith("```")) { inCode = !inCode; continue }
        if (!first) append('\n')
        first = false
        if (inCode) { withStyle(code) { append(line) }; continue }
        val heading = HEADING.matchEntire(line)
        val bullet = BULLET.matchEntire(line)
        when {
            heading != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 18.sp)) { inline(heading.groupValues[1], code) }
            bullet != null -> { append(bullet.groupValues[1] + "•  "); inline(bullet.groupValues[2], code) }
            else -> inline(line, code)
        }
    }
}

private fun AnnotatedString.Builder.inline(text: String, code: SpanStyle) {
    var at = 0
    for (m in INLINE.findAll(text)) {
        append(text.substring(at, m.range.first))
        at = m.range.last + 1
        val (mono, bold, italic) = m.destructured
        when {
            mono.isNotEmpty() -> withStyle(code) { append(mono) }
            bold.isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold) }
            else -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(italic) }
        }
    }
    append(text.substring(at))
}

private val HEADING = Regex("#{1,6}\\s+(.+)")
private val BULLET = Regex("(\\s*)[-*]\\s+(.+)")
private val INLINE = Regex("`([^`]+)`|\\*\\*(.+?)\\*\\*|(?<![*\\w])\\*(?![\\s*])([^*]+?)\\*(?![*\\w])")

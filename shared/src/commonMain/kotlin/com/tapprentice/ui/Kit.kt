package com.tapprentice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tapprentice.ui.theme.AppColors
import com.tapprentice.ui.theme.Ink
import com.tapprentice.ui.theme.LocalAppColors
import com.tapprentice.ui.theme.LocalAppType

val ControlShape = RoundedCornerShape(14.dp)
val CardShape = RoundedCornerShape(20.dp)
val PanelShape = RoundedCornerShape(24.dp)

enum class Tone {
    PRIMARY, QUIET,
    /** Small actions inside a row. */
    TINT,
    /** Only on workwear blue. */
    CHALK,
    /** A second button on workwear blue. */
    DEEP,
}

@Composable
fun AppButton(label: String, modifier: Modifier = Modifier, tone: Tone = Tone.PRIMARY, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalAppColors.current
    val (fill, text) = when {
        !enabled -> Color.Transparent to c.inkSoft
        tone == Tone.PRIMARY -> c.action to c.onAction
        tone == Tone.QUIET -> c.sunken to c.ink
        tone == Tone.TINT -> c.tint to c.action
        tone == Tone.DEEP -> Color(0xFF16369A) to Color.White
        else -> c.chalk to Ink
    }
    Box(
        modifier.clip(ControlShape).background(fill).drawBehind { if (!enabled) dashedEdge(c.inkSoft) }
            .clickable(enabled, role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = text, style = LocalAppType.current.button, textAlign = TextAlign.Center) }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.dashedEdge(color: Color) {
    val w = 1.dp.toPx()
    drawRoundRect(
        color, Offset(w / 2, w / 2), androidx.compose.ui.geometry.Size(size.width - w, size.height - w), androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()),
        Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))),
    )
}

/** An action that reads as text, with the height of a button. */
@Composable
fun TextAction(label: String, modifier: Modifier = Modifier, color: Color = LocalAppColors.current.action, onClick: () -> Unit) =
    Box(modifier.clip(ControlShape).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
        Text(label, color = color, style = LocalAppType.current.button)
    }

@Composable
fun IconAction(icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color = LocalAppColors.current.ink, fill: Color = Color.Transparent, enabled: Boolean = true, onClick: () -> Unit) =
    Box(modifier.size(48.dp).clip(ControlShape).background(fill).clickable(enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(24.dp))
    }

@Composable
fun AppCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth().clip(CardShape).background(c.card).border(1.dp, c.line, CardShape).padding(18.dp), Arrangement.spacedBy(12.dp), content = content)
}

/** The label stays above the field, so it can still be read once something is typed. */
@Composable
fun AppField(
    label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, placeholder: String = "", singleLine: Boolean = false, maxLines: Int = if (singleLine) 1 else 5,
    visual: VisualTransformation = VisualTransformation.None, keyboard: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default,
) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        Text(label, color = c.ink, style = t.small.copy(fontWeight = FontWeight.SemiBold))
        OutlinedTextField(
            value, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label }, textStyle = t.body, singleLine = singleLine, maxLines = maxLines, shape = ControlShape,
            placeholder = if (placeholder.isEmpty()) null else { { Text(placeholder, color = c.inkSoft, style = t.body) } },
            colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = c.card, unfocusedContainerColor = c.card),
            visualTransformation = visual, keyboardOptions = keyboard, keyboardActions = actions,
        )
    }
}

enum class Mood { WORKING, DONE, CAREFUL, STOPPED }

/** What is going on, in a word and a sign, so the colour is never needed to tell. */
@Composable
fun Status(word: String, mood: Mood) {
    val c = LocalAppColors.current
    val color = when (mood) { Mood.WORKING -> c.ink; Mood.DONE -> c.done; Mood.CAREFUL -> c.careful; Mood.STOPPED -> c.inkSoft }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        when (mood) {
            Mood.WORKING -> Box(Modifier.size(12.dp).clip(CircleShape).background(c.chalk).border(1.dp, c.ink, CircleShape))
            Mood.DONE -> Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), color)
            Mood.CAREFUL -> Icon(Icons.Rounded.WarningAmber, null, Modifier.size(18.dp), color)
            Mood.STOPPED -> Icon(Icons.Rounded.Stop, null, Modifier.size(18.dp), color)
        }
        Text(word, color = color, style = LocalAppType.current.small.copy(fontWeight = FontWeight.SemiBold))
    }
}

/** [PAST] is for a task that didn't finish, where a tick would claim too much. */
enum class StepMark { DONE, PAST, NOW, NEXT }

/** Steps joined by a stitch, with chalk on the one it is at. */
@Composable
fun Steps(steps: List<String>, mark: (Int) -> StepMark) {
    val c = LocalAppColors.current
    Column {
        steps.forEachIndexed { i, step ->
            val m = mark(i)
            val last = i == steps.lastIndex
            Text(
                step, color = if (m == StepMark.NOW) c.ink else c.inkSoft,
                style = LocalAppType.current.body.let { if (m == StepMark.NOW) it.copy(fontWeight = FontWeight.SemiBold) else it },
                modifier = Modifier.fillMaxWidth().drawBehind { stitch(m, last, c) }.padding(start = 32.dp, bottom = if (last) 0.dp else 14.dp),
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.stitch(mark: StepMark, last: Boolean, c: AppColors) {
    val r = 9.dp.toPx()
    // The middle of the first line of small letters.
    val at = Offset(r + 1.dp.toPx(), 10.5.sp.toPx())
    val thick = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
    when (mark) {
        StepMark.DONE -> {
            drawCircle(c.sunken, r, at)
            val tick = listOf(Offset(-4f, 0f), Offset(-1f, 3f), Offset(4f, -3f)).map { at + Offset(it.x.dp.toPx(), it.y.dp.toPx()) }
            tick.zipWithNext { a, b -> drawLine(c.done, a, b, 2.dp.toPx(), StrokeCap.Round) }
        }
        StepMark.PAST -> drawCircle(c.inkSoft, r / 2, at)
        StepMark.NOW -> { drawCircle(c.chalk, r, at); drawCircle(c.ink, r - 0.5.dp.toPx(), at, style = Stroke(1.dp.toPx())) }
        StepMark.NEXT -> drawCircle(c.inkSoft, r - 1.dp.toPx(), at, style = thick)
    }
    if (!last) drawLine(
        c.inkSoft.copy(alpha = 0.6f), Offset(at.x, at.y + r + 2.dp.toPx()), Offset(at.x, size.height + at.y - r - 2.dp.toPx()), 2.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 2.5.dp.toPx())),
    )
}

/** Something the user should know before going on. */
@Composable
fun Careful(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    val c = LocalAppColors.current
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.carefulFill).padding(start = 16.dp, end = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.WarningAmber, null, tint = c.careful)
        Text(text, color = c.ink, style = LocalAppType.current.body, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
        if (action != null) TextAction(action, onClick = onAction)
    }
}

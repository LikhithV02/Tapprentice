package com.tapprentice.web.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tapprentice.chat.TaskState
import com.tapprentice.ui.AppButton
import com.tapprentice.ui.AppField
import com.tapprentice.ui.IconAction
import com.tapprentice.ui.Mood
import com.tapprentice.ui.PanelShape
import com.tapprentice.ui.Status
import com.tapprentice.ui.Tone
import com.tapprentice.ui.theme.LocalAppColors
import com.tapprentice.ui.theme.LocalAppType
import com.tapprentice.web.BrowserController
import com.tapprentice.web.BrowserUi
import com.tapprentice.web.WebPage
import kotlinx.coroutines.delay

/** The phone's own web view. [onReady] is called once. */
@Composable
expect fun PageView(onReady: (WebPage) -> Unit, modifier: Modifier)

@Composable
fun BrowserScreen(controller: BrowserController, ui: BrowserUi) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    Column(Modifier.fillMaxSize().background(c.page).safeDrawingPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.Rounded.Close, "Close the website") { controller.close() }
            Text(ui.host, color = c.ink, style = t.cardTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
            if (ui.running) AppButton("Stop", Modifier.padding(end = 8.dp), Tone.QUIET) { controller.stop() }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) { PageView(controller::attach, Modifier.fillMaxSize()) }
        Column(
            Modifier.fillMaxWidth().padding(8.dp).background(c.card, PanelShape).border(1.dp, c.line, PanelShape).padding(16.dp),
            Arrangement.spacedBy(10.dp),
        ) {
            val confirm = ui.confirm; val question = ui.question; val result = ui.result
            when {
                result != null -> {
                    Status(
                        when (ui.state) { TaskState.DONE -> "Done"; TaskState.STOPPED -> "Stopped"; TaskState.HANDED_BACK -> "Over to you"; else -> "Couldn't finish" },
                        when (ui.state) { TaskState.DONE -> Mood.DONE; TaskState.STOPPED -> Mood.STOPPED; else -> Mood.CAREFUL },
                    )
                    // A long answer scrolls, so the button below stays in sight.
                    Text(result, color = c.ink, style = t.body, modifier = Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState()))
                    AppButton("Back to chat", Modifier.fillMaxWidth()) { controller.close() }
                }
                confirm != null -> {
                    Text(confirm.action + "?", color = c.ink, style = t.cardTitle)
                    Text(confirm.reason, color = c.inkSoft, style = t.body)
                    // A tap meant for the page must not land on a button that just appeared.
                    var armed by remember(confirm) { mutableStateOf(false) }
                    LaunchedEffect(confirm) { delay(600); armed = true }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AppButton("Don't", Modifier.weight(1f), Tone.QUIET) { controller.answer(false) }
                        AppButton("Allow", Modifier.weight(1f), enabled = armed) { controller.answer(true) }
                    }
                }
                question != null -> {
                    var words by remember(question) { mutableStateOf("") }
                    AppField(question, words, { words = it })
                    AppButton("Answer", Modifier.fillMaxWidth(), enabled = words.isNotBlank()) { controller.answer(words) }
                }
                else -> {
                    Status(ui.now, Mood.WORKING)
                    Text(ui.goal, color = c.inkSoft, style = t.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

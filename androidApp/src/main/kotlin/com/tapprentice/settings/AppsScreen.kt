package com.tapprentice.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.tapprentice.agent.InstalledApp
import com.tapprentice.agent.PaymentGuard
import com.tapprentice.ui.AppField
import com.tapprentice.ui.Careful
import com.tapprentice.ui.IconAction
import com.tapprentice.ui.theme.LocalAppColors
import com.tapprentice.ui.theme.LocalAppType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class Listed(val app: InstalledApp, val alwaysClosed: Boolean)

/** Where the user says which apps are none of the agent's business. */
@Composable
fun AppsScreen(settings: AgentSettings, onBack: () -> Unit) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    val context = LocalContext.current
    var restricted by remember { mutableStateOf(settings.restricted) }
    // The order is made once, so that a row does not jump away from under the finger.
    val first = remember { settings.restricted }
    val apps by produceState<List<Listed>?>(null) {
        value = withContext(Dispatchers.Default) {
            launchable(context).map { Listed(it, PaymentGuard.isPaymentApp(it.packageName, it.label)) }
                .sortedWith(compareBy({ it.app.packageName !in first }, { it.alwaysClosed }, { it.app.label.lowercase() }))
        }
    }
    var search by rememberSaveable { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(c.page).safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconAction(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = onBack)
                Text("Apps to stay out of", color = c.ink, style = t.title)
            }
            LazyColumn(Modifier.weight(1f)) {
                item {
                    Column(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(12.dp)) {
                        Text("Switch on any app I should stay out of. I won't open it, read it or tap in it, and I won't record there. A website of the same service in a browser is not covered.", color = c.inkSoft, style = t.body)
                        AppField("Find an app", search, { search = it }, singleLine = true)
                        if (failed) Careful("This could not be saved. Please try again.")
                        if (apps == null) Text("Reading your apps…", color = c.inkSoft, style = t.body)
                    }
                }
                items(apps.orEmpty().filter { it.app.label.contains(search.trim(), ignoreCase = true) }, key = { it.app.packageName }) { row ->
                    val name = row.app.packageName
                    val on = row.alwaysClosed || name in restricted
                    Row(
                        Modifier.fillMaxWidth().toggleable(on, enabled = !row.alwaysClosed, role = Role.Switch) { stayOut ->
                            val next = if (stayOut) restricted + name else restricted - name
                            failed = !settings.restrict(next)
                            restricted = settings.restricted
                        }.heightIn(min = 64.dp).padding(vertical = 8.dp),
                        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                    ) {
                        AppIcon(name)
                        Column(Modifier.weight(1f)) {
                            Text(row.app.label, color = c.ink, style = t.cardTitle)
                            if (row.alwaysClosed) Text("Payments, banking or trading. Always closed to me", color = c.inkSoft, style = t.small)
                        }
                        Switch(on, onCheckedChange = null, enabled = !row.alwaysClosed)
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIcon(packageName: String) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.Default) { runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(96, 96).asImageBitmap() }.getOrNull() }
    }
    Box(Modifier.size(40.dp)) { image?.let { Image(it, null, Modifier.size(40.dp)) } }
}

private fun launchable(context: Context): List<InstalledApp> =
    context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .filter { it.activityInfo.packageName != context.packageName }.distinctBy { it.activityInfo.packageName }
        .map { InstalledApp(it.loadLabel(context.packageManager).toString(), it.activityInfo.packageName) }

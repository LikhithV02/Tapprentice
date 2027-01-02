package com.tapprentice

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeUIViewController
import com.tapprentice.chat.ChatController
import com.tapprentice.chat.PhoneAgent
import com.tapprentice.chat.TaskReport
import com.tapprentice.chat.TaskState
import com.tapprentice.chat.ui.ChatScreen
import com.tapprentice.data.openStorage
import com.tapprentice.gemini.GeminiChat
import com.tapprentice.gemini.GeminiHttpApi
import com.tapprentice.web.BrowserController
import com.tapprentice.web.ui.BrowserScreen
import com.tapprentice.offer.Offer
import com.tapprentice.offer.OfferAgent
import com.tapprentice.offer.OfferKind
import com.tapprentice.plan.inWords
import com.tapprentice.plan.withWeekday
import com.tapprentice.routine.Routine
import com.tapprentice.ui.AppButton
import com.tapprentice.ui.AppCard
import com.tapprentice.ui.AppField
import com.tapprentice.ui.Careful
import com.tapprentice.ui.IconAction
import com.tapprentice.ui.Mood
import com.tapprentice.ui.Status
import com.tapprentice.ui.Tone
import com.tapprentice.ui.theme.AppTheme
import com.tapprentice.ui.theme.LocalAppColors
import com.tapprentice.ui.theme.LocalAppType
import com.tapprentice.ui.theme.Look
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import platform.Foundation.NSUserDefaults
import platform.UIKit.UIDevice
import platform.UIKit.UIViewController
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** What only Swift can do well. Every answer comes back on the main thread. */
interface IosPhone {
    /** Null when there is none. */
    fun readKey(): String?
    fun saveKey(key: String): Boolean
    fun forgetKey()
    fun open(link: String, done: (Boolean) -> Unit)
    /** Shows Apple's own message page inside this app. True when it was sent, false when not, and null when this iPhone can't send messages. */
    fun writeMessage(number: String?, text: String, done: (Boolean?) -> Unit)
    /** Shows Apple's own event page. True when the user added it. Times are like 2027-01-31T18:30. */
    fun addEvent(title: String, start: String, end: String?, place: String?, done: (Boolean) -> Unit)
    /** Null when it was saved, otherwise why not. */
    fun addReminder(title: String, due: String?, done: (String?) -> Unit)
    /** Null when it was set, otherwise why not. [days] are 1 for Monday to 7 for Sunday, and [words] describe it in the list. */
    fun setAlarm(title: String, hour: Int, minute: Int, date: String?, days: List<Int>, words: String, done: (String?) -> Unit)
    fun alarms(): List<IosAlarm>
    fun deleteAlarm(id: String)
    /** 0 as the phone, 1 light, 2 dark. For the keyboard and the status bar, which are not drawn here. */
    fun show(look: Int)
    val uses24Hours: Boolean
}

class IosAlarm(val id: String, val words: String)

private class NoAgent : PhoneAgent {
    override val ready: StateFlow<Boolean> = MutableStateFlow(true)
    override fun run(goal: String, onEnd: (TaskReport) -> Unit) = "An iPhone lets no app do this."
    override fun run(routine: Routine, values: Map<String, String>, onEnd: (TaskReport) -> Unit) = run("", onEnd)
}

private class IosOffers(private val phone: IosPhone, private val timeInWords: (String) -> String) : OfferAgent {
    override fun run(offer: Offer, onEnd: (TaskReport) -> Unit): String? {
        fun end(state: TaskState, message: String) = onEnd(TaskReport(state, message, emptyList()))
        fun value(name: String) = offer.values[name]
        val link = offer.link()
        fun openLink(link: String) = phone.open(link) { opened ->
            if (!opened) end(TaskState.FAILED, "This iPhone could not open it. Is the app installed?")
            else end(if (offer.endsHere) TaskState.DONE else TaskState.HANDED_BACK, offer.afterwards())
        }
        when {
            offer.kind == OfferKind.MESSAGE && value("app") == "Messages" -> phone.writeMessage(value("number"), value("text")!!) { sent ->
                when (sent) {
                    true -> end(TaskState.DONE, "You sent it.")
                    false -> end(TaskState.CANCELLED, "You closed it without sending.")
                    null -> openLink(link!!)
                }
            }
            link != null -> openLink(link)
            offer.kind == OfferKind.EVENT -> phone.addEvent(value("title")!!, value("start")!!, value("end"), value("place")) { added ->
                end(if (added) TaskState.DONE else TaskState.CANCELLED, if (added) offer.afterwards() else "You closed it without adding it.")
            }
            offer.kind == OfferKind.ALARM -> {
                val (hour, minute) = value("time")!!.split(':').map { it.toInt() }
                phone.setAlarm(value("title") ?: "Alarm", hour, minute, value("date"), offer.weekdays, offer.inWords(timeInWords).removePrefix("Set an alarm for ")) { problem ->
                    end(if (problem == null) TaskState.DONE else TaskState.FAILED, problem ?: offer.afterwards())
                }
            }
            else -> phone.addReminder(value("title")!!, value("start")) { problem -> end(if (problem == null) TaskState.DONE else TaskState.FAILED, problem ?: offer.afterwards()) }
        }
        return null
    }
}

/** Lives as long as the app, as on Android. */
@OptIn(ExperimentalTime::class)
private class IosApp(val phone: IosPhone) {
    private val defaults = NSUserDefaults.standardUserDefaults
    var hasKey by mutableStateOf(phone.readKey() != null)
    var look by mutableStateOf(Look.entries.getOrElse(defaults.integerForKey("look").toInt()) { Look.PHONE })
        private set

    // A reply may take minutes, as long as words keep coming.
    private val http = HttpClient(Darwin) { engine { configureSession { timeoutIntervalForRequest = 60.0 } } }
    private val quick = HttpClient(Darwin) { engine { configureSession { timeoutIntervalForRequest = 20.0 } } }
    private val clock = { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).let { "${it.date.withWeekday()} ${it.date.year}, ${it.time.inWords(true)}" } }
    val browser = BrowserController(MainScope(), GeminiHttpApi(quick) { phone.readKey() }, now = clock)
    val chat = ChatController(
        MainScope(), openStorage().chats, GeminiChat(http) { phone.readKey() }, NoAgent(),
        clock = { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).let { "${it.date.withWeekday()} ${it.date.year}, ${it.time.inWords(true)} (${it.date}), on iOS ${UIDevice.currentDevice.systemVersion}" } },
        offers = IosOffers(phone, ::timeInWords), timeInWords = ::timeInWords, web = browser,
    )

    init { phone.show(look.ordinal) }

    fun choose(new: Look) {
        look = new
        defaults.setInteger(new.ordinal.toLong(), "look")
        phone.show(new.ordinal)
    }

    private fun timeInWords(s: String) = runCatching {
        when {
            'T' in s -> LocalDateTime.parse(s).let { "${it.date.withWeekday()} at ${it.time.inWords(phone.uses24Hours)}" }
            ':' in s -> LocalTime.parse(s).inWords(phone.uses24Hours)
            else -> LocalDate.parse(s).withWeekday()
        }
    }.getOrDefault(s)
}

/** The whole app, for Swift to show. */
fun mainViewController(phone: IosPhone): UIViewController {
    val app = IosApp(phone)
    return ComposeUIViewController {
        AppTheme(app.look) {
            var settings by remember { mutableStateOf(false) }
            val website by app.browser.ui.collectAsState()
            val open = website
            if (open != null) BrowserScreen(app.browser, open)
            else if (settings) IosSettings(app) { settings = false }
            else ChatScreen(app.chat, app.hasKey, onSettings = { settings = true }, onTaskStarted = { }, onRoutines = null, onSaveRoutine = { })
        }
    }
}

@Composable
private fun IosSettings(app: IosApp, onBack: () -> Unit) {
    val c = LocalAppColors.current
    val t = LocalAppType.current
    var key by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    val save = { if (key.isNotBlank()) { failed = !app.phone.saveKey(key); if (!failed) { key = ""; app.hasKey = true } } }
    Box(Modifier.fillMaxSize().background(c.page).safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp), Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconAction(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = onBack)
                Text("Settings", color = c.ink, style = t.title)
            }
            Text("Your chats go to Google's Gemini with your own key. With a free key, Google may use them to improve its products. They are stored on this iPhone.", color = c.inkSoft, style = t.body)
            AppCard {
                if (app.hasKey) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Gemini API key", color = c.ink, style = t.cardTitle)
                        Status("In the Keychain, on this iPhone only", Mood.DONE)
                    }
                    AppButton("Remove", tone = Tone.TINT) { app.phone.forgetKey(); app.hasKey = false }
                } else {
                    AppField(
                        "Gemini API key", key, { key = it.trim() }, placeholder = "Paste it here", singleLine = true, visual = PasswordVisualTransformation(),
                        keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done), actions = KeyboardActions(onDone = { save() }),
                    )
                    AppButton("Save key", Modifier.fillMaxWidth(), enabled = key.isNotBlank()) { save() }
                }
                if (failed) Careful("The Keychain did not accept the key, so it was not saved.")
            }
            AppCard {
                Text("Light or dark", color = c.ink, style = t.cardTitle)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((choice, name) in listOf(Look.PHONE to "Same as phone", Look.LIGHT to "Light", Look.DARK to "Dark")) {
                        AppButton(name, Modifier.weight(if (choice == Look.PHONE) 1.8f else 1f).semantics { selected = choice == app.look }, if (choice == app.look) Tone.PRIMARY else Tone.QUIET) { app.choose(choice) }
                    }
                }
            }
            var alarms by remember { mutableStateOf(app.phone.alarms()) }
            if (alarms.isNotEmpty()) AppCard {
                Text("Your alarms", color = c.ink, style = t.cardTitle)
                alarms.forEach { a ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(a.words, color = c.ink, style = t.body, modifier = Modifier.weight(1f))
                        IconAction(Icons.Rounded.DeleteOutline, "Delete the alarm ${a.words.lineSequence().first()}", tint = c.inkSoft) { app.phone.deleteAlarm(a.id); alarms = app.phone.alarms() }
                    }
                }
            }
            AppCard {
                Text("What I can do on an iPhone", color = c.ink, style = t.cardTitle)
                Text("Apple lets no app tap inside other apps. I can write a WhatsApp message, text or mail, fill in a calendar event, save a reminder, set an alarm, run one of your Shortcuts, and open apps, pages and places. You press Send or Add yourself. On public websites I can do the work myself, in my own browser.", color = c.inkSoft, style = t.body)
                Text("There is no screen access to turn on here, as there is on Android.", color = c.inkSoft, style = t.body)
                Text("For something at a set time, make an automation in Apple's Shortcuts app.", color = c.inkSoft, style = t.body)
            }
        }
    }
}

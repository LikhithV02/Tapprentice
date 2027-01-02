package com.tapprentice.gemini

import com.tapprentice.gemini.*
import com.tapprentice.agent.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class GeminiBrainTest {
    private class FakeApi(val pick: Map<String, Choice> = emptyMap(), val text: String = "") : GeminiApi {
        val questions = mutableListOf<Map<String, Question>>()
        val inputs = mutableListOf<String>()
        val written = mutableListOf<Pair<String, Thinking>>()
        val calls get() = questions.size + written.size
        override suspend fun choose(input: String, questions: Map<String, Question>): Map<String, Choice> {
            inputs += input; this.questions += questions; return pick
        }
        override suspend fun write(system: String, input: String, thinking: Thinking, image: ByteArray?): String {
            written += input to thinking; return text
        }
        override suspend fun connect() = Unit
        var sense = 1.0
        var spoken = ""
        var vocabulary = emptyList<String>()
        var checks = 0
        override suspend fun judge(input: String, yesNo: Map<String, YesNo>, choices: Map<String, Question>): Judgement {
            checks++; inputs += input
            return Judgement(yesNo.mapValues { sense }, pick.filterKeys { it in choices })
        }
        override suspend fun transcribe(wav: ByteArray, vocabulary: List<String>): String { this.vocabulary = vocabulary; return spoken }
    }

    private fun el(id: Int, label: String, role: String = "button", viewId: String? = null, enabled: Boolean = true, checkable: Boolean = false, scrollable: Boolean = false, password: Boolean = false) =
        UiElement(id, id, role, label, viewId = viewId, bounds = Bounds(0, 0, 9, 9), editable = role == "field", enabled = enabled, checkable = checkable, scrollable = scrollable, password = password)

    private fun request(vararg e: UiElement, goal: String = "find lofi", history: List<String> = emptyList(), pkg: String = "app", kind: StepKind = StepKind.NEXT, problem: String? = null) =
        StepRequest("SYSTEM", "FULL", null, kind, goal, history, ScreenSnapshot(pkg, "App", 9, 9, e.toList()), problem)

    private fun decide(api: FakeApi, r: StepRequest): String = runBlocking {
        val apps = listOf(InstalledApp("YouTube", "yt"), InstalledApp("Chrome", "ch"))
        GeminiBrain(api, SafetyPolicy("own"), { apps }).apply { prepare() }.decide(r)
    }

    private fun sure(key: String, vararg more: Pair<String, Choice>) = mapOf("next" to Choice(key, 0.9), *more)

    @Test
    fun aTapNeedsOneCallAndNoWriting() {
        val api = FakeApi(sure("tap_002"))
        val r = request(el(1, "Home"), el(2, "Search"))
        val step = ActionParser.parse(decide(api, r), screen = r.screen)
        assertEquals(AgentAction.Tap(2), assertIs<ParsedStep.Ok>(step).action)
        assertEquals(1, api.calls)
    }

    @Test
    fun wordsForAFieldComeFromTheTextModel() {
        val search = request(el(4, "Search YouTube", "field"))
        assertEquals("do: enter #4 lofi music", decide(FakeApi(sure("type_004"), "lofi\n music "), search))
        // Only search fields are submitted. A message stays unsent until the user allows the Send button.
        val message = request(el(4, "Message", "field"))
        assertEquals("do: type #4 On my way", decide(FakeApi(sure("type_004"), "On my way"), message))
    }

    @Test
    fun opensAppsAndSettingsFromTheSameCall() {
        val app = FakeApi(sure("open_app", "app" to Choice("app_001", 0.9)))
        assertEquals("do: open YouTube", decide(app, request()))
        assertEquals(1, app.calls)
        assertEquals("do: settings display", decide(FakeApi(sure("open_settings", "page" to Choice("display", 0.8))), request()))
    }

    @Test
    fun thinksWhenUnsureStuckOrCorrected() {
        val unsure = FakeApi(mapOf("next" to Choice("tap_001", 0.3)), "plan: x\ndo: tap #1")
        assertEquals("plan: x\ndo: tap #1", decide(unsure, request(el(1, "A"))))
        assertEquals("FULL" to Thinking.MINIMAL, unsure.written.single())
        val unsureApp = FakeApi(sure("open_app", "app" to Choice("app_001", 0.2)), "do: back")
        assertEquals("do: back", decide(unsureApp, request()))
        val stuck = FakeApi(sure("tap_001"), "do: back")
        assertEquals("do: back", decide(stuck, request(el(1, "A"), history = listOf("Tap \"A\", but the screen did not change", "Scroll down, but the screen did not change"))))
        assertTrue(stuck.questions.isEmpty())
        assertEquals(Thinking.LOW, stuck.written.single().second)
        val corrected = FakeApi(sure("tap_001"), "do: back")
        assertEquals("do: back", decide(corrected, request(el(1, "A"), problem = "there is no #9")))
    }

    @Test
    fun theBrightnessSliderIsNotAnUnlockRequest() {
        val api = FakeApi(text = "do: slide #1 30")
        assertEquals("do: slide #1 30", decide(api, request(el(1, "Display brightness", "slider"), pkg = "com.android.systemui")))
    }

    @Test
    fun privateScreensNeverLeaveThePhone() {
        for (pkg in listOf("com.phonepe.app", "com.mybank.mobile", "com.google.android.permissioncontroller", "com.android.systemui", "own")) for (kind in StepKind.entries) {
            val api = FakeApi(sure("tap_001"), "text")
            val reply = decide(api, request(el(1, "Balance 500"), pkg = pkg, kind = kind))
            assertEquals(0, api.calls, "$pkg $kind")
            assertContains(reply, "not sent to Gemini")
            if (kind == StepKind.NEXT) assertIs<AgentAction.GiveUp>(assertIs<ParsedStep.Ok>(ActionParser.parse(reply)).action)
        }
    }

    @Test
    fun onlyOffersMovesTheLoopWouldAccept() {
        val elements = arrayOf(
            el(1, "Bluetooth", "switch", checkable = true), el(2, "Off limits", enabled = false),
            el(3, "PIN", "field", password = true), el(4, "Feed", "list", scrollable = true), el(5, "More"),
        )
        fun keys(goal: String, history: List<String> = emptyList()) = DecisionOptions.next(request(*elements, goal = goal, history = history)).map { it.key }
        val question = keys("is bluetooth on")
        assertFalse("tap_001" in question || "tap_002" in question || "type_003" in question || "tap_004" in question)
        assertTrue("tap_005" in question && "scroll_down" in question && "finished" in question)
        assertTrue("tap_001" in keys("turn off bluetooth"))
        assertFalse("tap_005" in keys("go on", listOf("Tap \"More\", but the screen did not change")))
        assertFalse("tap_005" in keys("go on", List(3) { "Tap \"More\"" }))
        assertFalse("scroll_down" in keys("go on", listOf("Scroll down, but the screen did not change")))
        assertFalse("scroll_up" in keys("go on", listOf("Scroll down")))
        assertTrue("scroll_down" in keys("go on", listOf("Scroll down")))
        assertFalse("scroll_down" in DecisionOptions.next(request(el(1, "A"))).map { it.key })
    }

    @Test
    fun answersComeFromTheTextModel() {
        val api = FakeApi(text = "It is on.")
        assertEquals("It is on.", decide(api, request(kind = StepKind.ANSWER)))
        assertTrue(api.questions.isEmpty())
    }

    @Test
    fun aResultIsToldInWords() {
        assertEquals("do: done The answer is 96.", decide(FakeApi(sure("finished_with_result"), "The answer is 96."), request(goal = "work out 12 times 8")))
        assertFalse("finished_with_result" in DecisionOptions.next(request(goal = "what is on")).map { it.key })
    }

    @Test
    fun requestsAreNotStoredAndMatchTheApi() {
        val text = GeminiJson.textRequest("s", "i", Thinking.MINIMAL)
        assertEquals("false", text["store"]!!.jsonPrimitive.content)
        assertEquals("minimal", text["generation_config"]!!.jsonObject["thinking_level"]!!.jsonPrimitive.content)
        val q = GeminiJson.decisionRequest("in", mapOf("next" to Question("which?", mapOf("a" to "A", "b" to "B"))))
        assertEquals("choice", q["questions"]!!.jsonObject["next"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        // Examples from Google's reference.
        val choices = GeminiJson.choices(GeminiJson.parse("""{"answers":{"d":{"type":"choice","choice":"billing","probabilities":{"billing":0.99},"confidence":0.99}},"usage":{}}"""))
        assertEquals("billing", choices["d"]!!.key)
        assertEquals("Hello!", GeminiJson.text(GeminiJson.parse("""{"steps":[{"type":"thought","signature":"x"},{"type":"model_output","content":[{"type":"text","text":"Hello!"}]}]}""")))
        assertFailsWith<GeminiException> { GeminiJson.text(GeminiJson.parse("""{"steps":[]}""")) }
    }

    @Test
    fun failuresAreExplained() {
        val badKey = """[{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}]"""
        assertContains(GeminiJson.explain(400, badKey), "API key")
        assertContains(GeminiJson.explain(429, "{}"), "limit")
        assertContains(GeminiJson.explain(400, """{"error":{"message":"Request blocked","code":"safety"}}"""), "declined")
        assertContains(GeminiJson.explain(503, "<html>"), "trouble")
    }

    @Test
    fun offersGesturesAndEveryOfferedCommandCanBeRead() {
        val r = request(el(1, "Photo"), el(2, "Search", "field"), el(3, "Volume", "slider"), goal = "long press the photo")
        val options = DecisionOptions.next(r)
        val keys = options.map { it.key }
        assertTrue(keys.containsAll(listOf("hold_001", "swipe_left", "zoom_in", "refresh", "go_home", "media_pause", "slide_003")))
        assertEquals(keys.size, keys.toSet().size)
        options.mapNotNull { it.pick as? Pick.Command }.forEach {
            assertIs<ParsedStep.Ok>(ActionParser.parse("do: ${it.line}", screen = r.screen), it.line)
        }
        assertFalse(DecisionOptions.next(request(el(1, "Photo"), goal = "what is this")).any { it.key == "swipe_left" })
    }

    private val spokenTo = SpeechContext(
        listOf(InstalledApp("WhatsApp", "wa"), InstalledApp("PhonePe", "pp")), "Settings", listOf("Dark theme", "Use the volume keys to change tracks", "12:30"),
        listOf("User: send a message to Rahul", "Result: Sent"),
    )

    private fun hear(api: FakeApi) = runBlocking { GeminiEars(api).hear(FloatArray(1600), spokenTo, null) }

    @Test
    fun sensibleSpeechIsNotSlowedDownByARepair() {
        val known = FakeApi().apply { spoken = "Go back." }
        assertEquals("Go back.", hear(known).text)
        assertEquals(0, known.checks)
        assertEquals(0, hear(FakeApi().apply { spoken = "Open WhatsApp." }).let { 0 })
        val sensible = FakeApi(text = "WRONG").apply { spoken = "Search for petrol pumps"; sense = 0.98 }
        assertEquals("Search for petrol pumps", hear(sensible).text)
        assertTrue(sensible.written.isEmpty())
    }

    @Test
    fun misheardWordsAreRepairedWithWhatWasSaidBefore() {
        val api = FakeApi(text = "Open WhatsApp").apply { spoken = "Open Bats app"; sense = 0.05 }
        val t = hear(api)
        assertEquals("Open WhatsApp", t.text)
        assertEquals("Open Bats app", t.before)
        assertContains(api.written.single().first, "Rahul")
        assertEquals(listOf("WhatsApp", "PhonePe", "Rahul", "Dark theme"), api.vocabulary)
    }

    @Test
    fun aRepairMayNotChangeWhatWouldBeDone() {
        fun repaired(heard: String, fixed: String) = hear(FakeApi(text = fixed).apply { spoken = heard; sense = 0.1 }).text
        assertEquals("turn on wife eye", repaired("turn on wife eye", "turn off wifi"))
        assertEquals("don't sand it", repaired("don't sand it", "send it"))
        assertEquals("timer for 5 minute its", repaired("timer for 5 minute its", "timer for 15 minutes"))
        assertEquals("turn on wifi", repaired("turn on wife eye", "turn on wifi"))
        assertEquals("open maps", repaired("open mabs", "open maps"))
        assertEquals("open mabs", repaired("open mabs", "open maps and search for the nearest petrol pump"))
        assertEquals("set timer for 5 minutes", repaired("set timer for five mints", "set timer for 5 minutes"))
    }

    @Test
    fun silenceIsNotAnError() {
        assertEquals("", hear(FakeApi().apply { spoken = "" }).text)
        assertEquals("", GeminiJson.textOrEmpty(GeminiJson.parse("""{"steps":[]}""")))
    }

    @Test
    fun speechRequestsMatchTheApi() {
        val r = GeminiJson.speechRequest(GeminiEars.wav(FloatArray(160)), listOf("PhonePe"))
        val config = r["generation_config"]!!.jsonObject["transcription_config"]!!.jsonObject
        assertEquals("verbatim", config["mode"]!!.jsonPrimitive.content)
        assertContains(config["custom_vocabulary"].toString(), "PhonePe")
        assertEquals("false", r["store"]!!.jsonPrimitive.content)
        assertEquals(44 + 320, GeminiEars.wav(FloatArray(160)).size)
        assertEquals(mapOf("sense" to 0.98), GeminiJson.likely(GeminiJson.parse("""{"answers":{"sense":{"type":"noul","noul":0.98,"confidence":0.98}}}""")))
    }

    @Test
    fun aPictureGoesAlongWithTheWords() {
        val input = GeminiJson.textRequest("s", "what is this", Thinking.LOW, byteArrayOf(1, 2, 3))["input"].toString()
        assertEquals("""[{"type":"text","text":"what is this"},{"type":"image","data":"AQID","mime_type":"image/jpeg"}]""", input)
        assertEquals("\"x\"", GeminiJson.textRequest("s", "x", Thinking.LOW)["input"].toString())
    }

    private fun follow(kind: String, fixed: String = "", heard: String = "it is actually Sharan Nair") = runBlocking {
        GeminiEars(FakeApi(mapOf("kind" to Choice(kind, 0.8)), fixed)).followUp(heard, spokenTo, Earlier("search for charan nair", "Done."))
    }

    @Test
    fun aCorrectionRedoesTheLastRequest() {
        assertEquals(FollowUp.Correction("search for Sharan Nair"), follow("correction", "search for Sharan Nair"))
        assertEquals(FollowUp.NewRequest, follow("new_request"))
        assertEquals(FollowUp.NewRequest, follow("not_for_assistant"))
        assertEquals(FollowUp.NewRequest, follow("correction", "search for Sharan Nair ".repeat(9)))
    }

    @Test
    fun correctedNamesAreLearned() {
        assertEquals(listOf("Sharan"), GeminiEars.newNames("go to youtube and search for charan nair", "go to YouTube and search for Sharan Nair"))
        val context = SpeechContext(emptyList(), "", emptyList(), emptyList(), learned = listOf("Sharan"))
        assertEquals(listOf("Sharan"), GeminiEars.vocabulary(context))
    }

    @Test
    fun sayingItAgainIsNeverTakenForSmallTalk() {
        val last = "go to youtube and search for charan nair youtube channel"
        assertTrue(GeminiEars.repeats("You need to search for Charan Nair", last))
        listOf("yeah I told him we could go tomorrow", "search for cooking videos", "now send it", "can you pass me the water").forEach { assertFalse(GeminiEars.repeats(it, last), it) }
        assertEquals(FollowUp.Correction("search for Sharan Nair"), follow("not_for_assistant", "search for Sharan Nair", heard = "you need to search for charan nair"))
    }

    @Test
    fun aSpokenCorrectionIsNotRepairedFirst() {
        val api = FakeApi(mapOf("kind" to Choice("correction", 0.9)), "search for Sharan Nair").apply { spoken = "It is actually Sharan Nair"; sense = 0.4 }
        val t = runBlocking { GeminiEars(api).hear(FloatArray(1600), spokenTo, Earlier("search for charan nair", "Done.")) }
        assertEquals(FollowUp.Correction("search for Sharan Nair"), t.about)
        assertEquals(1, api.written.size)
        assertEquals(1, api.checks)
    }
}

package com.tapprentice.gemini

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.io.IOException
import kotlin.io.encoding.Base64

class Question(val instructions: String, val options: Map<String, String>)

class YesNo(val instructions: String, val yes: String, val no: String)

/** [likely] holds how likely a yes is, from 0 to 1. */
class Judgement(val likely: Map<String, Double>, val choices: Map<String, Choice>)

class Choice(val key: String, val confidence: Double)

enum class Thinking(val level: String) { MINIMAL("minimal"), LOW("low") }

/** A failure worded for the user. */
class GeminiException(message: String, cause: Throwable? = null) : Exception(message, cause)

interface GeminiApi {
    /** Answers every question about [input] in one pass. */
    suspend fun choose(input: String, questions: Map<String, Question>): Map<String, Choice>
    /** [image] is a JPEG that goes with [input]. */
    suspend fun write(system: String, input: String, thinking: Thinking, image: ByteArray? = null): String
    /** Answers yes/no and multiple-choice questions about [input] in one pass. */
    suspend fun judge(input: String, yesNo: Map<String, YesNo>, choices: Map<String, Question>): Judgement
    /** The words in a WAV recording, or an empty string when there are none. */
    suspend fun transcribe(wav: ByteArray, vocabulary: List<String>): String
    /** Opens the connection early and finds out whether the key works. */
    suspend fun connect()
}

/** [http] is made by each platform with short timeouts, and kept for the whole app run to save a handshake on every step. */
class GeminiHttpApi(
    private val http: HttpClient,
    private val log: (String) -> Unit = {},
    private val apiKey: () -> String?,
) : GeminiApi {

    override suspend fun choose(input: String, questions: Map<String, Question>): Map<String, Choice> =
        GeminiJson.choices(send("decisions", GeminiJson.decisionRequest(input, questions)))

    override suspend fun write(system: String, input: String, thinking: Thinking, image: ByteArray?): String =
        GeminiJson.text(send("interactions", GeminiJson.textRequest(system, input, thinking, image)))

    override suspend fun judge(input: String, yesNo: Map<String, YesNo>, choices: Map<String, Question>): Judgement =
        send("decisions", GeminiJson.decisionRequest(input, choices, yesNo)).let { Judgement(GeminiJson.likely(it), GeminiJson.choices(it)) }

    override suspend fun transcribe(wav: ByteArray, vocabulary: List<String>): String =
        GeminiJson.textOrEmpty(send("interactions", GeminiJson.speechRequest(wav, vocabulary)))

    override suspend fun connect() {
        exchange { http.get("$BASE/models/$DECISION_MODEL") { header(KEY_HEADER, key()) } }
    }

    private suspend fun send(path: String, body: JsonObject): JsonObject = exchange {
        http.post("$BASE/$path") {
            header(KEY_HEADER, key())
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
    }

    private fun key() = apiKey() ?: throw GeminiException("Add your Gemini API key in Tapprentice first.")

    /** Tries once more when the network or the server had a passing problem. */
    private suspend fun exchange(call: suspend () -> HttpResponse): JsonObject {
        for (attempt in 1..2) {
            val last = attempt == 2
            try {
                val response = call()
                val body = response.bodyAsText()
                val status = response.status.value
                if (status in 200..299) return GeminiJson.parse(body)
                log("Gemini answered $status: ${GeminiJson.errorMessage(body)}")
                if (status < 500 || last) throw GeminiException(GeminiJson.explain(status, body))
            } catch (e: IOException) {
                log("Could not reach Gemini: ${e::class.simpleName}")
                if (last) throw GeminiException("I can't reach Gemini. Check the internet connection.", e)
            }
            delay(RETRY_MILLIS)
        }
        error("unreachable")
    }

    companion object {
        const val DECISION_MODEL = "gemini-decision-2"
        const val TEXT_MODEL = "gemini-helium"
        const val SPEECH_MODEL = "gemini-transcribe-1"
        internal const val BASE = "https://generativelanguage.googleapis.com/v1beta"
        internal const val KEY_HEADER = "x-goog-api-key"
        private const val RETRY_MILLIS = 300L
    }
}

/** The request and response formats, apart from the network so they can be tested. */
object GeminiJson {
    private val json = Json { ignoreUnknownKeys = true }

    fun decisionRequest(input: String, questions: Map<String, Question>, yesNo: Map<String, YesNo> = emptyMap()): JsonObject = buildJsonObject {
        put("model", GeminiHttpApi.DECISION_MODEL)
        put("input", input)
        putJsonObject("questions") {
            yesNo.forEach { (id, q) ->
                putJsonObject(id) {
                    put("type", "noul")
                    put("instructions", q.instructions)
                    putJsonObject("criteria") {
                        put("true_description", q.yes)
                        put("false_description", q.no)
                    }
                }
            }
            questions.forEach { (id, q) ->
                putJsonObject(id) {
                    put("type", "choice")
                    put("instructions", q.instructions)
                    putJsonObject("criteria") { q.options.forEach { (key, about) -> put(key, about) } }
                }
            }
        }
    }

    fun textRequest(system: String, input: String, thinking: Thinking, image: ByteArray? = null): JsonObject = buildJsonObject {
        put("model", GeminiHttpApi.TEXT_MODEL)
        put("system_instruction", system)
        if (image == null) put("input", input) else putJsonArray("input") {
            addJsonObject { put("type", "text"); put("text", input) }
            addJsonObject { put("type", "image"); put("data", Base64.encode(image)); put("mime_type", "image/jpeg") }
        }
        // The API keeps requests for up to 55 days unless told not to, and these contain the screen.
        put("store", false)
        putJsonObject("generation_config") { put("thinking_level", thinking.level) }
    }

    fun likely(response: JsonObject): Map<String, Double> =
        (response["answers"] as? JsonObject).orEmpty().mapNotNull { (id, answer) ->
            (answer as? JsonObject)?.get("noul")?.jsonPrimitive?.doubleOrNull?.let { id to it }
        }.toMap()

    fun speechRequest(wav: ByteArray, vocabulary: List<String>): JsonObject = buildJsonObject {
        put("model", GeminiHttpApi.SPEECH_MODEL)
        put("store", false)
        putJsonArray("input") {
            addJsonObject {
                put("type", "audio")
                put("data", Base64.encode(wav))
                put("mime_type", "audio/wav")
            }
        }
        putJsonObject("generation_config") {
            putJsonObject("transcription_config") {
                // The other mode, "smart", would carry out "delete the text" on the transcript itself.
                put("mode", "verbatim")
                putJsonArray("language_codes") { add("en-IN") }
                if (vocabulary.isNotEmpty()) putJsonArray("custom_vocabulary") { vocabulary.forEach { add(it) } }
            }
        }
    }

    fun choices(response: JsonObject): Map<String, Choice> =
        (response["answers"] as? JsonObject).orEmpty().mapNotNull { (id, answer) ->
            val a = answer as? JsonObject ?: return@mapNotNull null
            val key = a["choice"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            id to Choice(key, a["confidence"]?.jsonPrimitive?.doubleOrNull ?: 0.0)
        }.toMap()

    fun text(response: JsonObject): String =
        textOrEmpty(response).ifEmpty { throw GeminiException("Gemini sent an empty reply. Try again.") }

    fun textOrEmpty(response: JsonObject): String =
        (response["steps"] as? JsonArray).orEmpty().map { it.jsonObject }
            .filter { it["type"]?.jsonPrimitive?.contentOrNull == "model_output" }
            .flatMap { it["content"]?.jsonArray.orEmpty() }
            .mapNotNull { (it.jsonObject["text"] as? JsonPrimitive)?.contentOrNull }
            .joinToString("").trim()

    fun parse(body: String): JsonObject = try {
        json.parseToJsonElement(body).jsonObject
    } catch (e: IllegalArgumentException) {
        throw GeminiException("Gemini sent a reply I can't read.", e)
    }

    fun errorMessage(body: String): String = error(body)?.get("message")?.jsonPrimitive?.contentOrNull.orEmpty().take(300)

    fun explain(status: Int, body: String): String {
        val message = errorMessage(body)
        return when {
            status == 401 || status == 403 || message.contains("API key", ignoreCase = true) ->
                "Gemini did not accept the API key. Check it in Tapprentice."
            status == 429 -> "Gemini's usage limit for this key is reached. Wait a minute and try again."
            status >= 500 -> "Gemini is having trouble right now. Try again in a moment."
            (error(body)?.get("code") as? JsonPrimitive)?.contentOrNull in BLOCKED -> "Gemini declined to work with this screen."
            else -> "Gemini rejected the request ($status)."
        }
    }

    /** Some endpoints wrap the error object in a list. */
    private fun error(body: String): JsonObject? = runCatching {
        val root = json.parseToJsonElement(body)
        ((root as? JsonArray)?.firstOrNull() ?: root).jsonObject["error"]?.jsonObject
    }.getOrNull()

    private val BLOCKED = setOf("safety", "prohibited_content", "blocklist", "image_safety", "content_blocked")
}

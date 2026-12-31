package com.tapprentice.gemini

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

sealed interface ChatEvent {
    data class Text(val more: String) : ChatEvent
    /** The whole turn, in the form Gemini wants back on the next one. */
    data class Finished(val steps: List<JsonObject>) : ChatEvent
}

interface ChatModel {
    /** Throws [GeminiException], worded for the user, when the reply can't be completed. */
    fun reply(system: String, history: List<JsonObject>): Flow<ChatEvent>
}

/** [http] must allow long replies, so it can't share the agent's client and its short time limit. */
class GeminiChat(
    private val http: HttpClient,
    private val log: (String) -> Unit = {},
    private val apiKey: () -> String?,
) : ChatModel {

    override fun reply(system: String, history: List<JsonObject>): Flow<ChatEvent> = flow {
        val key = apiKey() ?: throw GeminiException("Add your Gemini API key in Settings first.")
        val body = ChatJson.request(system, history).toString()
        for (attempt in 1..2) {
            var started = false
            try {
                http.preparePost("${GeminiHttpApi.BASE}/interactions?alt=sse") {
                    header(GeminiHttpApi.KEY_HEADER, key)
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }.execute { response ->
                    val status = response.status.value
                    if (status !in 200..299) {
                        val problem = response.bodyAsText()
                        log("Gemini answered $status: ${GeminiJson.errorMessage(problem)}")
                        if (status < 500 || attempt == 2) throw GeminiException(GeminiJson.explain(status, problem))
                        return@execute
                    }
                    val turn = TurnAssembler()
                    val lines = response.bodyAsChannel()
                    while (true) {
                        val line = lines.readUTF8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data.isEmpty() || data == "[DONE]") continue
                        turn.accept(GeminiJson.parse(data))?.let { started = true; emit(ChatEvent.Text(it)) }
                    }
                    started = true
                    emit(ChatEvent.Finished(turn.finish()))
                }
                if (started) return@flow
            } catch (e: IOException) {
                log("Could not reach Gemini: ${e::class.simpleName}")
                // Trying again after some words were shown would repeat them.
                if (started) throw GeminiException("The connection dropped before the reply was finished.", e)
                if (attempt == 2) throw GeminiException("I can't reach Gemini. Check the internet connection.", e)
            }
            delay(300)
        }
    }
}

/** Puts a streamed turn back together, step by step. */
class TurnAssembler {
    private class Step(val start: JsonObject) {
        val text = StringBuilder()
        val arguments = StringBuilder()
        var signature: String? = null
        val type get() = start.string("type")
    }

    private val steps = LinkedHashMap<Int, Step>()
    private var completed = false

    /** Returns words to show, if this event brought any. */
    fun accept(event: JsonObject): String? {
        val index = (event["index"] as? JsonPrimitive)?.intOrNull ?: 0
        when (event.string("event_type")) {
            "step.start" -> (event["step"] as? JsonObject)?.let { steps[index] = Step(it) }
            "step.delta" -> {
                val step = steps[index] ?: return null
                val delta = event["delta"] as? JsonObject ?: return null
                when (delta.string("type")) {
                    "text" -> if (step.type == "model_output") return delta.string("text")?.also { step.text.append(it) }
                    "arguments_delta" -> step.arguments.append(delta.string("arguments").orEmpty())
                    "thought_signature" -> step.signature = delta.string("signature")
                }
            }
            "interaction.completed" -> {
                val status = (event["interaction"] as? JsonObject)?.string("status")
                if (status == "failed" || status == "cancelled") throw GeminiException("Gemini could not finish the reply. Try again.")
                completed = true
            }
            "error" -> throw GeminiException((event["error"] as? JsonObject)?.string("message")?.let { "Gemini stopped: ${it.take(200)}" } ?: "Gemini stopped. Try again.")
        }
        return null
    }

    fun finish(): List<JsonObject> {
        if (!completed) throw GeminiException("The connection dropped before the reply was finished.")
        val turn = steps.values.map(::whole)
        if (turn.none { it.string("type") == "function_call" || ChatJson.textOf(it).isNotBlank() }) throw GeminiException("Gemini sent an empty reply. Try again.")
        return turn
    }

    private fun whole(step: Step): JsonObject {
        val more = buildMap {
            if (step.type == "model_output" && step.text.isNotEmpty()) put("content", ChatJson.content(step.text.toString()))
            if (step.arguments.isNotEmpty()) put("arguments", GeminiJson.parse(step.arguments.toString()))
            step.signature?.let { put("signature", JsonPrimitive(it)) }
        }
        return JsonObject(step.start + more)
    }
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

object ChatJson {
    const val TOOL = "run_phone_task"

    class Call(val id: String, val goal: String)

    fun request(system: String, history: List<JsonObject>): JsonObject = buildJsonObject {
        put("model", GeminiHttpApi.TEXT_MODEL)
        put("system_instruction", system)
        put("input", JsonArray(history))
        // Google would otherwise keep the conversation for up to 55 days.
        put("store", false)
        put("stream", true)
        putJsonObject("generation_config") { put("thinking_level", Thinking.LOW.level) }
        putJsonArray("tools") {
            addJsonObject {
                put("type", "function")
                put("name", TOOL)
                put("description", "Proposes a task for an agent that operates this phone: opening apps, tapping, typing, changing settings, reading what is on a screen. The user sees the goal and must press Start.")
                putJsonObject("parameters") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("goal") {
                            put("type", "string")
                            put("description", "The whole task in one or two plain sentences, written as an instruction, with every name, number and message text it needs. The agent does not see this conversation.")
                        }
                    }
                    putJsonArray("required") { add(JsonPrimitive("goal")) }
                }
            }
        }
    }

    fun content(text: String) = buildJsonArray { addJsonObject { put("type", "text"); put("text", text) } }

    fun user(text: String) = buildJsonObject { put("type", "user_input"); put("content", content(text)) }

    fun model(text: String) = buildJsonObject { put("type", "model_output"); put("content", content(text)) }

    fun result(callId: String, text: String) = buildJsonObject {
        put("type", "function_result")
        put("name", TOOL)
        put("call_id", callId)
        put("result", content(text))
    }

    fun textOf(step: JsonObject): String = if (step.string("type") != "model_output") "" else
        (step["content"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.string("text") }.joinToString("")

    fun callsIn(steps: List<JsonObject>): List<Call> = steps.filter { it.string("type") == "function_call" }.map {
        Call(it.string("id").orEmpty(), if (it.string("name") == TOOL) (it["arguments"] as? JsonObject)?.string("goal")?.trim().orEmpty() else "")
    }
}

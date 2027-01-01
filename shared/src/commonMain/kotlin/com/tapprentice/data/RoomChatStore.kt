package com.tapprentice.data

import com.tapprentice.agent.SavedStep
import com.tapprentice.agent.nowMillis
import com.tapprentice.chat.Chat
import com.tapprentice.chat.ChatStore
import com.tapprentice.chat.Message
import com.tapprentice.chat.Role
import com.tapprentice.chat.RoutineCall
import com.tapprentice.chat.TaskState
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

class RoomChatStore(private val dao: ChatDao) : ChatStore {

    override fun chats() = dao.chats().map { rows -> rows.map { Chat(it.id, it.title, it.updatedAt) } }
    override fun messages(chatId: Long) = dao.messages(chatId).map { rows -> rows.map(::message) }
    override suspend fun history(chatId: Long) = dao.history(chatId).map(::message)
    override suspend fun createChat(title: String) = dao.insert(ChatRow(title = title, updatedAt = nowMillis()))
    override suspend fun add(message: Message): Long = dao.insert(row(message)).also { dao.touch(message.chatId, message.at) }
    override suspend fun update(message: Message) = dao.update(row(message))
    override suspend fun deleteChat(chatId: Long) = dao.delete(chatId)
    override suspend fun interruptRunning() = dao.changeTasks(TaskState.RUNNING.name, TaskState.INTERRUPTED.name)

    private fun message(r: MessageRow) = Message(
        r.id, r.chatId, Role.valueOf(r.role), r.text, r.at, r.modelSteps, r.callId, r.task?.let(TaskState::valueOf), r.result,
        r.steps.split('\n').filter { it.isNotEmpty() }, SavedStep.decode(r.recording), decodeCall(r.routine),
    )

    private fun encodeCall(c: RoutineCall?) = if (c == null) "" else buildJsonObject {
        put("id", c.routineId)
        putJsonObject("values") { c.values.forEach { (k, v) -> put(k, v) } }
    }.toString()

    private fun decodeCall(json: String) = if (json.isEmpty()) null else Json.parseToJsonElement(json).jsonObject.let { o ->
        RoutineCall(o.getValue("id").jsonPrimitive.long, o.getValue("values").jsonObject.mapValues { it.value.jsonPrimitive.content })
    }

    private fun row(m: Message) = MessageRow(
        m.id, m.chatId, m.role.name, m.text, m.at, m.modelSteps, m.callId, m.task?.name, m.result,
        m.steps.joinToString("\n") { it.replace('\n', ' ') }, if (m.recording.isEmpty()) "" else SavedStep.encode(m.recording), encodeCall(m.routine),
    )
}

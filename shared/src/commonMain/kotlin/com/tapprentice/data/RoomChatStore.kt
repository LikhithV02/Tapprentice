package com.tapprentice.data

import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.tapprentice.agent.SavedStep
import com.tapprentice.agent.nowMillis
import com.tapprentice.chat.Chat
import com.tapprentice.chat.ChatStore
import com.tapprentice.chat.Message
import com.tapprentice.chat.Role
import com.tapprentice.chat.TaskState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.map

class RoomChatStore(builder: RoomDatabase.Builder<ChatDatabase>) : ChatStore {
    private val dao = builder.setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build().dao()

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
        r.steps.split('\n').filter { it.isNotEmpty() }, SavedStep.decode(r.recording),
    )

    private fun row(m: Message) = MessageRow(
        m.id, m.chatId, m.role.name, m.text, m.at, m.modelSteps, m.callId, m.task?.name, m.result,
        m.steps.joinToString("\n") { it.replace('\n', ' ') }, if (m.recording.isEmpty()) "" else SavedStep.encode(m.recording),
    )
}

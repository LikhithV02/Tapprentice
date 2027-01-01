package com.tapprentice.chat

import com.tapprentice.agent.SavedStep
import com.tapprentice.offer.Offer
import com.tapprentice.routine.Routine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

data class Chat(val id: Long, val title: String, val updatedAt: Long)

enum class Role { USER, ASSISTANT, TASK }

enum class TaskState {
    /** Shown to the user, who has not decided yet. Nothing on the phone has been touched. */
    PROPOSED,
    RUNNING, DONE, FAILED,
    /** The agent stopped at something only the user may do, such as a payment. */
    HANDED_BACK,
    CANCELLED, STOPPED,
    /** The app closed while it ran. It never resumes by itself. */
    INTERRUPTED,
}

data class Message(
    val id: Long = 0,
    val chatId: Long,
    val role: Role,
    /** What was said, or for a task its goal. */
    val text: String,
    val at: Long,
    /** Gemini's own steps as JSON, which it needs back unchanged on the next turn. */
    val modelSteps: String = "",
    /** Ties a task to the tool call that proposed it. */
    val callId: String = "",
    val task: TaskState? = null,
    val result: String = "",
    val steps: List<String> = emptyList(),
    /** How a finished task was done, for repeating it. */
    val recording: List<SavedStep> = emptyList(),
    /** Set when the task is one of the user's routines. */
    val routine: RoutineCall? = null,
    /** Set when the task is something to prepare, on a phone that can't be controlled. */
    val offer: Offer? = null,
)

data class RoutineCall(val routineId: Long, val values: Map<String, String>)

interface ChatStore {
    fun chats(): Flow<List<Chat>>
    fun messages(chatId: Long): Flow<List<Message>>
    suspend fun history(chatId: Long): List<Message>
    suspend fun createChat(title: String): Long
    suspend fun add(message: Message): Long
    suspend fun update(message: Message)
    suspend fun deleteChat(chatId: Long)
    /** Call once when the app starts: nothing can still be running then. */
    suspend fun interruptRunning()
}

class TaskReport(
    val state: TaskState, val message: String, val steps: List<String>, val recording: List<SavedStep> = emptyList(),
    /** The routine with a better way, when a step had to be worked out. */
    val improved: Routine? = null,
)

/** Carries out tasks on the phone. */
interface PhoneAgent {
    /** False until the user has turned on screen access. */
    val ready: StateFlow<Boolean>
    /** Returns why the task can't start, or null when it has. Then [onEnd] is called exactly once, on the main thread. */
    fun run(goal: String, onEnd: (TaskReport) -> Unit): String?
    fun run(routine: Routine, values: Map<String, String>, onEnd: (TaskReport) -> Unit): String?
}

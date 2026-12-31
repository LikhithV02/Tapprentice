package com.tapprentice.control

import android.content.Context
import android.util.Log
import com.tapprentice.gemini.BrainStats
import com.tapprentice.agent.AgentMode
import com.tapprentice.agent.AgentOutcome
import com.tapprentice.agent.TaskContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * Per-task timings for comparing models and prompts. Holds counts and durations only: no task text,
 * screen content or messages. Lives in the no-backup folder so it never leaves the phone.
 */
class AgentRunLog(context: Context) {
    private val file = File(context.noBackupFilesDir, "screen_agent_runs.jsonl")

    fun record(task: TaskContext, mode: AgentMode, outcome: AgentOutcome?, error: String?, totalMillis: Long, gemini: BrainStats) {
        val line = buildJsonObject {
            put("at", System.currentTimeMillis())
            put("mode", mode.name.lowercase())
            put("outcome", when {
                error != null -> "error"
                outcome == null -> "interrupted"
                else -> outcome::class.simpleName.orEmpty().lowercase()
            })
            put("steps", task.steps)
            put("model_calls", task.modelCalls)
            put("model_ms", task.modelMillis)
            put("first_action_ms", task.firstActionMillis)
            put("total_ms", totalMillis)
            put("ineffective_actions", task.ineffectiveActions)
            gemini.let {
                put("decisions", it.decisions)
                put("decision_ms", it.decisionMillis)
                put("writes", it.writes)
                put("write_ms", it.writeMillis)
                put("thoughts", it.thoughts)
                put("thought_ms", it.thoughtMillis)
            }
        }.toString()
        Log.i("ScreenAgentRun", line)
        runCatching {
            if (file.length() > MAX_BYTES) file.delete()
            file.appendText(line + "\n")
        }.onFailure { Log.w("ScreenAgentRun", "Could not save run metrics", it) }
    }

    private companion object { const val MAX_BYTES = 512 * 1024L }
}

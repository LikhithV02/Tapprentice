package com.tapprentice.settings

import android.content.Context
import java.io.File

/**
 * The user's own Gemini key, and names they have corrected. Both sit in the no-backup folder,
 * which other apps can't read and which is never copied to a Google account or a new phone.
 */
class AgentSettings(context: Context) {
    private val file = File(context.noBackupFilesDir, "gemini_api_key")
    private val names = File(context.noBackupFilesDir, "learned_names")

    /** Names the user corrected, newest last, so they are heard right the next time. */
    var learned: List<String>
        get() = runCatching { names.readLines().filter { it.isNotBlank() } }.getOrDefault(emptyList())
        set(value) {
            if (value.isEmpty()) names.delete() else names.writeText(value.takeLast(MAX_NAMES).joinToString("\n"))
        }

    fun learn(corrected: List<String>) {
        if (corrected.isNotEmpty()) learned = (learned.filterNot { old -> corrected.any { it.equals(old, ignoreCase = true) } } + corrected)
    }

    private companion object { const val MAX_NAMES = 200 }

    var key: String?
        get() = runCatching { file.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
        set(value) {
            if (value.isNullOrBlank()) file.delete() else file.writeText(value.trim())
        }
}

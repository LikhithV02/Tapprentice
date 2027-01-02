package com.tapprentice.settings

import android.content.Context
import android.util.Log
import com.tapprentice.agent.AgentMode
import com.tapprentice.ui.theme.Look
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Where the floating button rests: at which edge, and how far down, from 0 to 1. */
data class ButtonPlace(val left: Boolean = false, val down: Float = 0.6f)

/**
 * The user's own Gemini key, encrypted, names they have corrected, and apps to stay out of. All sit in the no-backup
 * folder, which other apps can't read and which is never copied to a Google account or a new phone.
 */
class AgentSettings(context: Context) {
    private val file = File(context.noBackupFilesDir, "gemini_key.enc")
    /** Written by the first builds, unencrypted. */
    private val plain = File(context.noBackupFilesDir, "gemini_api_key")
    private val vault = KeyVault("gemini_key")
    private val names = File(context.noBackupFilesDir, "learned_names")

    private val closed = File(context.noBackupFilesDir, "restricted_apps")
    @Volatile private var closedNow: Set<String> = runCatching { closed.readLines().filter { it.isNotBlank() }.toSet() }.getOrDefault(emptySet())

    /** Packages the agent must stay out of. */
    val restricted: Set<String> get() = closedNow

    /** False when it could not be saved. Then nothing has changed. */
    fun restrict(packages: Set<String>): Boolean = try {
        // Written beside the old list first, so that a full disk can't leave half a list.
        val next = File(closed.path + ".new")
        next.writeText(packages.joinToString("\n"))
        check(next.renameTo(closed))
        closedNow = packages
        true
    } catch (e: Exception) {
        Log.w(TAG, "Could not save the restricted apps", e)
        false
    }

    private val lookFile = File(context.noBackupFilesDir, "look")
    private val _look = MutableStateFlow(runCatching { Look.valueOf(lookFile.readText().trim()) }.getOrDefault(Look.PHONE))
    /** Light, dark, or the same as the phone. */
    val look: StateFlow<Look> = _look.asStateFlow()

    fun choose(look: Look) {
        _look.value = look
        runCatching { lookFile.writeText(look.name) }.onFailure { Log.w(TAG, "Could not save the look", it) }
    }

    private val buttonFile = File(context.noBackupFilesDir, "floating_button")
    private val _button = MutableStateFlow(buttonFile.exists())
    /** Whether a button to start talking stays over every app. */
    val button: StateFlow<Boolean> = _button.asStateFlow()

    fun showButton(on: Boolean) {
        _button.value = on
        runCatching { if (on) buttonFile.writeText("on") else buttonFile.delete() }.onFailure { Log.w(TAG, "Could not save the floating button", it) }
    }

    private val placeFile = File(context.noBackupFilesDir, "floating_button_place")
    var buttonPlace: ButtonPlace
        get() = runCatching { placeFile.readText().trim().split(" ").let { ButtonPlace(it[0] == "left", it[1].toFloat().coerceIn(0f, 1f)) } }.getOrDefault(ButtonPlace())
        set(value) { runCatching { placeFile.writeText("${if (value.left) "left" else "right"} ${value.down}") } }

    private val modeFile = File(context.noBackupFilesDir, "voice_mode")
    private val _mode = MutableStateFlow(runCatching { AgentMode.valueOf(modeFile.readText().trim()) }.getOrDefault(AgentMode.ACT))
    /** What a voice session does with a request. */
    val mode: StateFlow<AgentMode> = _mode.asStateFlow()

    fun choose(mode: AgentMode) {
        _mode.value = mode
        runCatching { modeFile.writeText(mode.name) }.onFailure { Log.w(TAG, "Could not save the mode", it) }
    }

    /** Names the user corrected, newest last, so they are heard right the next time. */
    var learned: List<String>
        get() = runCatching { names.readLines().filter { it.isNotBlank() } }.getOrDefault(emptyList())
        set(value) {
            if (value.isEmpty()) names.delete() else names.writeText(value.takeLast(MAX_NAMES).joinToString("\n"))
        }

    fun learn(corrected: List<String>) {
        if (corrected.isNotEmpty()) learned = (learned.filterNot { old -> corrected.any { it.equals(old, ignoreCase = true) } } + corrected)
    }

    @Volatile private var known: String? = null

    /** Null when there is none, or when this phone can't unlock it and it has to be entered again. */
    val key: String?
        get() = known ?: read()?.also { known = it }

    private fun read(): String? = try {
        if (plain.exists()) plain.readText().trim().takeIf { it.isNotEmpty() }?.let(::saveKey)
        if (file.exists()) vault.unlock(file.readBytes()) else null
    } catch (e: Exception) {
        Log.w(TAG, "Could not unlock the Gemini key: ${e.javaClass.simpleName}")
        null
    }

    /** False when the phone could not encrypt it. It is never stored any other way. */
    fun saveKey(value: String): Boolean = try {
        file.writeBytes(vault.lock(value.trim()))
        known = value.trim()
        plain.delete()
        true
    } catch (e: Exception) {
        Log.w(TAG, "Could not encrypt the Gemini key: ${e.javaClass.simpleName}")
        false
    }

    fun forgetKey() {
        known = null
        file.delete()
        plain.delete()
    }

    private companion object {
        const val MAX_NAMES = 200
        const val TAG = "AgentSettings"
    }
}

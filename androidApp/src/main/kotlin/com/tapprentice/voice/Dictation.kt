package com.tapprentice.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.tapprentice.agent.InstalledApp
import com.tapprentice.chat.ui.Hearing
import com.tapprentice.chat.ui.VoiceButtons.Problem
import com.tapprentice.gemini.GeminiEars
import com.tapprentice.gemini.GeminiException
import com.tapprentice.gemini.SpeechContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One spoken message for chat. Unlike a session it needs no screen access, and the microphone closes after it. Used on the main thread. */
class Dictation(
    private val context: Context,
    private val scope: CoroutineScope,
    private val ears: GeminiEars,
    private val apps: () -> List<InstalledApp>,
    private val recent: suspend () -> List<String>,
    private val learned: () -> List<String>,
) {
    private val _hearing = MutableStateFlow(Hearing.OFF)
    val hearing: StateFlow<Hearing> = _hearing.asStateFlow()
    private val _problem = MutableStateFlow<Problem?>(null)
    val problem: StateFlow<Problem?> = _problem.asStateFlow()
    private val voice = VoiceListener(context.assets)
    private var job: Job? = null
    private var silence: Job? = null

    fun say(problem: Problem?) { _problem.value = problem }

    fun start(source: SpeechSource = MicrophoneSpeech(), onText: (String) -> Unit) {
        stop()
        _problem.value = null
        if (context.getSystemService(AudioManager::class.java).mode in CALLS) return say(Problem("The microphone stays off during calls."))
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return say(NO_MICROPHONE)
        _hearing.value = Hearing.LISTENING
        job = scope.launch {
            try {
                voice.listen(source, object : VoiceEvents {
                    override fun onSpeechStart() { scope.launch { silence?.cancel() } }
                    override fun onSpeechEnd() { scope.launch { if (_hearing.value == Hearing.LISTENING) _hearing.value = Hearing.WORKING } }
                    override fun onText(text: String) {
                        scope.launch {
                            // Only the first sentence counts. A second one may be under way when the first comes back.
                            if (_hearing.value == Hearing.OFF) return@launch
                            stop()
                            if (text.isBlank()) say(Problem("I didn't catch that. Try again.")) else onText(text)
                        }
                    }
                }, ::transcribe)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Listening failed", e)
                stop()
                say(Problem(e.message ?: "The microphone is not available."))
            }
        }
        silence = scope.launch { delay(NOTHING_SAID_MILLIS); stop() }
    }

    fun stop() {
        silence?.cancel()
        job?.cancel()
        job = null
        _hearing.value = Hearing.OFF
    }

    private suspend fun transcribe(samples: FloatArray): String? {
        val heard = try {
            withTimeoutOrNull(HEARING_MILLIS) { ears.hear(samples, SpeechContext(apps(), "", emptyList(), recent(), learned()), null) }
        } catch (e: GeminiException) {
            Log.w(TAG, "Gemini could not transcribe: ${e.message}")
            null
        }
        if (heard == null) scope.launch { stop(); say(Problem("I can't reach Gemini to understand speech. Check the internet connection.")) }
        return heard?.text
    }

    companion object {
        val NO_MICROPHONE = Problem("Voice needs the microphone.", inSettings = true)
        private const val TAG = "Dictation"
        private const val NOTHING_SAID_MILLIS = 8_000L
        private const val HEARING_MILLIS = 10_000L
        private val CALLS = setOf(AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION, AudioManager.MODE_RINGTONE)
    }
}

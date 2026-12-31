package com.tapprentice.voice

import android.content.res.AssetManager
import com.tapprentice.agent.SegmentEvent
import com.tapprentice.agent.UtteranceSegmenter
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

interface VoiceEvents {
    fun onSpeechStart()
    /** The user finished speaking and the words are being worked out. */
    fun onSpeechEnd()
    /** Empty when nothing intelligible was said. Not called when transcribing failed. */
    fun onText(text: String)
}

/**
 * Microphone to text. Finding where speech starts and ends happens on the phone, so silence is never
 * sent anywhere. Audio is never stored.
 */
class VoiceListener(private val assets: AssetManager) {

    /** Runs until its coroutine is cancelled. [transcribe] returns null when it could not reach the recogniser. */
    suspend fun listen(source: SpeechSource, events: VoiceEvents, transcribe: suspend (FloatArray) -> String?) {
        var vad: Vad? = null
        try {
            withContext(Dispatchers.Default) {
                val utterances = Channel<FloatArray>(Channel.UNLIMITED)
                // Recording must not wait for the network, or whatever is said meanwhile is lost.
                launch { for (samples in utterances) transcribe(samples)?.let(events::onText) }

                val detector = Vad(assets, vadConfig()).also { vad = it }
                source.open()
                val segmenter = UtteranceSegmenter()
                val pcm = ShortArray(FRAME)
                val speech = ArrayList<FloatArray>()
                while (true) {
                    ensureActive()
                    if (!source.read(pcm)) break
                    val samples = FloatArray(FRAME) { pcm[it] / 32768f }
                    detector.acceptWaveform(samples)
                    val speaking = detector.isSpeechDetected()
                    while (!detector.empty()) detector.pop()
                    for (event in segmenter.accept(samples, speaking)) when (event) {
                        SegmentEvent.Start -> { speech.clear(); events.onSpeechStart() }
                        is SegmentEvent.Audio -> speech += event.samples
                        SegmentEvent.End -> {
                            detector.reset()
                            events.onSpeechEnd()
                            utterances.send(join(speech))
                        }
                    }
                }
                utterances.close()
            }
        } finally {
            source.close()
            vad?.release()
        }
    }

    private fun join(frames: List<FloatArray>): FloatArray {
        val out = FloatArray(frames.sumOf { it.size })
        var at = 0
        frames.forEach { it.copyInto(out, at); at += it.size }
        return out
    }

    private fun vadConfig() = VadModelConfig(
        sileroVadModelConfig = SileroVadModelConfig(
            model = "silero-vad.onnx",
            threshold = 0.35f,
            minSilenceDuration = 0.1f,
            minSpeechDuration = 0.15f,
            windowSize = FRAME,
            maxSpeechDuration = 30f,
        ),
        sampleRate = RATE,
        numThreads = 1,
    )

    private companion object { const val FRAME = 512 }
}

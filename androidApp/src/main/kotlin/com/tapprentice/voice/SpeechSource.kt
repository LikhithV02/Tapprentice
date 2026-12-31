package com.tapprentice.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 16 kHz mono 16-bit audio. */
interface SpeechSource : AutoCloseable {
    fun open()
    /** Fills [into] and returns true, or returns false when there is no more audio. */
    fun read(into: ShortArray): Boolean
}

class MicrophoneSpeech : SpeechSource {
    private var recorder: AudioRecord? = null

    /** Requires RECORD_AUDIO. The session checks it before listening. */
    @SuppressLint("MissingPermission")
    override fun open() {
        val minBytes = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBytes, RATE * 2)
        )
        recorder = r
        check(r.state == AudioRecord.STATE_INITIALIZED) { "The microphone is not available." }
        r.startRecording()
    }

    override fun read(into: ShortArray): Boolean {
        val r = recorder ?: return false
        var filled = 0
        while (filled < into.size) {
            val n = r.read(into, filled, into.size - filled)
            check(n > 0) { "The microphone stopped working." }
            filled += n
        }
        return true
    }

    override fun close() {
        runCatching { recorder?.stop() }
        recorder?.release()
        recorder = null
    }
}

/** A WAV recording with half a second of silence before it and enough after it to end the sentence. */
class RecordedSpeech(private val wav: File) : SpeechSource {
    private lateinit var samples: ShortArray
    private var at = 0

    override fun open() {
        val bytes = wav.readBytes()
        val data = (12 until bytes.size - 8).first { String(bytes, it, 4, Charsets.US_ASCII) == "data" } + 8
        val pcm = ByteBuffer.wrap(bytes, data, bytes.size - data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        samples = ShortArray(pcm.remaining() + RATE * 5 / 2).also { pcm.get(it, RATE / 2, pcm.remaining()) }
    }

    override fun read(into: ShortArray): Boolean {
        if (at + into.size > samples.size) return false
        samples.copyInto(into, 0, at, at + into.size)
        at += into.size
        return true
    }

    override fun close() = Unit
}

internal const val RATE = 16_000

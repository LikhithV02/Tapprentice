package com.tapprentice.agent

sealed interface SegmentEvent {
    data object Start : SegmentEvent
    class Audio(val samples: FloatArray) : SegmentEvent
    data object End : SegmentEvent
}

/**
 * Cuts a microphone stream into utterances from per-frame speech flags. It replays the audio
 * from before the detector fired. Without it the first
 * syllable is lost. Frames are 32 ms.
 */
class UtteranceSegmenter(
    private val prerollFrames: Int = 20,
    private val endSilenceFrames: Int = 26,
    private val maxFrames: Int = 940,
) {
    private val preroll = ArrayDeque<FloatArray>()
    private var active = false
    private var silence = 0
    private var frames = 0

    fun accept(samples: FloatArray, speech: Boolean): List<SegmentEvent> {
        if (!active) {
            preroll.addLast(samples)
            while (preroll.size > prerollFrames + 1) preroll.removeFirst()
            if (!speech) return emptyList()
            active = true
            silence = 0
            frames = preroll.size
            val out = listOf(SegmentEvent.Start) + preroll.map { SegmentEvent.Audio(it) }
            preroll.clear()
            return out
        }
        frames++
        silence = if (speech) 0 else silence + 1
        val audio = SegmentEvent.Audio(samples)
        if (silence < endSilenceFrames && frames < maxFrames) return listOf(audio)
        active = false
        return listOf(audio, SegmentEvent.End)
    }
}

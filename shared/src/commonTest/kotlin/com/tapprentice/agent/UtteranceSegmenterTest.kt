package com.tapprentice.agent

import kotlin.test.Test
import kotlin.test.assertEquals

class UtteranceSegmenterTest {
    private fun run(speech: String, s: UtteranceSegmenter = UtteranceSegmenter(prerollFrames = 2, endSilenceFrames = 3, maxFrames = 8)): String =
        speech.withIndex().joinToString("") { (i, c) ->
            s.accept(floatArrayOf(i.toFloat()), c == '1').joinToString("") {
                when (it) {
                    SegmentEvent.Start -> "<"
                    SegmentEvent.End -> ">"
                    is SegmentEvent.Audio -> it.samples[0].toInt().toString()
                }
            }
        }

    @Test fun silenceProducesNothing() = assertEquals("", run("000000"))
    @Test fun audioBeforeTheDetectorFiredIsKept() = assertEquals("<23456 7>".replace(" ", ""), run("00001000"))
    @Test fun aShortPauseDoesNotSplitTheUtterance() = assertEquals("<0123456>", run("10010000"))
    @Test fun endlessSpeechIsCut() = assertEquals("<01234567>", run("11111111"))
}

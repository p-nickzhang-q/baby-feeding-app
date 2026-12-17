package com.xiaoya.journal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineSpeechTest {
    @Test fun extractsSpacelessTextFromVoskJson() {
        assertEquals("喂了六十毫升奶粉", voskText("{\"text\":\"喂 了 六十 毫升 奶粉\"}"))
        assertEquals("亲喂", voskText("{\"partial\":\"亲 喂\"}"))
        assertEquals("", voskText("{\"text\":\"\"}"))
        assertEquals("", voskText("{\"partial\":\"\"}"))
        assertEquals("", voskText("not json"))
    }

    @Test fun endpointerClosesAfterSilenceFollowingSpeech() {
        val endpointer = SpeechEndpointer(silenceMs = 1500, maxMs = 15000, noSpeechMs = 8000)
        endpointer.start(0)
        assertFalse(endpointer.feed(100f, 100))   // room noise
        assertFalse(endpointer.feed(120f, 250))
        assertFalse(endpointer.feed(2500f, 400))  // speech
        assertTrue(endpointer.heardVoice)
        assertFalse(endpointer.feed(2500f, 900))  // still talking
        assertFalse(endpointer.feed(120f, 1200))
        assertFalse(endpointer.feed(120f, 2300))  // 1.4s silence
        assertTrue(endpointer.feed(120f, 2450))   // 1.55s silence
    }

    @Test fun endpointerStopsWhenNobodySpeaksOrSpeechRunsTooLong() {
        val silent = SpeechEndpointer(silenceMs = 1500, maxMs = 15000, noSpeechMs = 8000)
        silent.start(0)
        assertFalse(silent.feed(100f, 1000))
        assertFalse(silent.feed(120f, 7900))
        assertTrue(silent.feed(120f, 8050))
        assertFalse(silent.heardVoice)

        val long = SpeechEndpointer(silenceMs = 1500, maxMs = 15000, noSpeechMs = 8000)
        long.start(0)
        var t = 100L
        while (t < 14900L) {
            assertFalse(long.feed(3000f, t))
            t += 500
        }
        assertTrue(long.feed(3000f, 15100))
    }
}

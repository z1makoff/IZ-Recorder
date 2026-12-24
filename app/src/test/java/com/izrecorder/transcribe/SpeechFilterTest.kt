package com.izrecorder.transcribe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechFilterTest {
    private fun tone(n: Int, amplitude: Float) = FloatArray(n) { if (it % 2 == 0) amplitude else -amplitude }

    @Test fun silenceIsDetectedByLoudestFrame() {
        assertTrue(SpeechFilter.isSilent(tone(16_000, 0.001f), 1_600))
        assertFalse(SpeechFilter.isSilent(tone(14_400, 0.001f) + tone(1_600, 0.05f), 1_600))
    }

    @Test fun cutsAtTheQuietestPlace() {
        val w = tone(4_800, 0.3f) + tone(1_600, 0.01f) + tone(3_200, 0.3f)
        assertEquals(5_600, SpeechFilter.quietestPoint(w, 1_600))
    }

    @Test fun dropsKnownHallucinationsAndNoiseMarks() {
        assertTrue(SpeechFilter.isHallucination("Продолжение следует..."))
        assertTrue(SpeechFilter.isNoise(" [Music] "))
        assertFalse(SpeechFilter.isHallucination("Встреча в пять"))
        assertFalse(SpeechFilter.isNoise("Пришли двое (Иван и Олег) вовремя"))
    }
}

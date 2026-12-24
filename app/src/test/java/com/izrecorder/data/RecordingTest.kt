package com.izrecorder.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingTest {
    private val r = Recording(
        id = "20260101_120000", section = Section.DICTAPHONE, audioFile = "20260101_120000.ogg", createdAt = 5,
        durationMs = 9_000, title = "Встреча с Артёмом", status = Status.TRANSCRIBING, progress = 0.5f, language = "ru",
        segments = listOf(Segment(0, 4_000, "Купить ёлку"), Segment(4_000, 9_000, "и позвонить маме")),
        transcribedUntilMs = 9_000,
    )

    @Test fun jsonRoundTrip() = assertEquals(r, Recording.fromJson(JSONObject(r.toJson().toString())))

    @Test fun searchLooksInTitleAndText() {
        assertTrue(r.matches(""))
        assertTrue(r.matches("  МАМЕ елку "))
        assertTrue(r.matches("артемом позвонить"))
        assertFalse(r.matches("маме папе"))
    }
}

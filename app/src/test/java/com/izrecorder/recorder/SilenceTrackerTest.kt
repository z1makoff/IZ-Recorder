package com.izrecorder.recorder

import com.izrecorder.recorder.SilenceTracker.Change
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SilenceTrackerTest {
    @Test
    fun workingMicrophoneIsNotReported() {
        val t = SilenceTracker(1_000)
        assertEquals(Change.NONE, t.onLevel(3, 3_000))
        assertTrue(t.heardSound)
        assertFalse(t.report())
        assertEquals(0L, t.totalMs(9_000))
    }

    @Test
    fun zeroLevelIsCountedFromTheStart() {
        val t = SilenceTracker(1_000)
        assertEquals(Change.LOST, t.onLevel(0, 3_000))
        assertTrue(t.report())
        assertFalse(t.report()) // предупреждаем один раз
        assertEquals(Change.NONE, t.onLevel(0, 5_000))
        assertEquals(Change.RESTORED, t.onLevel(20, 7_000))
        assertEquals(6_000L, t.totalMs(20_000))
    }

    @Test
    fun systemMuteInTheMiddle() {
        val t = SilenceTracker(0)
        t.onLevel(50, 2_000)
        assertEquals(Change.LOST, t.onPolicy(true, 10_000))
        assertTrue(t.blockedBySystem)
        assertEquals(Change.RESTORED, t.onPolicy(false, 15_000))
        assertEquals(5_000L, t.totalMs(30_000))
    }

    @Test
    fun soundIsBackOnlyWhenBothReasonsAreGone() {
        val t = SilenceTracker(0)
        assertEquals(Change.LOST, t.onPolicy(true, 0))
        assertEquals(Change.NONE, t.onLevel(0, 2_000))
        assertEquals(Change.NONE, t.onPolicy(false, 4_000))
        assertEquals(Change.RESTORED, t.onLevel(10, 6_000))
        assertEquals(6_000L, t.totalMs(6_000))
    }
}

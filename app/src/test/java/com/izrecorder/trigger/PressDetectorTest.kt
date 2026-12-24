package com.izrecorder.trigger

import com.izrecorder.trigger.PressDetector.Result.TRIGGERED
import org.junit.Assert.assertEquals
import org.junit.Test

class PressDetectorTest {
    /** Нажатия вида "+-+-" с шагом [step] мс; возвращает номера нажатий, на которых сработал сигнал. */
    private fun triggers(keys: String, mode: TriggerMode, step: Long = 200, count: Int = 5): List<Int> {
        val d = PressDetector()
        return keys.indices.filter { i -> d.press(keys[i] == '+', 1_000 + i * step, mode, count, gapMs = 600) == TRIGGERED }
    }

    @Test fun alternatingPressesTriggerFromEitherKey() {
        assertEquals(listOf(3), triggers("+-+-", TriggerMode.ALTERNATE))
        assertEquals(listOf(3), triggers("-+-+", TriggerMode.ALTERNATE))
    }

    @Test fun ordinaryVolumeChangeDoesNotTrigger() {
        assertEquals(emptyList<Int>(), triggers("----------", TriggerMode.ALTERNATE))
        assertEquals(emptyList<Int>(), triggers("+++++--+++", TriggerMode.ALTERNATE))
    }

    @Test fun patternIsRecognisedRightAfterVolumeChange() =
        assertEquals(listOf(5), triggers("--" + "-+-+", TriggerMode.ALTERNATE))

    @Test fun slowPressesDoNotTrigger() {
        assertEquals(emptyList<Int>(), triggers("+-+-+-", TriggerMode.ALTERNATE, step = 700))
        assertEquals(emptyList<Int>(), triggers("++++++++", TriggerMode.COUNT, step = 700))
    }

    @Test fun countModeAcceptsAnyKeys() = assertEquals(listOf(4, 9), triggers("++-+-+++++", TriggerMode.COUNT))
}

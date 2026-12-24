package com.izrecorder.trigger

/** Как запускать запись кнопками громкости. */
enum class TriggerMode {
    /** «Вверх-вниз-вверх-вниз» или наоборот: при обычной регулировке громкости такого не бывает. */
    ALTERNATE,

    /** N быстрых нажатий любых кнопок. */
    COUNT,
}

/** Распознаёт условный сигнал в последовательности нажатий кнопок громкости. */
class PressDetector {
    enum class Result { STARTED, CONTINUED, TRIGGERED }

    companion object {
        const val ALTERNATE_PRESSES = 4
    }

    private var count = 0
    private var lastPress = 0L
    private var lastUp = false

    /**
     * Одно нажатие. [now] — монотонное время в мс.
     * [Result.STARTED] — нажатие начало новую последовательность, [Result.TRIGGERED] — сигнал распознан.
     */
    fun press(up: Boolean, now: Long, mode: TriggerMode, pressCount: Int, gapMs: Int): Result {
        val broken = count == 0 || now - lastPress > gapMs || (mode == TriggerMode.ALTERNATE && up == lastUp)
        count = if (broken) 1 else count + 1
        lastPress = now
        lastUp = up
        val needed = if (mode == TriggerMode.ALTERNATE) ALTERNATE_PRESSES else pressCount
        if (count >= needed) {
            count = 0
            return Result.TRIGGERED
        }
        return if (broken) Result.STARTED else Result.CONTINUED
    }
}

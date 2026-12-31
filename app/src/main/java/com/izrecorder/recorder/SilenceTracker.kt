package com.izrecorder.recorder

/**
 * Считает, сколько времени в запись идёт тишина вместо звука. Причин две: Android сам сообщил,
 * что отключил микрофон ([onPolicy]), или уровень звука с самого старта ровно нулевой ([onLevel]).
 * Время во всех методах монотонное, в мс.
 */
class SilenceTracker(private val startedAt: Long) {
    enum class Change { NONE, LOST, RESTORED }

    private var silencedByPolicy = false
    private var since: Long? = null
    private var closedMs = 0L

    /** Звука нет с самого старта, хотя Android об отключении микрофона мог и не сообщить. */
    var noSignal = false
        private set

    /** Хотя бы раз был ненулевой уровень: микрофон живой, дальше достаточно сообщений системы. */
    var heardSound = false
        private set

    /** Пользователя уже предупредили о текущем пропуске. */
    var reported = false
        private set

    val blockedBySystem: Boolean get() = silencedByPolicy

    fun onPolicy(silenced: Boolean, now: Long): Change {
        silencedByPolicy = silenced
        return refresh(now, now)
    }

    /** [amplitude] — максимум с прошлой проверки. У работающего микрофона он не бывает ровно нулём. */
    fun onLevel(amplitude: Int, now: Long): Change {
        if (amplitude > 0) heardSound = true
        noSignal = !heardSound
        return refresh(now, startedAt)
    }

    /** @return true, если тишина ещё продолжается и о ней пора предупредить. */
    fun report(): Boolean {
        if (since == null || reported) return false
        reported = true
        return true
    }

    fun totalMs(now: Long): Long = closedMs + (since?.let { now - it } ?: 0)

    private fun refresh(now: Long, silentFrom: Long): Change {
        val silent = silencedByPolicy || noSignal
        val from = since
        if (silent && from == null) {
            since = silentFrom
            return Change.LOST
        }
        if (!silent && from != null) {
            closedMs += now - from
            since = null
            return Change.RESTORED
        }
        return Change.NONE
    }

    /** После сообщения о возвращении звука следующий пропуск снова потребует предупреждения. */
    fun clearReported() {
        reported = false
    }
}

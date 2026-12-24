package com.izrecorder.transcribe

/** Отсеивает тишину и типичные «выдумки» whisper, выбирает место разреза между кусками. */
object SpeechFilter {
    /** Самое тихое место в [window] — середина самого тихого отрезка длиной [frame] сэмплов. */
    fun quietestPoint(window: FloatArray, frame: Int): Int {
        var best = window.size
        var bestEnergy = Double.MAX_VALUE
        var i = 0
        while (i + frame <= window.size) {
            var e = 0.0
            for (j in i until i + frame) e += window[j] * window[j]
            if (e < bestEnergy) {
                bestEnergy = e
                best = i + frame / 2
            }
            i += frame
        }
        return best
    }

    /** Почти тишина: самые громкие отрезки длиной [frame] сэмплов тише примерно −45 дБ. */
    fun isSilent(samples: FloatArray, frame: Int): Boolean {
        var maxRms = 0.0
        var i = 0
        while (i + frame <= samples.size) {
            var e = 0.0
            for (j in i until i + frame) e += samples[j] * samples[j]
            maxRms = maxOf(maxRms, Math.sqrt(e / frame))
            i += frame
        }
        return maxRms < 0.0056
    }

    /** Типичные фразы, которые whisper выдумывает на шуме и тишине. */
    private val hallucinations = listOf(
        "продолжение следует", "субтитры", "редактор субтитров", "спасибо за просмотр",
        "thanks for watching", "thank you for watching", "subtitles by", "please subscribe",
    )

    fun isHallucination(text: String): Boolean {
        val t = text.lowercase().trim(' ', '.', '!', '…')
        return hallucinations.any { t.startsWith(it) }
    }

    /** Отбрасываем служебные пометки whisper вроде «[Music]» или «(шум)». */
    fun isNoise(text: String): Boolean {
        val t = text.trim()
        return (t.startsWith("[") && t.endsWith("]")) || (t.startsWith("(") && t.endsWith(")"))
    }
}

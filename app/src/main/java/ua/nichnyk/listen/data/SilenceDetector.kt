package ua.nichnyk.listen.data

/**
 * Пошук місць, де довгий файл можна розрізати на глави: достатньо довгих пауз
 * у мовленні. Працює з обвідною гучності (dB на вікно), тож повзунки параметрів
 * перераховують результат миттєво, без повторного декодування.
 */
object SilenceDetector {

    /** Довжина вікна обвідної; узгоджена з `PcmEnvelopeReader`. */
    const val WINDOW_MS = 50

    const val DEFAULT_MIN_PAUSE_MS = 2_000L
    const val DEFAULT_MIN_CHAPTER_MS = 5L * 60_000L
    const val MAX_CHAPTERS = 500

    /** Вікна тихіші за це вважаємо цифровою тишею й не враховуємо в рівні шуму. */
    private const val DIGITAL_SILENCE_DB = -90f

    /** Короткий викид усередині паузи (кашель, клацання) не розриває її. */
    private const val BRIDGE_WINDOWS = 3

    private const val NOISE_MARGIN_DB = 8f
    private const val BELOW_MEDIAN_DB = 12f
    private const val MAX_LEAD_MS = 500L

    /**
     * Точки розрізу в мс від початку обвідної (відсортовані).
     *
     * @param envelopeDb рівень кожного вікна [WINDOW_MS] у dB (0 — повна шкала, менше — тихіше)
     * @param minPauseMs найкоротша пауза, що вважається межею глави
     * @param minChapterMs найкоротша глава; пауза, що дає коротшу, відкидається
     */
    fun findCuts(
        envelopeDb: FloatArray,
        minPauseMs: Long = DEFAULT_MIN_PAUSE_MS,
        minChapterMs: Long = DEFAULT_MIN_CHAPTER_MS,
    ): List<Long> {
        if (envelopeDb.isEmpty()) return emptyList()
        val totalMs = envelopeDb.size.toLong() * WINDOW_MS
        val threshold = threshold(envelopeDb) ?: return emptyList()

        val minWindows = (minPauseMs / WINDOW_MS).toInt().coerceAtLeast(1)
        val pauses = silentRuns(envelopeDb, threshold).filter { it.length >= minWindows }
        if (pauses.isEmpty()) return emptyList()

        val accepted = mutableListOf<Long>()
        for (pause in pauses.sortedByDescending { it.length }) {
            if (accepted.size >= MAX_CHAPTERS - 1) break
            val pauseMs = pause.length.toLong() * WINDOW_MS
            val endMs = (pause.start + pause.length).toLong() * WINDOW_MS
            val cut = (endMs - minOf(MAX_LEAD_MS, pauseMs / 2)).coerceIn(0L, totalMs)
            if (cut < minChapterMs || totalMs - cut < minChapterMs) continue
            if (accepted.any { kotlin.math.abs(it - cut) < minChapterMs }) continue
            accepted.add(cut)
        }
        return accepted.sorted()
    }

    /** Поріг тиші в dB; null, якщо запис безгучний або майже без перепаду рівнів. */
    internal fun threshold(envelopeDb: FloatArray): Float? {
        val audible = envelopeDb.filter { it > DIGITAL_SILENCE_DB }.sorted()
        if (audible.size < 20) return null
        val noise = audible[(audible.size * 0.02f).toInt().coerceIn(0, audible.size - 1)]
        val median = audible[audible.size / 2]
        // Мовлення має бути помітно гучнішим за тло, інакше «паузи» — вигадка.
        if (median - noise < 10f) return null
        return minOf(noise + NOISE_MARGIN_DB, median - BELOW_MEDIAN_DB)
    }

    internal data class Run(val start: Int, val length: Int)

    /** Відрізки вікон тихіше за [threshold]; викиди до [BRIDGE_WINDOWS] вікон усередині не розривають. */
    internal fun silentRuns(envelopeDb: FloatArray, threshold: Float): List<Run> {
        val runs = mutableListOf<Run>()
        var i = 0
        val n = envelopeDb.size
        while (i < n) {
            if (envelopeDb[i] >= threshold) { i++; continue }
            val start = i
            var lastQuiet = i
            var j = i + 1
            while (j < n) {
                if (envelopeDb[j] < threshold) {
                    lastQuiet = j
                } else if (j - lastQuiet > BRIDGE_WINDOWS) {
                    break
                }
                j++
            }
            runs.add(Run(start, lastQuiet - start + 1))
            i = lastQuiet + 1
        }
        return runs
    }
}

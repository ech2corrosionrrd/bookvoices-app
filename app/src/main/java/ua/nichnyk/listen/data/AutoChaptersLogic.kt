package ua.nichnyk.listen.data

/** Параметри пошуку пауз, що вибирає слухач. */
data class AutoChaptersParams(
    val minPauseMs: Long = SilenceDetector.DEFAULT_MIN_PAUSE_MS,
    val minChapterMs: Long = SilenceDetector.DEFAULT_MIN_CHAPTER_MS,
)

/** Підсумок для попереднього перегляду: скільки вийде глав і які вони за довжиною. */
data class AutoChaptersSummary(
    val count: Int,
    val minMs: Long,
    val avgMs: Long,
    val maxMs: Long,
) {
    /** true, якщо розрізів немає: нічого застосовувати. */
    val isEmpty: Boolean get() = count <= 0
}

/** Чиста частина автоглав: розрізи з обвідних і підсумок. Перераховується миттєво при зміні параметрів. */
object AutoChaptersLogic {

    val PAUSE_OPTIONS_MS = listOf(1_000L, 1_500L, 2_000L, 3_000L, 5_000L)
    val CHAPTER_OPTIONS_MS = listOf(1, 3, 5, 10, 20).map { it * 60_000L }

    /** Розрізи по главах: id глави → точки в мс від початку глави (без глав, де розрізів немає). */
    fun cuts(envelopes: Map<String, FloatArray>, params: AutoChaptersParams): Map<String, List<Long>> =
        envelopes.mapValues { (_, env) ->
            SilenceDetector.findCuts(env, params.minPauseMs, params.minChapterMs)
        }.filterValues { it.isNotEmpty() }

    /** Підсумок розбиття; null, якщо розрізів немає. */
    fun summarize(chapters: List<ChapterEntity>, cuts: Map<String, List<Long>>): AutoChaptersSummary? {
        if (cuts.isEmpty()) return null
        var n = 0
        val parts = ChapterRestructure.split(chapters, cuts, { "p${n++}" }) { "" }
        if (parts.size <= chapters.size) return null
        val lengths = parts.map { it.durationMs }
        return AutoChaptersSummary(
            count = parts.size,
            minMs = lengths.min(),
            avgMs = lengths.sum() / lengths.size,
            maxMs = lengths.max(),
        )
    }

    /** Діапазон файла, який треба декодувати для глави: від `startMs` до `endMs` (0 — тривалість глави). */
    fun rangeOf(chapter: ChapterEntity): Pair<Long, Long> {
        val start = chapter.startMs.coerceAtLeast(0L)
        val end = if (chapter.endMs > start) chapter.endMs else if (start > 0L) start + chapter.durationMs else 0L
        return start to end
    }
}

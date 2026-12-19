package ua.nichnyk.listen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.nichnyk.listen.data.AutoChaptersLogic
import ua.nichnyk.listen.data.AutoChaptersParams
import ua.nichnyk.listen.data.ChapterEntity
import ua.nichnyk.listen.data.SilenceDetector

class AutoChaptersLogicTest {

    private val w = SilenceDetector.WINDOW_MS
    private val min = 60_000L

    private fun speech(totalMs: Long, pauses: List<Pair<Long, Long>>): FloatArray {
        val a = FloatArray((totalMs / w).toInt()) { i -> if (i % 20 == 19) -60f else -20f + (i % 7) * 0.4f }
        for ((s, l) in pauses) for (i in (s / w).toInt() until ((s + l) / w).toInt()) a[i] = -60f
        return a
    }

    private val chapter = ChapterEntity("c0", "b", 0, "Файл", "file:///a.mp3", 30 * min)

    @Test
    fun paramsChangeResultWithoutReanalysis() {
        val env = mapOf("c0" to speech(30 * min, listOf(10 * min to 3_000L, 20 * min to 1_500L)))
        val strict = AutoChaptersLogic.cuts(env, AutoChaptersParams(minPauseMs = 3_000))
        val loose = AutoChaptersLogic.cuts(env, AutoChaptersParams(minPauseMs = 1_000))
        assertEquals(1, strict.getValue("c0").size)
        assertEquals(2, loose.getValue("c0").size)
    }

    @Test
    fun summaryDescribesResultingChapters() {
        val cuts = mapOf("c0" to listOf(10 * min, 20 * min))
        val s = AutoChaptersLogic.summarize(listOf(chapter), cuts)!!
        assertEquals(3, s.count)
        assertEquals(10 * min, s.minMs)
        assertEquals(10 * min, s.avgMs)
        assertEquals(10 * min, s.maxMs)
    }

    @Test
    fun noCutsGiveNoSummary() {
        assertNull(AutoChaptersLogic.summarize(listOf(chapter), emptyMap()))
        assertTrue(AutoChaptersLogic.cuts(mapOf("c0" to FloatArray(0)), AutoChaptersParams()).isEmpty())
    }

    @Test
    fun rangeOfChapterInsideFileAndWholeFile() {
        assertEquals(0L to 0L, AutoChaptersLogic.rangeOf(chapter))
        val inner = chapter.copy(startMs = 100_000L, endMs = 400_000L)
        assertEquals(100_000L to 400_000L, AutoChaptersLogic.rangeOf(inner))
        val openEnd = chapter.copy(startMs = 100_000L, endMs = 0L, durationMs = 50_000L)
        assertEquals(100_000L to 150_000L, AutoChaptersLogic.rangeOf(openEnd))
    }
}

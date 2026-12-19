package ua.nichnyk.listen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.nichnyk.listen.data.SilenceDetector

class SilenceDetectorTest {

    private val w = SilenceDetector.WINDOW_MS

    /** Мовлення -20 dB зі шумом -60 dB; паузи задано як (початок мс, довжина мс). */
    private fun speech(totalMs: Long, pauses: List<Pair<Long, Long>>, quiet: Float = -60f): FloatArray {
        // кожне 20-те вікно — короткий провал між словами
        val a = FloatArray((totalMs / w).toInt()) { i -> if (i % 20 == 19) quiet else -20f + (i % 7) * 0.4f }
        for ((s, l) in pauses) {
            for (i in (s / w).toInt() until ((s + l) / w).toInt()) a[i] = quiet
        }
        return a
    }

    private val min = 60_000L

    @Test
    fun emptyAndFlatGiveNoCuts() {
        assertTrue(SilenceDetector.findCuts(FloatArray(0)).isEmpty())
        assertTrue(SilenceDetector.findCuts(FloatArray(10_000) { -30f }).isEmpty())
        assertTrue(SilenceDetector.findCuts(FloatArray(10_000) { -120f }).isEmpty())
    }

    @Test
    fun findsLongPausesAndCutsJustBeforeSpeechResumes() {
        val env = speech(30 * min, listOf(10 * min to 3_000L, 20 * min to 4_000L))
        val cuts = SilenceDetector.findCuts(env, minPauseMs = 2_000, minChapterMs = 5 * min)
        assertEquals(2, cuts.size)
        // кінець паузи мінус 500 мс
        assertEquals(10 * min + 3_000 - 500, cuts[0])
        assertEquals(20 * min + 4_000 - 500, cuts[1])
    }

    @Test
    fun ignoresPausesShorterThanMinimum() {
        val env = speech(30 * min, listOf(10 * min to 1_000L))
        assertTrue(SilenceDetector.findCuts(env, minPauseMs = 2_000, minChapterMs = 5 * min).isEmpty())
    }

    @Test
    fun shortBurstInsidePauseDoesNotSplitIt() {
        val env = speech(30 * min, listOf(10 * min to 3_000L))
        // кашель 100 мс посередині паузи
        val mid = ((10 * min + 1_500) / w).toInt()
        env[mid] = -20f
        env[mid + 1] = -20f
        assertEquals(1, SilenceDetector.findCuts(env, 2_000, 5 * min).size)
    }

    @Test
    fun dropsCutsThatMakeTooShortChapters() {
        // дві паузи за хвилину одна від одної — лишається довша
        val env = speech(30 * min, listOf(10 * min to 3_000L, 11 * min to 5_000L))
        val cuts = SilenceDetector.findCuts(env, 2_000, 5 * min)
        assertEquals(listOf(11 * min + 5_000 - 500), cuts)
    }

    @Test
    fun noCutNearTheEdges() {
        val env = speech(30 * min, listOf(1 * min to 4_000L, 29 * min to 4_000L))
        assertTrue(SilenceDetector.findCuts(env, 2_000, 5 * min).isEmpty())
    }

    @Test
    fun leadIsHalfOfShortPause() {
        val env = speech(30 * min, listOf(10 * min to 2_000L))
        val cut = SilenceDetector.findCuts(env, 2_000, 5 * min).single()
        // пауза 2 с: відступ min(500, 1000) = 500
        assertEquals(10 * min + 2_000 - 500, cut)
    }

    @Test
    fun noisyRecordingUsesRelativeThreshold() {
        // тло -40 dB (шумна кімната), мовлення -15..-12 dB
        val a = FloatArray((30 * min / w).toInt()) { i -> if (i % 20 == 19) -40f else -15f + (i % 4) }
        for (i in (10 * min / w).toInt() until ((10 * min + 3_000) / w).toInt()) a[i] = -40f
        assertEquals(1, SilenceDetector.findCuts(a, 2_000, 5 * min).size)
    }

    @Test
    fun capsNumberOfChapters() {
        val total = 2_000 * min
        val pauses = (1..1_500).map { (it * min * 1) to 3_000L }
        val env = speech(total, pauses)
        assertTrue(SilenceDetector.findCuts(env, 2_000, 1 * min).size <= SilenceDetector.MAX_CHAPTERS - 1)
    }
}

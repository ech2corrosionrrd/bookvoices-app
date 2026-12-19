package ua.nichnyk.listen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.nichnyk.listen.data.ChapterEntity
import ua.nichnyk.listen.data.ChapterRestructure

class ChapterRestructureTest {

    private fun ch(index: Int, durationMs: Long) =
        ChapterEntity("c$index", "b", index, "Розділ ${index + 1}", "file://x", durationMs)

    private val single = listOf(ch(0, 3_600_000L))
    private val split = listOf(ch(0, 1_000_000L), ch(1, 1_500_000L), ch(2, 1_100_000L))

    @Test
    fun sameStructureNeedsSameCountAndDurations() {
        assertTrue(ChapterRestructure.sameStructure(split, split.map { it.copy(id = "z${it.index}") }))
        assertFalse(ChapterRestructure.sameStructure(single, split))
        assertFalse(ChapterRestructure.sameStructure(split, split.dropLast(1)))
        assertFalse(ChapterRestructure.sameStructure(split, split.map { it.copy(durationMs = it.durationMs + 1) }))
    }

    @Test
    fun absoluteIgnoresSplit() {
        assertEquals(2_300_000L, ChapterRestructure.absoluteMs(split, 1, 1_300_000L))
        assertEquals(2_300_000L, ChapterRestructure.absoluteMs(single, 0, 2_300_000L))
    }

    @Test
    fun remapsFromOneChapterToSplit() {
        assertEquals(1 to 1_300_000L, ChapterRestructure.remap(single, split, 0, 2_300_000L))
    }

    @Test
    fun remapsFromSplitToOneChapter() {
        assertEquals(0 to 2_300_000L, ChapterRestructure.remap(split, single, 1, 1_300_000L))
    }

    @Test
    fun boundaryGoesToNextChapterStart() {
        assertEquals(1 to 0L, ChapterRestructure.remap(single, split, 0, 1_000_000L))
    }

    @Test
    fun pastEndClampsToEndOfLastChapter() {
        assertEquals(2 to 1_100_000L, ChapterRestructure.remap(single, split, 0, 9_999_999L))
    }

    @Test
    fun sameStructureIsUntouched() {
        assertEquals(1 to 42L, ChapterRestructure.remap(split, split, 1, 42L))
    }

    @Test
    fun emptyListsAreUntouched() {
        assertEquals(3 to 7L, ChapterRestructure.remap(emptyList(), split, 3, 7L))
        assertEquals(3 to 7L, ChapterRestructure.remap(split, emptyList(), 3, 7L))
    }

    private fun counter(): () -> String { var n = 0; return { "n${n++}" } }

    @Test
    fun splitsOneChapterIntoClippedParts() {
        val one = listOf(ch(0, 3_600_000L).copy(endMs = 3_650_000L))
        val out = ChapterRestructure.split(one, mapOf("c0" to listOf(1_000_000L, 2_500_000L)), counter()) { "Розділ $it" }
        assertEquals(3, out.size)
        assertEquals(listOf(0, 1, 2), out.map { it.index })
        assertEquals(listOf(0L, 1_000_000L, 2_500_000L), out.map { it.startMs })
        assertEquals(listOf(1_000_000L, 2_500_000L, 3_650_000L), out.map { it.endMs })
        assertEquals(3_600_000L, out.sumOf { it.durationMs })
        assertEquals(listOf("Розділ 1", "Розділ 2", "Розділ 3"), out.map { it.title })
        assertEquals(listOf("n0", "n1", "n2"), out.map { it.id })
    }

    @Test
    fun lastPartKeepsOpenEnd() {
        val out = ChapterRestructure.split(single, mapOf("c0" to listOf(1_000L)), counter()) { "Р$it" }
        assertEquals(0L, out.last().endMs)
    }

    @Test
    fun splitRespectsFileOffsetOfChapter() {
        val inner = listOf(ch(0, 100_000L).copy(startMs = 500_000L, endMs = 600_000L))
        val out = ChapterRestructure.split(inner, mapOf("c0" to listOf(40_000L)), counter()) { "Р$it" }
        assertEquals(listOf(500_000L, 540_000L), out.map { it.startMs })
        assertEquals(listOf(540_000L, 600_000L), out.map { it.endMs })
    }

    @Test
    fun untouchedChaptersKeepIdAndTitleAndAreRenumbered() {
        val out = ChapterRestructure.split(split, mapOf("c1" to listOf(700_000L)), counter()) { "Р$it" }
        assertEquals(4, out.size)
        assertEquals("c0", out[0].id)
        assertEquals("c2", out[3].id)
        assertEquals(listOf(0, 1, 2, 3), out.map { it.index })
        assertEquals("Розділ 1", out[0].title)
    }

    @Test
    fun invalidCutsAreIgnored() {
        val out = ChapterRestructure.split(single, mapOf("c0" to listOf(0L, 3_600_000L, 9_000_000L, -5L)), counter()) { "Р$it" }
        assertEquals(single, out)
    }

    @Test
    fun bookmarkFollowsAbsoluteTime() {
        val parts = ChapterRestructure.split(single, mapOf("c0" to listOf(1_000_000L, 2_500_000L)), counter()) { "Р$it" }
        assertEquals("n1" to 300_000L, ChapterRestructure.remapBookmark(single, parts, "c0", 1_300_000L))
        val back = ChapterRestructure.remapBookmark(parts, single, "n2", 100_000L)
        assertEquals("c0" to 2_600_000L, back)
    }

    @Test
    fun bookmarkUnknownChapterIsUntouched() {
        assertEquals("zzz" to 9L, ChapterRestructure.remapBookmark(single, split, "zzz", 9L))
    }
}

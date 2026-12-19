package ua.nichnyk.listen

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.nichnyk.listen.data.Mp4ChapterParser

class QuickTimeChaptersTest {

    private fun i32(n: Long) = byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
    private fun box(type: String, vararg parts: ByteArray): ByteArray {
        val body = parts.fold(ByteArray(0)) { a, b -> a + b }
        return i32(8L + body.size) + type.toByteArray(Charsets.US_ASCII) + body
    }

    private fun sample(title: ByteArray) = byteArrayOf((title.size shr 8).toByte(), title.size.toByte()) + title

    private fun chpl(vararg marks: Pair<Long, String>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(1, 0, 0, 0, 0))
        out.write(byteArrayOf(0, 0, marks.size.toByte()))
        marks.forEach { (ms, name) ->
            val t = name.toByteArray()
            out.write(i32(0) + i32(ms * 10_000L)) // 64-bit, 100 ns units
            out.write(t.size)
            out.write(t)
        }
        return box("udta", box("chpl", out.toByteArray()))
    }

    /** moov + mdat file with an audio track pointing at a text chapter track. */
    private fun m4b(titles: List<ByteArray>, starts: List<Long>, extraUdta: ByteArray = ByteArray(0), chunked: Boolean = false, stscBody: ByteArray? = null): ByteArray {
        val ftyp = box("ftyp", "M4B ".toByteArray(), i32(0))
        val samples = titles.map(::sample)
        fun moov(mdatDataStart: Long): ByteArray {
            val offsets = ArrayList<Long>()
            var p = mdatDataStart
            val perChunk = if (chunked) 2 else 1
            samples.forEachIndexed { i, s -> if (i % perChunk == 0) offsets += p; p += s.size }
            val audio = box("trak", box("tkhd", ByteArray(12) + i32(1) + ByteArray(60)), box("tref", box("chap", i32(2))))
            val stts = box("stts", i32(0), i32(starts.size.toLong()), *starts.indices.map { i ->
                val d = if (i + 1 < starts.size) starts[i + 1] - starts[i] else 1000L
                i32(1) + i32(d)
            }.toTypedArray())
            val stsz = box("stsz", i32(0), i32(0), i32(samples.size.toLong()), *samples.map { i32(it.size.toLong()) }.toTypedArray())
            val stsc = box("stsc", stscBody ?: (i32(0) + i32(1) + i32(1) + i32(perChunk.toLong()) + i32(1)))
            val stco = box("stco", i32(0), i32(offsets.size.toLong()), *offsets.map { i32(it) }.toTypedArray())
            val text = box(
                "trak",
                box("tkhd", ByteArray(12) + i32(2) + ByteArray(60)),
                box("mdia",
                    box("mdhd", ByteArray(12) + i32(1000) + ByteArray(8)),
                    box("hdlr", ByteArray(8) + "text".toByteArray() + ByteArray(13)),
                    box("minf", box("stbl", stts, stsz, stsc, stco))),
            )
            return box("moov", audio, text, extraUdta)
        }
        val moovLen = moov(0).size
        val mdatStart = (ftyp.size + moovLen + 8).toLong()
        return ftyp + moov(mdatStart) + box("mdat", *samples.toTypedArray())
    }

    private fun parse(bytes: ByteArray): List<Pair<String, Long>> {
        val f = File.createTempFile("qtchap", ".m4b")
        try {
            f.writeBytes(bytes)
            RandomAccessFile(f, "r").use { raf ->
                return Mp4ChapterParser.parse(raf.channel, bytes.size.toLong(), 0L) { "#$it" }
                    .map { it.title to it.startMs }
            }
        } finally { f.delete() }
    }

    private val titles = listOf("Вступ", "Розділ 1", "Chapter 2").map { it.toByteArray() }
    private val starts = listOf(0L, 60_000L, 180_000L)

    @Test
    fun readsQuickTimeTextTrackChapters() {
        assertEquals(
            listOf("Вступ" to 0L, "Розділ 1" to 60_000L, "Chapter 2" to 180_000L),
            parse(m4b(titles, starts)),
        )
    }

    @Test
    fun samplesSharingOneChunkAreLocatedBySizes() {
        assertEquals(3, parse(m4b(titles, starts, chunked = true)).size)
        assertEquals("Chapter 2", parse(m4b(titles, starts, chunked = true)).last().first)
    }

    @Test
    fun utf16TitleWithBomIsDecoded() {
        val utf16 = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "Глава".toByteArray(Charsets.UTF_16BE)
        val r = parse(m4b(listOf(utf16, "B".toByteArray()), listOf(0L, 5_000L)))
        assertEquals("Глава", r.first().first)
    }

    @Test
    fun emptyTitleGetsFallbackByNumber() {
        val r = parse(m4b(listOf(ByteArray(0), "B".toByteArray()), listOf(0L, 5_000L)))
        assertEquals(listOf("#1", "B"), r.map { it.first })
    }

    @Test
    fun quickTimeWinsTieWithChpl() {
        val r = parse(m4b(titles, starts, extraUdta = chpl(0L to "x", 60_000L to "y", 180_000L to "z")))
        assertEquals("Вступ", r.first().first)
    }

    @Test
    fun moreChaptersInChplBeatQuickTime() {
        val r = parse(m4b(titles, starts, extraUdta = chpl(0L to "a", 10_000L to "b", 20_000L to "c", 30_000L to "d")))
        assertEquals(listOf("a", "b", "c", "d"), r.map { it.first })
    }

    @Test
    fun truncatedMdatKeepsChapterTimesWithFallbackTitles() {
        val good = m4b(titles, starts)
        val broken = good.copyOf(good.size - 30) // samples 2 and 3 are cut off
        assertEquals(listOf("#1", "#2", "#3").drop(1), parse(broken).map { it.first }.drop(1))
        assertEquals(starts, parse(broken).map { it.second })
    }

    @Test
    fun hugeSampleCountIsRejected() {
        val many = List(500) { "c$it".toByteArray() }
        assertTrue(parse(m4b(many, List(500) { it * 1000L })).isEmpty())
    }

    private fun stscEntries(vararg e: Triple<Long, Long, Long>): ByteArray =
        e.fold(i32(0) + i32(e.size.toLong())) { a, (f, n, d) -> a + i32(f) + i32(n) + i32(d) }

    @Test
    fun stscWithNonIncreasingFirstChunkIsRejected() {
        val body = stscEntries(Triple(1, 1, 1), Triple(1, 1, 1), Triple(1, 1, 1))
        assertTrue(parse(m4b(titles, starts, stscBody = body)).isEmpty())
    }

    @Test
    fun stscWithZeroSamplesPerChunkIsRejected() {
        val body = stscEntries(Triple(1, 0, 1))
        assertTrue(parse(m4b(titles, starts, stscBody = body)).isEmpty())
    }

    @Test
    fun stscWithMoreEntriesThanChapterLimitIsRejected() {
        val body = stscEntries(*Array(5000) { Triple(it + 1L, 1L, 1L) })
        assertTrue(parse(m4b(titles, starts, stscBody = body)).isEmpty())
    }

    @Test
    fun stscDeclaringMoreEntriesThanItHoldsIsRejected() {
        val body = i32(0) + i32(0x7FFFFFFFL) + i32(1) + i32(1) + i32(1)
        assertTrue(parse(m4b(titles, starts, stscBody = body)).isEmpty())
    }

    @Test
    fun maliciousStscIsParsedInBoundedTime() {
        val body = stscEntries(*Array(400) { Triple(it + 1L, 1L, 1L) })
        val t = System.nanoTime()
        parse(m4b(titles, starts, stscBody = body))
        assertTrue((System.nanoTime() - t) / 1_000_000 < 2_000)
    }
}

package ua.nichnyk.listen.data

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.Charset

/**
 * Chapters stored as a QuickTime text track (Apple Books, iTunes, mp4chaps -Q): the audio
 * track points to the text track through `tref/chap`, every text sample is one chapter title.
 *
 * Only the chapter track's sample tables are read. Tables larger than [MAX_TABLE] (the audio
 * track of a long book has megabytes of `stsz`/`stts`) are skipped, never loaded.
 */
internal object QuickTimeChapters {

    private const val MAX_TABLE = 256 * 1024
    private const val MAX_CHAPTERS = 400
    private const val MAX_SAMPLE = 4096
    private const val MAX_DEPTH = 6
    private val CONTAINERS = setOf("mdia", "minf", "stbl", "tref")

    class Trak {
        var id = 0L
        var handler = ""
        var timescale = 0L
        val chapRefs = mutableListOf<Long>()
        var stts: ByteArray? = null
        var stsz: ByteArray? = null
        var stsc: ByteArray? = null
        var stco: ByteArray? = null
        var co64: ByteArray? = null
    }

    fun readTrak(channel: FileChannel, start: Long, end: Long, out: MutableList<Trak>) {
        if (out.size >= 16) return
        val trak = Trak()
        readBoxes(channel, start, end, trak, 0)
        out += trak
    }

    private fun readBoxes(channel: FileChannel, start: Long, end: Long, trak: Trak, depth: Int) {
        if (depth > MAX_DEPTH) return
        var pos = start
        val header = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
        while (pos + 8 <= end) {
            header.clear().limit(8)
            channel.position(pos)
            if (channel.read(header) < 8) return
            header.flip()
            var size = header.int.toLong() and 0xFFFFFFFFL
            val type = ByteArray(4).also { header.get(it) }.toString(Charsets.US_ASCII)
            var headerSize = 8L
            if (size == 1L) {
                header.clear().limit(8)
                if (channel.read(header) < 8) return
                header.flip()
                size = header.long
                headerSize = 16L
            } else if (size == 0L) {
                size = end - pos
            }
            if (size < headerSize || pos + size > end) return
            val ps = pos + headerSize
            val pe = pos + size
            when (type) {
                in CONTAINERS -> readBoxes(channel, ps, pe, trak, depth + 1)
                "chap" -> readChapRefs(channel, ps, pe)?.let { trak.chapRefs += it }
                "tkhd" -> readHead(channel, ps, pe, 24)?.let { trak.id = tkhdId(it) }
                "hdlr" -> readHead(channel, ps, pe, 12)?.let {
                    if (it.size >= 12) trak.handler = String(it, 8, 4, Charsets.US_ASCII)
                }
                "mdhd" -> readHead(channel, ps, pe, 24)?.let { trak.timescale = mdhdTimescale(it) }
                "stts" -> trak.stts = readSmall(channel, ps, pe, MAX_TABLE)
                "stsz" -> trak.stsz = readSmall(channel, ps, pe, MAX_TABLE)
                "stsc" -> trak.stsc = readSmall(channel, ps, pe, MAX_TABLE)
                "stco" -> trak.stco = readSmall(channel, ps, pe, MAX_TABLE)
                "co64" -> trak.co64 = readSmall(channel, ps, pe, MAX_TABLE)
            }
            pos += size
        }
    }

    /** Reads up to [max] bytes of a payload; returns null for an oversized box. */
    private fun readSmall(channel: FileChannel, start: Long, end: Long, max: Int): ByteArray? {
        val len = end - start
        if (len !in 1..max) return null
        return readExact(channel, start, len.toInt())
    }

    /** Reads the first [n] bytes of a payload that may be longer (tkhd, mdhd, hdlr). */
    private fun readHead(channel: FileChannel, start: Long, end: Long, n: Int): ByteArray? {
        if (end - start < n) return null
        return readExact(channel, start, n)
    }

    private fun readExact(channel: FileChannel, pos: Long, len: Int): ByteArray? {
        val buf = ByteBuffer.allocate(len)
        channel.position(pos)
        while (buf.hasRemaining()) {
            if (channel.read(buf) < 0) return null
        }
        return buf.array()
    }

    private fun readChapRefs(channel: FileChannel, start: Long, end: Long): List<Long>? {
        val data = readSmall(channel, start, end, 1024) ?: return null
        val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        return List(data.size / 4) { buf.int.toLong() and 0xFFFFFFFFL }
    }

    private fun tkhdId(d: ByteArray): Long {
        val buf = ByteBuffer.wrap(d).order(ByteOrder.BIG_ENDIAN)
        val offset = if ((d[0].toInt() and 0xFF) == 1) 20 else 12
        if (d.size < offset + 4) return 0L
        return buf.getInt(offset).toLong() and 0xFFFFFFFFL
    }

    private fun mdhdTimescale(d: ByteArray): Long {
        val buf = ByteBuffer.wrap(d).order(ByteOrder.BIG_ENDIAN)
        val offset = if ((d[0].toInt() and 0xFF) == 1) 20 else 12
        if (d.size < offset + 4) return 0L
        return buf.getInt(offset).toLong() and 0xFFFFFFFFL
    }

    fun resolve(
        channel: FileChannel,
        traks: List<Trak>,
        fallbackTitle: (Int) -> String,
    ): List<ChapterMark> {
        val refs = traks.flatMap { it.chapRefs }.toSet()
        if (refs.isEmpty()) return emptyList()
        for (text in traks.filter { it.id in refs }) {
            val marks = runCatching { readChapters(channel, text, fallbackTitle) }
                .getOrDefault(emptyList())
            if (marks.size >= 2) return marks
        }
        return emptyList()
    }

    private fun readChapters(
        channel: FileChannel,
        t: Trak,
        fallbackTitle: (Int) -> String,
    ): List<ChapterMark> {
        val stts = t.stts?.let { ByteBuffer.wrap(it).order(ByteOrder.BIG_ENDIAN) } ?: return emptyList()
        val stsz = t.stsz?.let { ByteBuffer.wrap(it).order(ByteOrder.BIG_ENDIAN) } ?: return emptyList()
        val stsc = t.stsc?.let { ByteBuffer.wrap(it).order(ByteOrder.BIG_ENDIAN) } ?: return emptyList()
        if (t.timescale <= 0L) return emptyList()
        val offsets = chunkOffsets(t) ?: return emptyList()
        if (stsz.capacity() < 12) return emptyList()
        val fixedSize = stsz.getInt(4)
        val count = stsz.getInt(8)
        if (count !in 2..MAX_CHAPTERS) return emptyList()
        if (fixedSize == 0 && stsz.capacity() < 12 + count * 4) return emptyList()
        val sizes = IntArray(count) { i -> if (fixedSize != 0) fixedSize else stsz.getInt(12 + i * 4) }
        val starts = sampleStarts(stts, count) ?: return emptyList()
        val samplePos = samplePositions(stsc, offsets, sizes) ?: return emptyList()
        val marks = ArrayList<ChapterMark>(count)
        for (i in 0 until count) {
            val size = sizes[i]
            val title = if (size in 2..MAX_SAMPLE) {
                readExact(channel, samplePos[i], size)?.let(::decodeSample).orEmpty()
            } else ""
            val ms = starts[i] * 1000L / t.timescale
            marks += ChapterMark(title.ifBlank { fallbackTitle(i + 1) }, ms.coerceAtLeast(0L))
        }
        return marks.distinctBy { it.startMs }.sortedBy { it.startMs }
    }

    private fun chunkOffsets(t: Trak): LongArray? {
        t.stco?.let { d ->
            if (d.size < 8) return null
            val buf = ByteBuffer.wrap(d).order(ByteOrder.BIG_ENDIAN)
            val n = buf.getInt(4)
            if (n < 0 || d.size < 8 + n * 4) return null
            return LongArray(n) { buf.getInt(8 + it * 4).toLong() and 0xFFFFFFFFL }
        }
        t.co64?.let { d ->
            if (d.size < 8) return null
            val buf = ByteBuffer.wrap(d).order(ByteOrder.BIG_ENDIAN)
            val n = buf.getInt(4)
            if (n < 0 || d.size < 8 + n * 8) return null
            return LongArray(n) { buf.getLong(8 + it * 8) }
        }
        return null
    }

    /** Start of every sample in track ticks, from the `stts` run-length table. */
    private fun sampleStarts(stts: ByteBuffer, count: Int): LongArray? {
        if (stts.capacity() < 8) return null
        val entries = stts.getInt(4)
        if (entries < 0 || stts.capacity() < 8 + entries * 8) return null
        val out = LongArray(count)
        var idx = 0
        var time = 0L
        for (e in 0 until entries) {
            val n = stts.getInt(8 + e * 8)
            val delta = stts.getInt(12 + e * 8).toLong() and 0xFFFFFFFFL
            var k = 0
            while (k < n && idx < count) {
                out[idx++] = time
                time += delta
                k++
            }
        }
        return if (idx == count) out else null
    }

    /** Absolute file position of every sample, from `stsc` (samples per chunk) and chunk offsets. */
    private fun samplePositions(stsc: ByteBuffer, chunks: LongArray, sizes: IntArray): LongArray? {
        if (stsc.capacity() < 8 || chunks.size > MAX_CHAPTERS) return null
        val entries = stsc.getInt(4)
        if (entries !in 1..MAX_CHAPTERS || stsc.capacity() < 8 + entries * 12) return null
        // One forward-only cursor over stsc: O(chunks + entries). First chunks must strictly increase.
        var prevFirst = 0
        for (e in 0 until entries) {
            val first = stsc.getInt(8 + e * 12)
            if (first <= prevFirst || stsc.getInt(12 + e * 12) <= 0) return null
            prevFirst = first
        }
        val out = LongArray(sizes.size)
        var sample = 0
        var entry = 0
        for (c in chunks.indices) {
            val chunkNo = c + 1
            while (entry + 1 < entries && stsc.getInt(8 + (entry + 1) * 12) <= chunkNo) entry++
            if (stsc.getInt(8 + entry * 12) > chunkNo) return null
            val perChunk = stsc.getInt(12 + entry * 12)
            var pos = chunks[c]
            repeat(perChunk) {
                if (sample >= sizes.size) return out
                out[sample] = pos
                pos += sizes[sample]
                sample++
            }
        }
        return if (sample == sizes.size) out else null
    }

    private fun decodeSample(sample: ByteArray): String {
        val len = ((sample[0].toInt() and 0xFF) shl 8) or (sample[1].toInt() and 0xFF)
        val textLen = len.coerceAtMost(sample.size - 2)
        if (textLen <= 0) return ""
        var from = 2
        var charset: Charset = Charsets.UTF_8
        if (textLen >= 2) {
            val b0 = sample[2].toInt() and 0xFF
            val b1 = sample[3].toInt() and 0xFF
            if (b0 == 0xFE && b1 == 0xFF) { charset = Charsets.UTF_16BE; from = 4 }
            else if (b0 == 0xFF && b1 == 0xFE) { charset = Charsets.UTF_16LE; from = 4 }
        }
        val to = 2 + textLen
        if (from >= to) return ""
        return String(sample, from, to - from, charset).trim { it <= ' ' }
    }
}

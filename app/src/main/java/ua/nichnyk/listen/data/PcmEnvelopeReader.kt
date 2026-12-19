package ua.nichnyk.listen.data

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.log10
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Декодує звук у потоковому режимі й віддає обвідну гучності: рівень у dB для кожного
 * вікна [SilenceDetector.WINDOW_MS]. PCM у пам'яті не тримається — лише сума квадратів
 * на вікно, тож 10-годинний файл дає кілька мегабайтів.
 */
class PcmEnvelopeReader(private val context: Context) {

    /**
     * @param startMs початок діапазону у файлі
     * @param endMs кінець діапазону; 0 — до кінця файла
     * @param onProgress частка 0..1 (за часом декодування в межах діапазону)
     * @return обвідна діапазону; null — файл не вдалося розібрати
     */
    suspend fun read(
        uri: Uri,
        startMs: Long = 0L,
        endMs: Long = 0L,
        onProgress: (Float) -> Unit = {},
    ): FloatArray? = withContext(Dispatchers.Default) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return@withContext null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return@withContext null
            val fileDurationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val startUs = startMs * 1000L
            val endUs = if (endMs > 0L) endMs * 1000L else fileDurationUs.takeIf { it > 0L } ?: Long.MAX_VALUE
            if (startUs > 0L) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val acc = WindowAccumulator(startUs)
            val spanUs = (endUs - startUs).coerceAtLeast(1L)

            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
                readRaw(extractor, format, acc, startUs, endUs, spanUs, onProgress)
            } else {
                codec = MediaCodec.createDecoderByType(mime).also {
                    it.configure(format, null, null, 0)
                    it.start()
                }
                decode(extractor, codec, format, acc, startUs, endUs, spanUs, onProgress)
            }
            acc.result()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            ua.nichnyk.listen.AppLog.w("PcmEnvelopeReader: файл не розібрано", e)
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private suspend fun decode(
        extractor: MediaExtractor,
        codec: MediaCodec,
        inFormat: MediaFormat,
        acc: WindowAccumulator,
        startUs: Long,
        endUs: Long,
        spanUs: Long,
        onProgress: (Float) -> Unit,
    ) {
        val info = MediaCodec.BufferInfo()
        var channels = inFormat.intOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 1)
        var sampleRate = inFormat.intOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
        var encoding = android.media.AudioFormat.ENCODING_PCM_16BIT
        var inputDone = false
        var outputDone = false
        while (!outputDone) {
            coroutineContext.ensureActive()
            if (!inputDone) {
                val idx = codec.dequeueInputBuffer(10_000)
                if (idx >= 0) {
                    val buf = codec.getInputBuffer(idx)!!
                    val size = extractor.readSampleData(buf, 0)
                    val time = extractor.sampleTime
                    if (size < 0 || time > endUs) {
                        codec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(idx, 0, size, time, 0)
                        extractor.advance()
                    }
                }
            }
            val out = codec.dequeueOutputBuffer(info, 10_000)
            when {
                out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = codec.outputFormat
                    channels = f.intOrDefault(MediaFormat.KEY_CHANNEL_COUNT, channels)
                    sampleRate = f.intOrDefault(MediaFormat.KEY_SAMPLE_RATE, sampleRate)
                    encoding = f.intOrDefault(MediaFormat.KEY_PCM_ENCODING, encoding)
                }
                out >= 0 -> {
                    if (info.size > 0) {
                        val buf = codec.getOutputBuffer(out)!!
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        acc.add(buf, encoding, channels, sampleRate, info.presentationTimeUs, endUs)
                        onProgress(((info.presentationTimeUs - startUs).toFloat() / spanUs).coerceIn(0f, 1f))
                    }
                    codec.releaseOutputBuffer(out, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    if (info.presentationTimeUs > endUs) outputDone = true
                }
            }
        }
        onProgress(1f)
    }

    /** WAV та інший «сирий» PCM: кодека немає, семпли читаються з екстрактора напряму. */
    private suspend fun readRaw(
        extractor: MediaExtractor,
        format: MediaFormat,
        acc: WindowAccumulator,
        startUs: Long,
        endUs: Long,
        spanUs: Long,
        onProgress: (Float) -> Unit,
    ) {
        val channels = format.intOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 1)
        val sampleRate = format.intOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44100)
        val encoding = format.intOrDefault(MediaFormat.KEY_PCM_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
        val buf = ByteBuffer.allocate(256 * 1024)
        while (true) {
            coroutineContext.ensureActive()
            buf.clear()
            val size = extractor.readSampleData(buf, 0)
            if (size < 0) break
            val time = extractor.sampleTime
            if (time > endUs) break
            buf.limit(size)
            buf.position(0)
            acc.add(buf, encoding, channels, sampleRate, time, endUs)
            onProgress(((time - startUs).toFloat() / spanUs).coerceIn(0f, 1f))
            extractor.advance()
        }
        onProgress(1f)
    }

    private fun MediaFormat.intOrDefault(key: String, default: Int): Int =
        if (containsKey(key)) getInteger(key) else default

    /** Накопичує суму квадратів по вікнах за часом семпла; канали зводяться в моно. */
    internal class WindowAccumulator(private val startUs: Long) {
        private val windowUs = SilenceDetector.WINDOW_MS * 1000L
        private var sumSq = DoubleArray(1024)
        private var counts = IntArray(1024)
        private var maxWindow = -1

        fun add(
            buf: ByteBuffer,
            encoding: Int,
            channels: Int,
            sampleRate: Int,
            bufferTimeUs: Long,
            endUs: Long,
        ) {
            val order = buf.order()
            buf.order(ByteOrder.LITTLE_ENDIAN)
            val float = encoding == android.media.AudioFormat.ENCODING_PCM_FLOAT
            val bytes = if (float) 4 else 2
            val frames = buf.remaining() / (bytes * channels.coerceAtLeast(1))
            for (f in 0 until frames) {
                var mono = 0.0
                for (c in 0 until channels) {
                    mono += if (float) buf.getFloat().toDouble() else buf.getShort() / 32768.0
                }
                mono /= channels.coerceAtLeast(1)
                val timeUs = bufferTimeUs + f * 1_000_000L / sampleRate
                if (timeUs < startUs || timeUs >= endUs) continue
                val w = ((timeUs - startUs) / windowUs).toInt()
                ensure(w)
                sumSq[w] += mono * mono
                counts[w]++
                if (w > maxWindow) maxWindow = w
            }
            buf.order(order)
        }

        private fun ensure(w: Int) {
            if (w < sumSq.size) return
            val n = maxOf(w + 1, sumSq.size * 2)
            sumSq = sumSq.copyOf(n)
            counts = counts.copyOf(n)
        }

        /** Рівні вікон у dB (0 — повна шкала); порожні вікна — -120. Останнє неповне вікно відкидається. */
        fun result(): FloatArray {
            if (maxWindow < 0) return FloatArray(0)
            val full = counts.take(maxWindow + 1).maxOrNull() ?: 0
            val last = if (counts[maxWindow] < full * 0.5) maxWindow - 1 else maxWindow
            return FloatArray(last + 1) { i ->
                if (counts[i] == 0) -120f else {
                    val rms = sqrt(sumSq[i] / counts[i])
                    if (rms <= 1e-6) -120f else (20.0 * log10(rms)).toFloat().coerceAtLeast(-120f)
                }
            }
        }
    }
}

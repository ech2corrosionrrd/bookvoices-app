package ua.nichnyk.listen

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.nichnyk.listen.playback.LevelerAudioProcessor

class LevelerAudioProcessorTest {
    private val rate = 44_100

    private fun processor(channels: Int = 2, enabled: Boolean = true): LevelerAudioProcessor {
        val p = LevelerAudioProcessor()
        p.configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
        p.flush()
        p.isEnabled = enabled
        return p
    }

    /** Синус заданої амплітуди (0..1), однаковий у всіх каналах, [seconds] секунд. */
    private fun sine(amplitude: Double, seconds: Double, channels: Int = 2, startFrame: Int = 0): ShortArray {
        val frames = (seconds * rate).toInt()
        val out = ShortArray(frames * channels)
        for (f in 0 until frames) {
            val v = (amplitude * 32767 * sin(2 * PI * 440.0 * (startFrame + f) / rate)).toInt().toShort()
            for (c in 0 until channels) out[f * channels + c] = v
        }
        return out
    }

    /** Подає сигнал шматками по 100 мс, як конвеєр, і повертає все, що вийшло. */
    private fun run(p: LevelerAudioProcessor, input: ShortArray, channels: Int = 2): ShortArray {
        val chunk = (rate / 10) * channels
        val result = ArrayList<Short>(input.size)
        var i = 0
        while (i < input.size) {
            val n = minOf(chunk, input.size - i)
            val buf = ByteBuffer.allocateDirect(n * 2).order(ByteOrder.nativeOrder())
            for (k in 0 until n) buf.putShort(input[i + k])
            buf.flip()
            p.queueInput(buf)
            val out = p.output
            while (out.hasRemaining()) result.add(out.short)
            i += n
        }
        return result.toShortArray()
    }

    /** Середньоквадратичний рівень в дБ від повної шкали для останніх [seconds] секунд. */
    private fun tailRmsDb(samples: ShortArray, channels: Int, seconds: Double): Double {
        val take = (seconds * rate).toInt() * channels
        var sum = 0.0
        for (i in samples.size - take until samples.size) {
            val v = samples[i] / 32768.0
            sum += v * v
        }
        return 10 * log10(sum / take + 1e-12)
    }

    @Test
    fun disabledIsBitExactPassthrough() {
        val input = sine(0.05, 1.0)
        val output = run(processor(enabled = false), input)
        assertTrue(input.contentEquals(output))
    }

    @Test
    fun quietSignalIsLiftedToTarget() {
        val p = processor()
        val out = run(p, sine(0.05, 12.0))
        assertEquals(LevelerAudioProcessor.TARGET_DB, tailRmsDb(out, 2, 1.0), 1.5)
    }

    @Test
    fun loudSignalIsReducedToTarget() {
        val out = run(processor(), sine(0.3, 8.0))
        assertEquals(LevelerAudioProcessor.TARGET_DB, tailRmsDb(out, 2, 1.0), 1.5)
    }

    @Test
    fun monoStreamWorks() {
        val out = run(processor(channels = 1), sine(0.05, 12.0, channels = 1), channels = 1)
        assertEquals(LevelerAudioProcessor.TARGET_DB, tailRmsDb(out, 1, 1.0), 1.5)
    }

    /** Головна задача: тихий і гучний файли після вирівнювання звучать майже однаково. */
    @Test
    fun differentFilesEndUpClose() {
        val p = processor()
        val quiet = run(p, sine(0.05, 12.0))
        p.flush()
        val loud = run(p, sine(0.3, 12.0))
        p.flush()
        val quiet2 = run(p, sine(0.05, 12.0))
        val diff = abs(tailRmsDb(loud, 2, 1.0) - tailRmsDb(quiet, 2, 1.0))
        assertTrue("різниця $diff дБ", diff < 2.0)
        // Після гучного файла тихий має знову піднятися, а не лишитись на старому підсиленні.
        assertEquals(LevelerAudioProcessor.TARGET_DB, tailRmsDb(quiet2, 2, 1.0), 2.0)
    }

    /** Новий тихий файл не має звучати тихо пів хвилини: на старті підсилення росте швидше. */
    @Test
    fun newQuietFileCatchesUpWithinSeconds() {
        val p = processor()
        run(p, sine(0.3, 10.0))
        p.flush()
        val quiet = run(p, sine(0.05, 6.0))
        assertEquals(LevelerAudioProcessor.TARGET_DB, tailRmsDb(quiet, 2, 1.0), 3.0)
    }

    @Test
    fun silenceAndNoiseAreNotBoosted() {
        val input = sine(0.0001, 3.0)
        val output = run(processor(), input)
        assertTrue("шум підсилено", input.contentEquals(output))
    }

    @Test
    fun suddenLoudBurstAfterBoostDoesNotWrap() {
        val p = processor()
        run(p, sine(0.05, 10.0))
        val burst = run(p, sine(1.0, 1.0, startFrame = 0))
        var maxStep = 0
        for (i in 2 until burst.size step 2) {
            maxStep = maxOf(maxStep, abs(burst[i] - burst[i - 2]))
        }
        // 440 Гц повної шкали змінюється на ~2000 за відлік; обгортання дало б ~65000.
        assertTrue("стрибок $maxStep", maxStep < 20000)
        assertTrue(burst.maxOf { abs(it.toInt()) } <= 32768)
        // Через 0,7 с підсилення вже знято до межі −10 дБ: вхід −3 дБ RMS дає ≈ −13 дБ, а не −3.
        val settled = burst.copyOfRange((0.7 * rate).toInt() * 2, burst.size)
        assertTrue("рівень ${tailRmsDb(settled, 2, 0.2)}", tailRmsDb(settled, 2, 0.2) < -12.0)
    }

    /** Тихий файл раптово змінюється на дуже гучний: перші 100 мс уже без зайвого підсилення. */
    @Test
    fun loudFileAfterQuietIsNotClippedFromTheStart() {
        val p = processor()
        run(p, sine(0.05, 10.0))
        p.flush()
        val first = run(p, sine(0.5, 0.3))
        // Синус 0,5 дає RMS ≈ −9 дБ; без швидкого зняття підсилення було б ≈ −1 дБ.
        assertTrue("рівень ${tailRmsDb(first, 2, 0.1)}", tailRmsDb(first, 2, 0.1) < -17.0)
    }

    @Test
    fun toggleOnMidStreamStartsFromUnityGain() {
        val p = processor(enabled = false)
        run(p, sine(0.05, 5.0))
        p.isEnabled = true
        val first = run(p, sine(0.05, 0.1))
        // Перші 100 мс — ще майже без змін, а не різкий стрибок на +12 дБ.
        assertTrue(tailRmsDb(first, 2, 0.05) < -25.0)
    }

    @Test
    fun partialFrameTailIsDrained() {
        val p = processor()
        val buf = ByteBuffer.allocateDirect(3).order(ByteOrder.nativeOrder())
        buf.put(1).put(2).put(3)
        buf.flip()
        p.queueInput(buf)
        assertEquals(0, buf.remaining())
        assertEquals(0, p.output.remaining())
    }

    @Test
    fun nonSixteenBitFormatIsInactive() {
        val p = LevelerAudioProcessor()
        val out = p.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_FLOAT))
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, out)
    }

    @Test
    fun outputLengthMatchesInput() {
        val input = sine(0.1, 1.0)
        assertEquals(input.size, run(processor(), input).size)
        assertTrue(sqrt(1.0) > 0)
    }
}

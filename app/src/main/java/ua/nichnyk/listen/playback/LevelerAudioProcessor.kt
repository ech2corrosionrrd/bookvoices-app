package ua.nichnyk.listen.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tanh

/**
 * Вирівнює гучність між главами й книгами: повільно підтягує тихі записи до
 * розмовного рівня й пригнічує надто гучні, щоб слухач не тягнувся до повзунка.
 *
 * Для PCM 16 біт (інші формати пропускаємо повз себе, як моно-процесор).
 * Рішення «ввімкнено» ухвалюється на кожному буфері, тож тумблер чути одразу.
 *
 * Алгоритм — кілька дрібних кроків на блоці ~10 мс, без затримки:
 * - гучність міряється ковзним середньоквадратичним значенням ([ENV_SECONDS]);
 * - тиша й шум нижче [GATE_DB] підсилення не змінюють (паузи не «підтягуються»);
 * - бажане підсилення = [TARGET_DB] мінус виміряний рівень, у межах
 *   [MIN_GAIN_DB]..[MAX_GAIN_DB];
 * - зменшення підсилення швидке ([ATTACK_SECONDS]), збільшення повільне
 *   ([RELEASE_SECONDS]), щоб не «дихало»; перші секунди після нового файла
 *   збільшення швидше ([FAST_RELEASE_SECONDS]), щоб тихий файл не звучав тихо
 *   пів хвилини;
 * - м'який лімітер від [KNEE] не дає підсиленню давати кліпінг.
 */
@OptIn(UnstableApi::class)
class LevelerAudioProcessor : BaseAudioProcessor() {

    /** Пишеться з потоку налаштувань, читається в аудіопотоці. */
    @Volatile
    var isEnabled: Boolean = false

    private var channels = 2
    private var sampleRate = 44_100
    private var blockFrames = 441

    /** Ковзне середньоквадратичне (нормоване до 0..1); негативне, доки не «заправлено». */
    private var envelope = -1.0
    private var gainDb = 0.0
    private var gain = 1.0
    private var framesSinceFlush = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT ||
            inputAudioFormat.channelCount !in 1..MAX_CHANNELS ||
            inputAudioFormat.sampleRate <= 0
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channels = inputAudioFormat.channelCount
        sampleRate = inputAudioFormat.sampleRate
        blockFrames = max(1, sampleRate / BLOCKS_PER_SECOND)
        return inputAudioFormat
    }

    /** Новий файл чи перемотка: вимір заправляємо заново, підсилення лишаємо для плавності. */
    override fun onFlush() {
        envelope = -1.0
        framesSinceFlush = 0L
    }

    override fun onReset() {
        envelope = -1.0
        gainDb = 0.0
        gain = 1.0
        framesSinceFlush = 0L
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytesPerFrame = BYTES_PER_SAMPLE * channels
        val frames = inputBuffer.remaining() / bytesPerFrame
        if (frames == 0) {
            // Хвіст менший за кадр споживаємо, інакше конвеєр крутитиме його вічно.
            inputBuffer.position(inputBuffer.limit())
            return
        }
        val usableBytes = frames * bytesPerFrame
        val out = replaceOutputBuffer(usableBytes)

        if (!isEnabled) {
            // Вимкнено: чиста копія, а стан скидаємо, щоб увімкнення посеред глави
            // не починалося зі старого підсилення.
            envelope = -1.0
            gainDb = 0.0
            gain = 1.0
            val savedLimit = inputBuffer.limit()
            inputBuffer.limit(inputBuffer.position() + usableBytes)
            out.put(inputBuffer)
            inputBuffer.limit(savedLimit)
        } else {
            processEnabled(inputBuffer, out, frames, bytesPerFrame)
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    private fun processEnabled(input: ByteBuffer, out: ByteBuffer, frames: Int, bytesPerFrame: Int) {
        var pos = input.position()
        var done = 0
        while (done < frames) {
            val n = min(blockFrames, frames - done)
            val samples = n * channels

            var sum = 0.0
            for (i in 0 until samples) {
                val v = input.getShort(pos + i * BYTES_PER_SAMPLE) / FULL_SCALE
                sum += v * v
            }
            val startGain = gain
            val endGain = nextGain(sum / samples, n)

            for (f in 0 until n) {
                val g = startGain + (endGain - startGain) * (f + 1) / n
                for (c in 0 until channels) {
                    val x = input.getShort(pos + (f * channels + c) * BYTES_PER_SAMPLE) / FULL_SCALE
                    out.putShort(toPcm(softLimit(x * g)))
                }
            }
            framesSinceFlush += n
            done += n
            pos += n * bytesPerFrame
        }
    }

    /** Оновлює вимір і підсилення за блок із [n] кадрів; повертає лінійне підсилення на кінець блоку. */
    private fun nextGain(blockMeanSquare: Double, n: Int): Double {
        val blockDb = toDb(blockMeanSquare)
        if (envelope < 0.0) {
            // Заправляємо лише гучним блоком: тиша на початку не має обнулити вимір.
            if (blockDb > GATE_DB) {
                envelope = blockMeanSquare
                // Початок нового файла чи місця: підсилення, зайве для гучного запису,
                // знімаємо одразу, щоб перші сотні мілісекунд не звучали сплюснутими.
                val snapDb = (TARGET_DB - blockDb).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
                if (snapDb < gainDb) gainDb = snapDb
            }
        } else {
            val a = 1.0 - exp(-n / (ENV_SECONDS * sampleRate))
            envelope += (blockMeanSquare - envelope) * a
        }

        var desiredDb = gainDb
        if (envelope >= 0.0) {
            val levelDb = toDb(envelope)
            if (levelDb > GATE_DB) {
                desiredDb = (TARGET_DB - levelDb).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
            }
        }

        val tau = when {
            desiredDb < gainDb -> ATTACK_SECONDS
            framesSinceFlush < FAST_PHASE_SECONDS * sampleRate -> FAST_RELEASE_SECONDS
            else -> RELEASE_SECONDS
        }
        gainDb += (desiredDb - gainDb) * (1.0 - exp(-n / (tau * sampleRate)))

        // Короткий надгучний блок (вибух, різкий перехід): зменшуємо підсилення швидко,
        // не чекаючи, поки наздожене повільний вимір.
        if (blockDb > GATE_DB && blockDb + gainDb > TARGET_DB + FAST_ATTACK_MARGIN_DB) {
            val ceilingDb = TARGET_DB + FAST_ATTACK_MARGIN_DB - blockDb
            gainDb += (ceilingDb - gainDb) * (1.0 - exp(-n / (FAST_ATTACK_SECONDS * sampleRate)))
        }
        gain = 10.0.pow(gainDb / 20.0)
        return gain
    }

    private fun toDb(meanSquare: Double): Double = 10.0 * log10(meanSquare + 1e-12)

    /** М'яке обмеження над [KNEE]: підсилена розмова не кліпить, а лише злегка округлюється. */
    private fun softLimit(y: Double): Double {
        val a = abs(y)
        if (a <= KNEE) return y
        val limited = KNEE + (1.0 - KNEE) * tanh((a - KNEE) / (1.0 - KNEE))
        return if (y < 0) -limited else limited
    }

    private fun toPcm(y: Double): Short {
        val v = Math.round(y * FULL_SCALE).toInt()
        return v.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
    }

    companion object {
        /** Розмовний рівень, до якого тягнемо (RMS, дБ від повної шкали). */
        const val TARGET_DB = -20.0

        /** Нижче цього рівня вважаємо тишею/шумом і підсилення не чіпаємо. */
        const val GATE_DB = -50.0
        const val MIN_GAIN_DB = -10.0
        const val MAX_GAIN_DB = 15.0

        const val ENV_SECONDS = 0.4
        const val ATTACK_SECONDS = 0.3
        const val RELEASE_SECONDS = 4.0
        const val FAST_RELEASE_SECONDS = 0.8
        const val FAST_PHASE_SECONDS = 2.0

        /** Блок голосніший за ціль більше ніж на стільки дБ атакується швидко. */
        const val FAST_ATTACK_MARGIN_DB = 10.0
        const val FAST_ATTACK_SECONDS = 0.02

        const val KNEE = 0.9

        private const val BLOCKS_PER_SECOND = 100
        private const val BYTES_PER_SAMPLE = 2
        private const val MAX_CHANNELS = 8
        private const val FULL_SCALE = 32768.0
    }
}

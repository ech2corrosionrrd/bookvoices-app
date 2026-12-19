package ua.nichnyk.listen.data

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Справжнє декодування mp3 через MediaCodec: 3 тони по 12 с, між ними шум по 3 с
 * (паузи на 12–15 с і 27–30 с).
 */
class PcmEnvelopeReaderTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private lateinit var file: File
    private val w = SilenceDetector.WINDOW_MS

    @Before
    fun setUp() {
        file = File(context.cacheDir, "pcm-env/pauses.mp3").apply { parentFile?.mkdirs() }
        InstrumentationRegistry.getInstrumentation().context.assets.open("pauses_3x12s.mp3").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
    }

    @After
    fun tearDown() {
        file.parentFile?.deleteRecursively()
    }

    private fun db(env: FloatArray, ms: Long) = env[(ms / w).toInt()]

    @Test
    fun envelopeShowsTonesAndPauses() = runBlocking {
        val env = PcmEnvelopeReader(context).read(Uri.fromFile(file))
        assertNotNull(env)
        env!!
        assertTrue("довжина обвідної ~42 с, є ${env.size * w} мс", env.size * w in 41_000..42_100)
        assertTrue("тон гучний: ${db(env, 6_000)}", db(env, 6_000) > -40f)
        assertTrue("пауза тиха: ${db(env, 13_500)}", db(env, 13_500) < -50f)
        assertTrue("другий тон: ${db(env, 20_000)}", db(env, 20_000) > -40f)
        assertTrue("друга пауза: ${db(env, 28_500)}", db(env, 28_500) < -50f)
    }

    @Test
    fun detectorFindsBothPausesInDecodedFile() = runBlocking {
        val env = PcmEnvelopeReader(context).read(Uri.fromFile(file))!!
        val cuts = SilenceDetector.findCuts(env, minPauseMs = 2_000, minChapterMs = 5_000)
        assertEquals("розрізи: $cuts", 2, cuts.size)
        assertTrue("перший розріз ~14.5 с: ${cuts[0]}", cuts[0] in 14_000..15_000)
        assertTrue("другий розріз ~29.5 с: ${cuts[1]}", cuts[1] in 29_000..30_000)
    }

    @Test
    fun readsOnlyRequestedRange() = runBlocking {
        val env = PcmEnvelopeReader(context).read(Uri.fromFile(file), startMs = 10_000, endMs = 20_000)!!
        assertTrue("діапазон ~10 с, є ${env.size * w} мс", env.size * w in 9_000..10_100)
        assertTrue("0–2 с діапазону — тон: ${db(env, 1_000)}", db(env, 1_000) > -40f)
        assertTrue("2.5–4.5 с діапазону — пауза: ${db(env, 3_500)}", db(env, 3_500) < -50f)
        assertTrue("кінець діапазону — тон: ${db(env, 8_000)}", db(env, 8_000) > -40f)
    }

    @Test
    fun reportsProgressAndFinishesAtOne() = runBlocking {
        var last = 0f
        PcmEnvelopeReader(context).read(Uri.fromFile(file)) { last = it }
        assertEquals(1f, last, 0.001f)
    }

    @Test
    fun brokenFileGivesNull() = runBlocking {
        val bad = File(context.cacheDir, "pcm-env/bad.mp3").apply { writeText("not audio") }
        assertEquals(null, PcmEnvelopeReader(context).read(Uri.fromFile(bad)))
    }
}

package ua.nichnyk.listen.playback

import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ua.nichnyk.listen.ListenApp
import ua.nichnyk.listen.MainActivity
import ua.nichnyk.listen.data.BookEntity
import ua.nichnyk.listen.data.BookWithChapters
import ua.nichnyk.listen.data.ChapterEntity
import ua.nichnyk.listen.data.TestAudio
import ua.nichnyk.listen.data.newId

/**
 * Відтворення через справжній PlaybackService і живий MediaController.
 *
 * Використовується власний PlayerManager застосунку, а не окремий: інакше на одну
 * медіасесію припадало б два контролери, вони ділили б один ExoPlayer,
 * і тест конкурував би сам із собою.
 */
@RunWith(AndroidJUnit4::class)
class RestructurePlaybackTest {

    /**
     * Активність на передньому плані — умова, без якої Android 15 не дає фокус звуку.
     *
     * З Android 15 у AudioService зʼявився HardeningEnforcer: запит фокусу від застосунку,
     * чий процес не на передньому плані, відхиляється. У логах це видно як
     * `Focus request DENIED ... procState:4` від `androidx.media3.exoplayer.AudioFocusManager`.
     * ExoPlayer при відмові пригнічує відтворення: файл буферизується повністю, але стан
     * лишається PAUSED зі швидкістю 0 — тест бачить лише «відтворення не почалося».
     *
     * У застосунку ця умова виконується сама: кнопку «грати» натискають з відкритого
     * екрана. Тести ж смикають PlayerManager напряму, без жодної Activity, — тобто
     * перевіряли сценарій, якого в житті не буває. На API 30 і 34 це минало безкарно,
     * на 35 перестало.
     *
     * Другого MediaController це не створює: MainActivity бере той самий PlayerManager
     * з AppContainer, а не піднімає власний.
     */
    @get:Rule
    val activity = ActivityScenarioRule(MainActivity::class.java)

    private val app = ApplicationProvider.getApplicationContext<ListenApp>()
    private val container get() = app.container
    private val player get() = container.player

    private lateinit var audio: File
    private var bookId: String = ""

    @Before
    fun setUp() = runBlocking {
        audio = TestAudio.writeWav(File(app.cacheDir, "playback-test/track.wav"), seconds = 30)
        bookId = insertBook(audio.toUri().toString())
        awaitConnected()
    }

    @After
    fun tearDown() = runBlocking {
        runCatching { player.clearIfCurrent(bookId) }
        runCatching { container.db.library().deleteBook(bookId) }
        audio.parentFile?.deleteRecursively()
        Unit
    }

    private suspend fun insertBook(uri: String, durationMs: Long = 30_000L): String {
        val id = newId()
        val dao = container.db.library()
        dao.upsertBook(
            BookEntity(
                id = id,
                title = "Тестова книга",
                author = "Тест",
                coverPath = null,
                addedAt = System.currentTimeMillis(),
                lastPlayedAt = null,
                durationMs = durationMs,
                positionMs = 0L,
                currentChapterIndex = 0,
                playbackSpeed = 1f,
                completed = false,
            ),
        )
        dao.upsertChapters(
            listOf(
                ChapterEntity(newId(), id, 0, "Розділ 1", uri, durationMs),
            ),
        )
        return id
    }

    private suspend fun book(): BookWithChapters = container.db.library().getBook(bookId)!!

    private suspend fun awaitConnected() {
        val ok = withTimeoutOrNull(15_000) {
            while (!player.state.value.connected) delay(100)
            true
        }
        assertTrue("контролер не підключився до PlaybackService", ok == true)
    }

    /** Чекає на умову, опитуючи стан; повертає false за таймаутом. */
    private suspend fun await(timeoutMs: Long = 15_000, condition: (PlayerUiState) -> Boolean): Boolean =
        withTimeoutOrNull(timeoutMs) {
            while (!condition(player.state.value)) delay(100)
            true
        } == true

    private fun cutsOf(b: BookWithChapters) = mapOf(b.chapters.single().id to listOf(10_000L, 20_000L))

    @Test
    fun splitWhilePlayingKeepsPlaceAndKeepsPlaying() = runBlocking {
        player.play(book())
        assertTrue(await { it.isPlaying })
        player.seekChapter(12_000L)
        assertTrue(await { it.positionMs in 11_500..14_000 })

        val result = player.restructuring(bookId) {
            container.chapterSplitter.apply(bookId, cutsOf(book())) { "Розділ $it" }
        }
        assertNotNull(result)

        // Друга частина (10–20 с), ~2 с від її початку; плеєр знову грає з нових глав.
        assertTrue("плеєр не перезавантажився", await(40_000) { it.book?.chapters?.size == 3 })
        assertTrue("відтворення не продовжилось", await(40_000) { it.isPlaying })
        assertTrue(
            "глава ${player.state.value.chapterIndex}, позиція ${player.state.value.positionMs}",
            await { it.chapterIndex == 1 && it.positionMs in 1_000..6_000 },
        )
        player.pause()
        Unit
    }

    @Test
    fun splitWhilePausedStaysPausedAndResetGoesBack() = runBlocking {
        player.play(book())
        assertTrue(await { it.isPlaying })
        player.seekChapter(25_000L)
        assertTrue(await { it.positionMs in 24_500..27_000 })
        player.pause()
        assertTrue(await { !it.isPlaying })

        assertNotNull(player.restructuring(bookId) {
            container.chapterSplitter.apply(bookId, cutsOf(book())) { "Розділ $it" }
        })
        assertTrue(await { it.book?.chapters?.size == 3 && it.chapterIndex == 2 && it.positionMs in 4_000..8_000 })
        assertFalse("після поділу на паузі не мало заграти", player.state.value.isPlaying)

        val reset = player.restructuring(bookId) {
            if (container.chapterSplitter.reset(bookId)) true else null
        }
        assertEquals(true, reset)
        assertTrue(
            "позиція ${player.state.value.positionMs}, глава ${player.state.value.chapterIndex}",
            await { it.book?.chapters?.size == 1 && it.chapterIndex == 0 && it.positionMs in 24_000..28_000 },
        )
        Unit
    }
}

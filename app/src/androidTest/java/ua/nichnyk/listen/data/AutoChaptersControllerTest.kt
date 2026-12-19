package ua.nichnyk.listen.data

import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import ua.nichnyk.listen.ListenApp
import ua.nichnyk.listen.ui.screens.AutoChaptersController
import ua.nichnyk.listen.ui.screens.AutoChaptersUi

/** Автоглави від аналізу до застосування й скидання на справжньому mp3 з двома паузами. */
class AutoChaptersControllerTest {

    private val app = ApplicationProvider.getApplicationContext<ListenApp>()
    private val container get() = app.container
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val messages = Channel<String>(Channel.BUFFERED)
    private lateinit var file: File
    private val bookId = newId()
    private var wasPro = false

    @Before
    fun setUp() = runBlocking {
        file = File(app.cacheDir, "auto-ch/pauses.mp3").apply { parentFile?.mkdirs() }
        InstrumentationRegistry.getInstrumentation().context.assets.open("pauses_3x12s.mp3")
            .use { i -> file.outputStream().use { i.copyTo(it) } }
        val dao = container.db.library()
        dao.upsertBook(
            BookEntity(
                id = bookId, title = "Автоглави", author = "Т", coverPath = null, addedAt = 1L, lastPlayedAt = null,
                durationMs = 42_000L, positionMs = 0L, currentChapterIndex = 0, playbackSpeed = 1f, completed = false,
            ),
        )
        dao.upsertChapters(listOf(ChapterEntity(newId(), bookId, 0, "Файл", file.toUri().toString(), 42_000L)))
        wasPro = container.prefs.settings.first().isPro
    }

    @After
    fun tearDown() = runBlocking {
        container.prefs.setProEntitled(wasPro)
        runCatching { container.db.library().deleteBook(bookId) }
        ChapterSplitter.deleteSnapshot(app, bookId)
        file.parentFile?.deleteRecursively()
        scope.cancel()
        Unit
    }

    private fun controller() = AutoChaptersController(
        app, scope, bookId, container.prefs, container.player, container.chapterSplitter, messages,
    )

    private suspend fun awaitUi(c: AutoChaptersController, ok: (AutoChaptersUi) -> Boolean): AutoChaptersUi? =
        withTimeoutOrNull(60_000) {
            while (!ok(c.ui.value)) delay(100)
            c.ui.value
        }

    @Test
    fun withoutProNothingStarts() = runBlocking {
        container.prefs.setProEntitled(false)
        if (container.prefs.settings.first().isPro) return@runBlocking // FOSS: Pro відкрите завжди
        val c = controller()
        c.start(container.db.library().getBook(bookId)!!)
        delay(1_500)
        assertEquals(AutoChaptersUi.Hidden, c.ui.value)
        assertEquals(1, container.db.library().getBook(bookId)!!.chapters.size)
    }

    @Test
    fun analyzePreviewApplyAndReset() = runBlocking {
        container.prefs.setProEntitled(true)
        val c = controller()
        c.start(container.db.library().getBook(bookId)!!)

        val preview = awaitUi(c) { it is AutoChaptersUi.Preview } as? AutoChaptersUi.Preview
        assertNotNull("аналіз не завершився", preview)
        // Типово 5 хв мінімальна глава — на 42 с розрізів немає.
        assertEquals(null, preview!!.summary)

        c.setParams(AutoChaptersParams(minPauseMs = 2_000, minChapterMs = 5_000))
        val tuned = c.ui.value as AutoChaptersUi.Preview
        assertEquals(3, tuned.summary!!.count)

        c.apply()
        assertTrue("не застосовано", awaitUi(c) { it is AutoChaptersUi.Hidden } != null)
        val book = withTimeoutOrNull(10_000) {
            var b = container.db.library().getBook(bookId)!!
            while (b.chapters.size != 3) { delay(100); b = container.db.library().getBook(bookId)!! }
            b
        }
        assertNotNull(book)
        val ch = book!!.chapters.sortedBy { it.index }
        assertEquals(42_000L, ch.sumOf { it.durationMs })
        assertTrue("розріз 1 ~14.5 с: ${ch[1].startMs}", ch[1].startMs in 14_000..15_000)
        assertTrue("розріз 2 ~29.5 с: ${ch[2].startMs}", ch[2].startMs in 29_000..30_000)
        assertTrue(c.canReset())

        c.reset()
        val back = withTimeoutOrNull(10_000) {
            var b = container.db.library().getBook(bookId)!!
            while (b.chapters.size != 1) { delay(100); b = container.db.library().getBook(bookId)!! }
            b
        }
        assertNotNull(back)
        assertFalse(c.canReset())
    }
}

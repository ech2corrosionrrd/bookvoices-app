package ua.nichnyk.listen

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ua.nichnyk.listen.data.BookEntity
import ua.nichnyk.listen.data.BookmarkEntity
import ua.nichnyk.listen.data.ChapterEntity
import ua.nichnyk.listen.data.ChapterSplitter
import ua.nichnyk.listen.data.ListenDatabase

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class ChapterSplitterTest {

    private lateinit var context: Context
    private lateinit var db: ListenDatabase
    private lateinit var splitter: ChapterSplitter

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ListenDatabase::class.java).allowMainThreadQueries().build()
        splitter = ChapterSplitter(context, db)
        File(context.filesDir, "chapter_originals").deleteRecursively()
    }

    @After
    fun tearDown() {
        db.close()
        File(context.filesDir, "chapter_originals").deleteRecursively()
    }

    private suspend fun seed() {
        db.library().upsertBook(
            BookEntity(
                id = "b", title = "Довга", author = "А", coverPath = null, addedAt = 1L, lastPlayedAt = 5L,
                durationMs = 3_600_000L, positionMs = 1_300_000L, currentChapterIndex = 0,
                playbackSpeed = 1.25f, completed = false,
            ),
        )
        db.library().upsertChapters(listOf(ChapterEntity("c0", "b", 0, "Файл", "file:///a.mp3", 3_600_000L)))
        db.library().upsertBookmark(BookmarkEntity("bm", "b", "c0", "Файл", 2_000_000L, "нотатка", 1L))
    }

    private val cuts = mapOf("c0" to listOf(1_000_000L, 2_500_000L))

    @Test
    fun splitReplacesChaptersAndMovesProgressAndBookmarks() = runTest {
        seed()
        val result = splitter.apply("b", cuts) { "Розділ $it" }
        assertNotNull(result)
        val book = db.library().getBook("b")!!
        val ch = book.chapters.sortedBy { it.index }
        assertEquals(3, ch.size)
        assertEquals(listOf("Розділ 1", "Розділ 2", "Розділ 3"), ch.map { it.title })
        assertEquals(3_600_000L, book.book.durationMs)
        // 1 300 000 мс — друга частина, 300 000 мс від її початку
        assertEquals(1, book.book.currentChapterIndex)
        assertEquals(300_000L, book.book.positionMs)
        assertEquals(1.25f, book.book.playbackSpeed, 0.0001f)
        assertEquals("lastPlayedAt не чіпаємо", 5L, book.book.lastPlayedAt)
        val bm = db.library().getBookmark("bm")!!
        assertEquals(ch[1].id, bm.chapterId)
        assertEquals(1_000_000L, bm.positionMs)
        assertEquals("Розділ 2", bm.chapterTitle)
        assertEquals("нотатка", bm.note)
    }

    @Test
    fun resetRestoresOriginalAndRemapsBack() = runTest {
        seed()
        splitter.apply("b", cuts) { "Розділ $it" }
        assertTrue(splitter.canReset("b"))
        assertTrue(splitter.reset("b"))
        val book = db.library().getBook("b")!!
        assertEquals(listOf("c0"), book.chapters.map { it.id })
        assertEquals(0, book.book.currentChapterIndex)
        assertEquals(1_300_000L, book.book.positionMs)
        val bm = db.library().getBookmark("bm")!!
        assertEquals("c0", bm.chapterId)
        assertEquals(2_000_000L, bm.positionMs)
        assertFalse(splitter.canReset("b"))
    }

    @Test
    fun secondSplitKeepsTheTrueOriginal() = runTest {
        seed()
        splitter.apply("b", cuts) { "Розділ $it" }
        val first = db.library().getBook("b")!!.chapters.sortedBy { it.index }
        splitter.apply("b", mapOf(first[0].id to listOf(400_000L))) { "Розділ $it" }
        assertEquals(4, db.library().getBook("b")!!.chapters.size)
        assertTrue(splitter.reset("b"))
        assertEquals(listOf("c0"), db.library().getBook("b")!!.chapters.map { it.id })
    }

    @Test
    fun noCutsOrUnknownBookChangesNothing() = runTest {
        seed()
        assertNull(splitter.apply("b", emptyMap()) { "Р$it" })
        assertNull(splitter.apply("zzz", cuts) { "Р$it" })
        assertFalse(splitter.canReset("b"))
        assertEquals(1, db.library().getBook("b")!!.chapters.size)
        assertFalse(splitter.reset("b"))
    }
}

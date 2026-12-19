package ua.nichnyk.listen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ua.nichnyk.listen.data.BackupCodec
import ua.nichnyk.listen.data.BookEntity
import ua.nichnyk.listen.data.BookWithChapters
import ua.nichnyk.listen.data.ChapterEntity

/**
 * Room 13 / копія v5 (20 листопада 2026): окрема мітка перейменування розділів
 * (`chaptersRenamedAt`) і облік слухання книги (`startedAt`, `finishedAt`, `listenedMs`).
 */
class BookStatsBackupTest {

    private val fallbacks = BackupCodec.Fallbacks("Unknown") { "Chapter $it" }

    private fun book(
        renamedAt: Long = 0L,
        chaptersRenamedAt: Long = 0L,
        startedAt: Long? = null,
        finishedAt: Long? = null,
        listenedMs: Long = 0L,
        lastPlayedAt: Long? = null,
        completed: Boolean = false,
    ) = BookEntity(
        id = "b1", title = "T", author = "A", coverPath = null, addedAt = 1L, lastPlayedAt = lastPlayedAt,
        durationMs = 1000L, positionMs = 0L, currentChapterIndex = 0, playbackSpeed = 1f, completed = completed,
        renamedAt = renamedAt, chaptersRenamedAt = chaptersRenamedAt,
        startedAt = startedAt, finishedAt = finishedAt, listenedMs = listenedMs,
    )

    private fun roundTrip(b: BookEntity): BookEntity {
        val json = BackupCodec.encode(
            books = listOf(BookWithChapters(b, listOf(ChapterEntity("c1", b.id, 0, "C", "file:///x", 1000L)))),
            bookmarks = emptyList(),
            listening = emptyList(),
        )
        return BackupCodec.decode(json, fallbacks).books.single()
    }

    @Test
    fun v5FieldsSurviveRoundTrip() {
        val b = book(renamedAt = 5, chaptersRenamedAt = 7, startedAt = 100, finishedAt = 200, listenedMs = 3_600_000, completed = true)
        val back = roundTrip(b)
        assertEquals(5L, back.renamedAt)
        assertEquals(7L, back.chaptersRenamedAt)
        assertEquals(100L, back.startedAt)
        assertEquals(200L, back.finishedAt)
        assertEquals(3_600_000L, back.listenedMs)
        assertNull(roundTrip(book()).startedAt)
        assertNull(roundTrip(book()).finishedAt)
    }

    @Test
    fun oldFileTakesChapterStampFromRenamedAt() {
        // Файл v4 і старіші: `renamedAt` покривав і назви розділів.
        val json = """{"version":4,"books":[{"id":"b1","title":"T","author":"A","renamedAt":42,
            "chapters":[{"id":"c1","index":0,"title":"C","uri":"file:///x","durationMs":1000}]}]}"""
        val b = BackupCodec.decode(json, fallbacks).books.single()
        assertEquals(42L, b.renamedAt)
        assertEquals(42L, b.chaptersRenamedAt)
        assertEquals(0L, b.listenedMs)
        assertNull(b.startedAt)
    }

    @Test
    fun hostileValuesAreClamped() {
        val json = """{"books":[{"id":"b1","title":"T","author":"A","listenedMs":-5,"startedAt":0,"finishedAt":-1,
            "chapters":[{"id":"c1","index":0,"title":"C","uri":"file:///x","durationMs":1000}]}]}"""
        val b = BackupCodec.decode(json, fallbacks).books.single()
        assertEquals(0L, b.listenedMs)
        assertNull(b.startedAt)
        assertNull(b.finishedAt)
    }

    @Test
    fun mergeKeepsStampsIndependent() {
        // Книгу перейменували на хмарі, розділи — локально: кожна мітка лишає свій бік.
        val local = book(renamedAt = 10, chaptersRenamedAt = 50)
        val cloud = book(renamedAt = 30, chaptersRenamedAt = 20).copy(title = "Нова назва")
        val m = BackupCodec.mergeBook(local, cloud)!!
        assertEquals("Нова назва", m.title)
        assertEquals(30L, m.renamedAt)
        assertEquals(50L, m.chaptersRenamedAt)
    }

    @Test
    fun mergeListeningFacts() {
        val local = book(startedAt = 500, listenedMs = 1_000, lastPlayedAt = 100)
        val cloud = book(startedAt = 300, listenedMs = 4_000, lastPlayedAt = 200, completed = true, finishedAt = 900)
        val m = BackupCodec.mergeBook(local, cloud)!!
        assertEquals(300L, m.startedAt) // найраніше
        assertEquals(4_000L, m.listenedMs) // більший, не сума
        assertEquals(900L, m.finishedAt) // разом із «дослухано» від хмари
        assertEquals(true, m.completed)

        // Невідоме не стирає відоме, а повторне злиття нічого не змінює.
        val again = BackupCodec.mergeBook(m, book(lastPlayedAt = 50))
        assertNull(again)
        val noStart = BackupCodec.mergeBook(book(startedAt = 700, lastPlayedAt = 300), book(lastPlayedAt = 400))!!
        assertEquals(700L, noStart.startedAt)
    }
}

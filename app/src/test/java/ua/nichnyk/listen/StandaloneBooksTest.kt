package ua.nichnyk.listen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ua.nichnyk.listen.data.ImportedChapter
import ua.nichnyk.listen.data.StandaloneBooks

/** Коли файли поруч — окремі книги, а коли — глави однієї. У сумніві книгу не ріжемо. */
class StandaloneBooksTest {

    private fun file(name: String, album: String?, minutes: Int = 300, chapters: Int = 1) = List(chapters) {
        ImportedChapter(
            title = "Chapter ${it + 1}",
            uri = "content://$name",
            durationMs = minutes * 60_000L / chapters,
            metaTitle = album,
            metaAuthor = null,
            sourceName = name,
            album = album,
        )
    }

    @Test
    fun longFilesWithDifferentAlbumsAreSeparateBooks() {
        assertTrue(StandaloneBooks.areSeparate(listOf(file("a.m4b", "Dracula"), file("b.m4b", "Emma"))))
        assertTrue(StandaloneBooks.areSeparate(listOf(file("a.mp3", "Відьмак 1"), file("b.mp3", "Відьмак 2"))))
    }

    @Test
    fun untaggedFilesWithOwnChaptersAreSeparateBooks() {
        assertTrue(StandaloneBooks.areSeparate(listOf(file("Dracula.m4b", null, chapters = 27), file("Emma.m4b", null, chapters = 55))))
    }

    @Test
    fun chaptersOfOneBookStayTogether() {
        assertFalse("спільний альбом", StandaloneBooks.areSeparate(listOf(file("01.mp3", "Dracula"), file("02.mp3", "Dracula"))))
        assertFalse("без тегів", StandaloneBooks.areSeparate(listOf(file("01 - Start.mp3", null), file("02 - End.mp3", null))))
        assertFalse("короткі файли", StandaloneBooks.areSeparate(listOf(file("a.mp3", "One", minutes = 12), file("b.mp3", "Two", minutes = 12))))
        assertFalse("номери з главами", StandaloneBooks.areSeparate(listOf(file("01.m4b", null, chapters = 9), file("02.m4b", null, chapters = 9))))
        assertFalse("один без тегу", StandaloneBooks.areSeparate(listOf(file("a.mp3", "Dracula"), file("b.mp3", "Emma"), file("c.mp3", null))))
    }

    @Test
    fun partsOfOneBookStayTogether() {
        assertFalse(StandaloneBooks.areSeparate(listOf(file("a.m4b", "Dune, Part 1"), file("b.m4b", "Dune, Part 2"))))
        assertFalse(StandaloneBooks.areSeparate(listOf(file("a.m4b", "Dune (1 of 3)"), file("b.m4b", "Dune (2 of 3)"))))
        assertFalse(StandaloneBooks.areSeparate(listOf(file("Дюна частина 1.m4b", null, chapters = 5), file("Дюна частина 2.m4b", null, chapters = 5))))
        assertFalse("розділ на файл", StandaloneBooks.areSeparate(listOf(file("a.mp3", "Розділ 1"), file("b.mp3", "Розділ 2"))))
    }

    @Test
    fun oneFileIsNeverSplit() {
        assertFalse(StandaloneBooks.areSeparate(listOf(file("a.m4b", "Dracula"))))
        assertFalse(StandaloneBooks.areSeparate(emptyList()))
    }

    @Test
    fun partMarkIsRemovedOnlyAsWholeWord() {
        assertEquals("dune", StandaloneBooks.withoutPart("Dune - CD 2"))
        assertEquals("відьмак 2", StandaloneBooks.withoutPart("Відьмак 2"))
        assertEquals("apart 1", StandaloneBooks.withoutPart("Apart 1"))
    }
}

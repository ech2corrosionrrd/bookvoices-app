package ua.nichnyk.listen.data

import ua.nichnyk.listen.forAppLocale
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ua.nichnyk.listen.R

/** Експорт полиці в текст: каталог і конспект книги в Markdown, закладки, історія в CSV. */
internal class LibraryExports(
    private val context: Context,
    private val dao: LibraryDao,
) {
    suspend fun catalogMarkdown(): String = withContext(Dispatchers.IO) {
        val books = dao.getAllBooks().sortedWith(compareBy({ it.book.author }, { it.book.title }))
        val now = java.text.SimpleDateFormat("d MMMM yyyy, HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
        val sb = StringBuilder()
        sb.appendLine("# ${context.forAppLocale().getString(R.string.export_catalog_title)}")
        sb.appendLine("${context.forAppLocale().getString(R.string.export_catalog_exported_at, now)}\n")

        val totalDurationMs = books.sumOf { it.book.durationMs }
        val totalHours = totalDurationMs / (1000 * 60 * 60)
        val totalMins = (totalDurationMs / (1000 * 60)) % 60
        val durFormatted = if (totalHours > 0) "${totalHours} ${context.forAppLocale().getString(R.string.unit_hours_short)} ${totalMins} ${context.forAppLocale().getString(R.string.unit_minutes_short)}" else "${totalMins} ${context.forAppLocale().getString(R.string.unit_minutes_short)}"

        sb.appendLine("- **${context.forAppLocale().getString(R.string.export_catalog_total_books, books.size)}**")
        sb.appendLine("- **${context.forAppLocale().getString(R.string.export_catalog_total_duration, durFormatted)}**\n")
        sb.appendLine("---")
        sb.appendLine()

        var currentAuthor = ""
        for (book in books) {
            val author = book.book.author.ifBlank { context.forAppLocale().getString(R.string.unknown_author) }
            if (author != currentAuthor) {
                currentAuthor = author
                sb.appendLine("## $currentAuthor\n")
            }
            val progressPercent = (book.progress() * 100).toInt()
            val status = if (book.book.completed) "✅ ${context.forAppLocale().getString(R.string.filter_finished)}" else "🎧 $progressPercent%"
            val seriesInfo = if (!book.book.series.isNullOrBlank()) {
                val order = book.book.seriesOrder?.let { " #$it" }.orEmpty()
                " [${book.book.series}$order]"
            } else ""
            val h = book.book.durationMs / (1000 * 60 * 60)
            val m = (book.book.durationMs / (1000 * 60)) % 60
            val dur = if (h > 0) "${h} ${context.forAppLocale().getString(R.string.unit_hours_short)} ${m} ${context.forAppLocale().getString(R.string.unit_minutes_short)}" else "${m} ${context.forAppLocale().getString(R.string.unit_minutes_short)}"

            sb.appendLine("- **${book.book.title}**$seriesInfo — $dur ($status)")
        }
        sb.toString()
    }

    suspend fun historyCsv(): String = withContext(Dispatchers.IO) {
        ListeningStats.exportHistoryCsv(
            sessions = dao.getAllSessions(),
            daily = dao.getAllDailyListening(),
        )
    }

    suspend fun bookmarksMarkdown(): String = withContext(Dispatchers.IO) {
        val bookmarks = dao.getAllBookmarks()
        val booksById = dao.getAllBooks().associateBy { it.book.id }
        val now = java.text.SimpleDateFormat("d MMMM yyyy, HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date())
        val sb = StringBuilder()
        sb.appendLine("# ${context.forAppLocale().getString(R.string.export_bookmarks_title)}")
        sb.appendLine("${context.forAppLocale().getString(R.string.export_catalog_exported_at, now)}\n")
        if (bookmarks.isEmpty()) {
            sb.appendLine(context.forAppLocale().getString(R.string.no_bookmarks))
            return@withContext sb.toString()
        }
        sb.appendLine("- **${context.forAppLocale().getString(R.string.export_bookmarks_total, bookmarks.size)}**\n")
        sb.appendLine("---\n")
        val grouped = bookmarks.groupBy { it.bookId }
        for ((bookId, marks) in grouped) {
            val book = booksById[bookId]
            val title = book?.book?.title ?: marks.first().chapterTitle
            val author = book?.book?.author?.takeIf { it.isNotBlank() }
            sb.appendLine("## $title")
            if (!author.isNullOrBlank()) sb.appendLine("*$author*\n")
            marks.sortedByDescending { it.createdAt }.forEach { mark ->
                val note = if (mark.note.isNotBlank()) " — «${mark.note}»" else ""
                val pos = mark.positionMs.formatClock()
                sb.appendLine("- **${mark.chapterTitle}** ($pos)$note")
            }
            sb.appendLine()
        }
        sb.toString()
    }

    /**
     * Експортує повний конспект однієї книги в Markdown: метадані, прогрес,
     * мітки, особисті нотатки, персонажів та закладки за порядком розділів.
     */
    suspend fun bookSummaryMarkdown(bookId: String): String? = withContext(Dispatchers.IO) {
        val item = dao.getBook(bookId) ?: return@withContext null
        val book = item.book
        val tags = dao.getTagsForBook(bookId)
        val characters = dao.getAllCharacters().filter { it.bookId == bookId }
        val bookmarks = dao.getAllBookmarks().filter { it.bookId == bookId }
        val chapterOrder = item.chapters.associate { it.id to it.index }

        val sb = StringBuilder()
        sb.appendLine("# ${book.title}")
        val author = book.author.ifBlank { context.forAppLocale().getString(R.string.unknown_author) }
        sb.appendLine("*$author*")
        if (!book.series.isNullOrBlank()) {
            val order = book.seriesOrder?.let {
                val num = if (it % 1f == 0f) it.toInt().toString() else it.toString()
                " #$num"
            }.orEmpty()
            sb.appendLine("${context.forAppLocale().getString(R.string.series)}: **${book.series}$order**")
        }
        val progressPercent = (item.progress() * 100).toInt()
        val status = if (book.completed) "✅ ${context.forAppLocale().getString(R.string.filter_finished)}" else "🎧 $progressPercent%"
        sb.appendLine("${context.forAppLocale().getString(R.string.author_stats_duration)}: ${book.durationMs.formatClock()} ($status)")
        if (tags.isNotEmpty()) {
            sb.appendLine(tags.joinToString(" ") { "#$it" })
        }
        sb.appendLine()

        if (!book.notes.isNullOrBlank()) {
            sb.appendLine("## ${context.forAppLocale().getString(R.string.book_notes_title)}")
            sb.appendLine(book.notes.trim())
            sb.appendLine()
        }

        if (characters.isNotEmpty()) {
            sb.appendLine("## ${context.forAppLocale().getString(R.string.characters_title)}")
            for (ch in characters) {
                val rolePart = ch.role?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                val descPart = ch.description?.takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty()
                sb.appendLine("- **${ch.name}**$rolePart$descPart")
            }
            sb.appendLine()
        }

        if (bookmarks.isNotEmpty()) {
            sb.appendLine("## ${context.forAppLocale().getString(R.string.bookmarks_title)}")
            val sortedMarks = bookmarks.sortedWith(
                compareBy<BookmarkEntity> { chapterOrder[it.chapterId] ?: Int.MAX_VALUE }
                    .thenBy { it.positionMs }
                    .thenBy { it.createdAt },
            )
            for (mark in sortedMarks) {
                val chapterPart = mark.chapterTitle.ifBlank { context.forAppLocale().getString(R.string.chapter_word) }
                val note = if (mark.note.isNotBlank()) " — «${mark.note}»" else ""
                sb.appendLine("- **$chapterPart** (${mark.positionMs.formatClock()})$note")
            }
            sb.appendLine()
        }

        sb.toString().trimEnd() + "\n"
    }
}

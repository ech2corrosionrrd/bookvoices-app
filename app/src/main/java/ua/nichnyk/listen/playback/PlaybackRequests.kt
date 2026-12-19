package ua.nichnyk.listen.playback

import androidx.media3.common.MediaItem
import ua.nichnyk.listen.data.BookWithChapters
import ua.nichnyk.listen.data.ListenDatabase
import ua.nichnyk.listen.data.SmartRewindLogic
import ua.nichnyk.listen.data.replayTarget

/** Черга плюс місце, з якого її вмикати. */
internal data class PlaybackRequest(
    val items: List<MediaItem>,
    val startIndex: Int,
    val startPositionMs: Long,
    /** Швидкість, яку книга обрала сама; `null` — іде значення з налаштувань. */
    val bookSpeed: Float? = null,
)


/**
 * Розв'язує запит контролера (браузер Auto, голос, шторка) у чергу глав і місце старту.
 * Виділено з [PlaybackService]; потрібне від сервісу — лише база, дерево й прапорець
 * розумного відкату.
 */
internal class PlaybackRequests(
    private val db: () -> ListenDatabase,
    private val browse: AutoBrowseTree,
    private val smartRewind: () -> Boolean,
) {
    /** Книги, що збігаються із запитом. Спільне для браузера й для голосу. */
    suspend fun booksMatching(query: String): List<ua.nichnyk.listen.data.BookWithChapters> {
        val books = browse.withoutGoneBooks(runCatching { db().library().getAllBooks() }.getOrDefault(emptyList()))
        if (query.isBlank()) return books
        // Ті самі три поля, що й у пошуку на полиці (ShelfQuery.filter): без
        // серії голосовий запит назвою циклу не знаходив у машині нічого.
        // Той самий SearchText, що й на полиці: голос у машині не можна «переписати», тож
        // «все» має знаходити «Всё», а «кобзар шевченко» — книгу за назвою й автором.
        return books.filter { b ->
            ua.nichnyk.listen.data.SearchText.matches(query, b.book.title, b.book.author, b.book.series)
        }
    }

    /**
     * Що саме просить контролер увімкнути — і з якого місця.
     *
     * Три різні шляхи приходять сюди одним: тап по книзі в браузері Auto, тап
     * по конкретній главі та голосове «увімкни таку-то книгу». Останнє media3
     * доставляє як елемент з **порожнім** ідентифікатором і запитом у
     * requestMetadata.searchQuery; доти він не впізнавався ніяк, і в чергу
     * лягав елемент без URI — тобто голосовий пошук мовчки не грав.
     *
     * Місце старту різне й теж навмисно:
     *
     * - книга — зі збереженої позиції, інакше картка обіцяє «прослухано 60 %»,
     *   а натискання відкидає слухача на початок першої глави;
     * - конкретна глава — з її початку, як робить jumpToChapter на телефоні:
     *   людина вибрала главу, а не «продовжити».
     */
    suspend fun resolve(item: MediaItem): PlaybackRequest? {
        val dao = db().library()

        val book = runCatching { dao.getBook(item.mediaId) }.getOrNull()
        if (book != null) return fromStoredPosition(book)

        val byChapter = runCatching { dao.getBookForChapter(item.mediaId) }.getOrNull()
        if (byChapter != null) {
            val items = browse.playbackQueue(byChapter)
            val index = items.indexOfFirst { it.mediaId == item.mediaId }
            if (index >= 0) return PlaybackRequest(items, index, 0L, speedOf(byChapter))
        }

        // playFromUri: ідентифікатора немає зовсім, а сам файл лежить у
        // requestMetadata. Без цієї гілки такий запит клав у чергу елемент без
        // URI — тобто мовчав.
        val mediaUri = item.requestMetadata.mediaUri?.toString()
        if (mediaUri != null) {
            val all = runCatching { dao.getAllBooks() }.getOrDefault(emptyList())
            for (b in all) {
                val index = b.chapters.sortedBy { it.index }.indexOfFirst { it.uri == mediaUri }
                if (index >= 0) return PlaybackRequest(browse.playbackQueue(b), index, 0L, speedOf(b))
            }
        }

        // Порожній запит — це голе «увімкни» без назви, і Assistant надсилає
        // саме його. booksMatching на порожньому віддає всю полицю в порядку
        // getAllBooks, тобто останню слухану першою: та сама книга, яку віддає
        // відновлення після перезапуску. Тому перевірка на null, а не на blank.
        val query = item.requestMetadata.searchQuery
        if (query != null) {
            val match = booksMatching(query).firstOrNull { it.chapters.isNotEmpty() }
            if (match != null) return fromStoredPosition(match)
        }

        return null
    }

    /**
     * Книга з місця, де слухача перервали минулого разу.
     *
     * Дослухана книга — окремий випадок, і арбітраж тут той самий, що на
     * телефоні ([replayTarget] у PlayerManager.play). Її збережене місце — це
     * остання секунда останньої глави, бо саме так її записує кінець
     * відтворення. Без цього тап по книзі з позначкою «дослухано» давав у
     * машині секунду звуку й одразу кінець.
     */
    fun fromStoredPosition(
        book: ua.nichnyk.listen.data.BookWithChapters,
    ): PlaybackRequest? {
        val items = browse.playbackQueue(book)
        if (items.isEmpty()) return null
        val (chapter, position) = replayTarget(
            completed = book.book.completed,
            requestedChapter = book.book.currentChapterIndex,
            requestedPositionMs = book.book.positionMs,
            savedChapter = book.book.currentChapterIndex,
            savedPositionMs = book.book.positionMs,
        )
        // Розумний відкат: збережене місце — це там, де зупинилися, а не де слухач
        // «увійде» в текст. Дослухану книгу (старт з початку) не чіпаємо.
        val startPosition = if (smartRewind() && !book.book.completed) {
            SmartRewindLogic.applyToPosition(book.book.lastPlayedAt, position)
        } else {
            position
        }
        return PlaybackRequest(
            items = items,
            startIndex = chapter.coerceIn(0, items.size - 1),
            startPositionMs = startPosition.coerceAtLeast(0L),
            bookSpeed = speedOf(book),
        )
    }

    fun speedOf(book: ua.nichnyk.listen.data.BookWithChapters): Float? =
        bookChosenSpeed(book.book.playbackSpeed, book.book.lastPlayedAt)
}

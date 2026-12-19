package ua.nichnyk.listen.playback

import android.content.Context
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.SessionError
import ua.nichnyk.listen.R
import ua.nichnyk.listen.data.AvailabilityCache
import ua.nichnyk.listen.data.ChapterEntity
import ua.nichnyk.listen.data.ListenDatabase
import ua.nichnyk.listen.data.progress
import ua.nichnyk.listen.data.withoutGone
import ua.nichnyk.listen.playback.PlaybackService.Companion.ALL_BOOKS_ID
import ua.nichnyk.listen.playback.PlaybackService.Companion.AUTHORS_ID
import ua.nichnyk.listen.playback.PlaybackService.Companion.AUTHOR_PREFIX
import ua.nichnyk.listen.playback.PlaybackService.Companion.CONTINUE_ID
import ua.nichnyk.listen.playback.PlaybackService.Companion.EMPTY_PREFIX
import ua.nichnyk.listen.playback.PlaybackService.Companion.ROOT_ID

/**
 * Сторінка списку.
 *
 * Auto запитує вміст вузла порціями, і до цього ми ці параметри ігнорували:
 * полиця на кількасот книг їхала одним Binder-пакетом, тобто прямою дорогою
 * до TransactionTooLargeException у машині, де відлагодити це найважче.
 */
internal fun <T> List<T>.page(page: Int, pageSize: Int): List<T> = pageOf(page, pageSize)

/**
 * Дерево медіабраузера для Android Auto і шторки: вузли, картки книг, глави й черги
 * відтворення. Виділено з [PlaybackService]; усе, що потрібно від сервісу, приходить
 * лямбдами — локалізований рядок, база й кеш доступності файлів.
 */
@OptIn(UnstableApi::class)
internal class AutoBrowseTree(
    private val context: Context,
    private val str: (Int) -> String,
    private val db: () -> ListenDatabase,
    private val availability: () -> AvailabilityCache?,
) {


    fun rootItem(): MediaItem =
        browsableItem(ROOT_ID, str(R.string.app_name), listStyle())

    /**
     * Як Auto малює **вміст** цього вузла: списком чи сіткою.
     *
     * Ключ ставиться на батьківському елементі, а не на дітях, і стосується
     * саме дітей. Книга водночас `isBrowsable` і `isPlayable`, тож у сітку її
     * відправляє BROWSABLE-підказка — PLAYABLE тут керує лише главами.
     */
    private fun contentStyle(browsable: Int, playable: Int): Bundle = Bundle().apply {
        putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, browsable)
        putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, playable)
    }

    /** Вузол із книгами: обкладинки — це те, за чим книгу впізнають за кермом. */
    private fun bookGridStyle(): Bundle = contentStyle(
        browsable = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
        playable = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
    )

    /** Вузол з назвами (категорії, автори): картинок немає, сітка була б порожньою. */
    fun listStyle(): Bundle = contentStyle(
        browsable = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
        playable = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
    )

    private fun browsableItem(id: String, title: String, childStyle: Bundle? = null): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_AUDIO_BOOKS)
                    .setExtras(childStyle)
                    .build(),
            )
            .build()

    /**
     * Пояснення замість порожнього екрана.
     *
     * Ні `isBrowsable`, ні `isPlayable`: Auto показує такий рядок неактивним і
     * нікуди по ньому не веде. Порожній вузол без цього виглядає як збій
     * застосунку — а полиця буває порожня цілком законно, доки книги не додали
     * з телефона.
     */
    private fun emptyItem(id: String, text: String): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(text)
                .setIsBrowsable(false)
                .setIsPlayable(false)
                .build(),
        )
        .build()

    /**
     * Рядок-пояснення для конкретного вузла.
     *
     * Ідентифікатор несе в собі вузол, якому рядок належить, — і не лише щоб
     * три різні пояснення не ділили один id у кеші браузера: за ним [onGetItem]
     * відтворює той самий рядок, коли Auto питає про нього окремо.
     */
    fun emptyItemFor(parentId: String): MediaItem = emptyItem(
        EMPTY_PREFIX + parentId,
        when (parentId) {
            CONTINUE_ID -> str(R.string.auto_nothing_started)
            AUTHORS_ID -> str(R.string.auto_no_authors)
            else -> str(R.string.auto_empty_library)
        },
    )

    /**
     * Позначка «де я зупинився»: статус і відсоток разом, а не поодинці.
     *
     * Відсоток веде за статусом навмисно. У дослуханої книги позиція зазвичай
     * скинута на нуль, тож збережений дріб дав би «прослухано 0 %» під
     * позначкою «дослухано» — рівно та розбіжність, від якої мала захищати
     * спільна формула.
     */
    fun completionOf(book: ua.nichnyk.listen.data.BookWithChapters): Pair<Int, Double> =
        when {
            book.book.completed ->
                MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED to 1.0

            book.book.lastPlayedAt == null ->
                MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_NOT_PLAYED to 0.0

            else -> MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED to
                book.progress().toDouble()
        }

    /**
     * Картка книги з позначкою прослуханого.
     *
     * `COMPLETION_STATUS` малює в Auto смужку під карткою, а `..._PERCENTAGE`
     * задає її заповнення. Без них усі книги в машині виглядають однаково
     * незачепленими — тобто найпотрібніша за кермом підказка «де я зупинився»
     * зникає саме там, де читати назви ніколи.
     */
    fun bookItem(book: ua.nichnyk.listen.data.BookWithChapters): MediaItem {
        val (status, progress) = completionOf(book)
        val percent = (progress * 100).toInt().coerceIn(0, 100)
        // Android Auto 17.6 у списковому режимі кореневих вкладок не малює смужку
        // EXTRAS_KEY_COMPLETION_PERCENTAGE, тому для початих книг дублюємо відсоток у підзаголовок.
        val subtitle = when {
            status == MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED && percent > 0 ->
                if (book.book.author.isNotBlank()) "${book.book.author} · $percent%" else "$percent%"
            else -> book.book.author
        }
        val extras = Bundle().apply {
            putInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, status)
            // Дробове, 0..1. Auto читає його лише при PARTIALLY_PLAYED, але
            // кладемо завжди — див. [completionOf].
            putDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE, progress)
            // Глави книги — список, а не сітка: у них немає власних обкладинок.
            putAll(listStyle())
        }
        return MediaItem.Builder()
            .setMediaId(book.book.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(book.book.title)
                    .setDisplayTitle(book.book.title)
                    .setArtist(book.book.author)
                    .setSubtitle(subtitle)
                    .setIsPlayable(true)
                    .setIsBrowsable(true)
                    .setArtworkUri(CoverUris.artwork(context, book.book.coverPath))
                    .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
                    .setExtras(extras)
                    .build(),
            )
            .build()
    }

    /** Опис вузла-категорії; null — це не категорія. */
    fun categoryItem(mediaId: String): MediaItem? = when {
        mediaId == CONTINUE_ID ->
            browsableItem(mediaId, str(R.string.auto_continue), bookGridStyle())
        mediaId == ALL_BOOKS_ID ->
            browsableItem(mediaId, str(R.string.auto_all_books), bookGridStyle())
        mediaId == AUTHORS_ID ->
            browsableItem(mediaId, str(R.string.auto_authors), listStyle())
        mediaId.startsWith(AUTHOR_PREFIX) ->
            browsableItem(mediaId, mediaId.removePrefix(AUTHOR_PREFIX), bookGridStyle())
        else -> null
    }

    /**
     * Книги, від яких не лишилося жодного відкритого файла, в машині не показуємо:
     * за кермом тап по такій нічого не вмикає, а виправити це можна лише з телефона
     * (там вона підписана «Файли відсутні» й веде на перепривʼязку теки).
     * Книга з частково втраченими файлами лишається — решту розділів слухати можна.
     *
     * Перевірка доступності йде через [AvailabilityCache] контейнера, тобто не частіше
     * ніж раз на хвилину для того самого набору файлів. Із голим `inaccessibleUris`
     * кожен вхід у вузол коштував секунди на великій полиці.
     */
    suspend fun withoutGoneBooks(
        books: List<ua.nichnyk.listen.data.BookWithChapters>,
        skip: Boolean = false,
    ): List<ua.nichnyk.listen.data.BookWithChapters> {
        val availability = availability()
        if (skip || availability == null || books.isEmpty()) return books
        val gone = runCatching {
            availability.inaccessible(books.flatMap { b -> b.chapters.map { it.uri } })
        }.getOrDefault(emptySet())
        return books.withoutGone(gone)
    }

    /**
     * Вміст вузла. null означає «такого вузла немає».
     *
     * Корінь більше не є пласким списком усіх книг: у машині гортати кількасот
     * карток однією стрічкою неможливо, а «Слухаю» — це те, заради чого плеєр
     * узагалі відкривають за кермом.
     */
    suspend fun childrenOf(parentId: String): List<MediaItem>? {
        // Корінь і вузол самої книги списку книг не показують, тож перевірки не потребують:
        // першому екрану в машині секунда очікування ні до чого.
        val listsBooks = parentId == CONTINUE_ID || parentId == ALL_BOOKS_ID ||
            parentId == AUTHORS_ID || parentId.startsWith(AUTHOR_PREFIX)
        val library = withoutGoneBooks(
            runCatching { db().library().getAllBooks() }.getOrDefault(emptyList()),
            skip = !listsBooks,
        )
        return when {
            // Порожня полиця: показувати три категорії, кожна з яких нікуди не
            // веде, — гірше, ніж один зрозумілий рядок. Книги додаються з
            // телефона, і за кермом із цим усе одно нічого не вдієш.
            library.isEmpty() && parentId == ROOT_ID ->
                listOf(emptyItemFor(ROOT_ID))

            parentId == ROOT_ID -> listOf(
                browsableItem(CONTINUE_ID, str(R.string.auto_continue), bookGridStyle()),
                browsableItem(ALL_BOOKS_ID, str(R.string.auto_all_books), bookGridStyle()),
                browsableItem(AUTHORS_ID, str(R.string.auto_authors), listStyle()),
            )

            parentId == CONTINUE_ID -> library
                .filter { it.book.lastPlayedAt != null && !it.book.completed }
                .map { bookItem(it) }
                .ifEmpty { listOf(emptyItemFor(CONTINUE_ID)) }

            // Порожній рядок потрібен і тут, хоча з кореня в порожній вузол не
            // зайти: Auto відновлює стек перегляду з кешу й питає вміст вузла
            // напряму, тобто повз корінь.
            parentId == ALL_BOOKS_ID -> library
                .map { bookItem(it) }
                .ifEmpty { listOf(emptyItemFor(ALL_BOOKS_ID)) }

            parentId == AUTHORS_ID -> library
                .map { it.book.author }
                .filter { it.isNotBlank() }
                .distinct()
                .sorted()
                .map { browsableItem(AUTHOR_PREFIX + it, it, bookGridStyle()) }
                .ifEmpty { listOf(emptyItemFor(AUTHORS_ID)) }

            parentId.startsWith(AUTHOR_PREFIX) -> {
                val author = parentId.removePrefix(AUTHOR_PREFIX)
                library.filter { it.book.author == author }
                    .map { bookItem(it) }
                    .ifEmpty { listOf(emptyItemFor(parentId)) }
            }

            else -> {
                val book = runCatching { db().library().getBook(parentId) }.getOrNull() ?: return null
                chapterItems(book)
            }
        }
    }

    /**
     * Обрізання глави, що живе всередині одного файла (m4b з розділами).
     *
     * Раніше цей блок був виписаний у чотирьох місцях поспіль — у списку глав,
     * у двох гілках додавання до черги й у відновленні після перезапуску.
     * Пропустити його в одному з них означало б книгу, яка на цьому шляху грає
     * файл цілком замість однієї глави, і помітно це лише на m4b.
     */
    fun MediaItem.Builder.withChapterClipping(ch: ChapterEntity): MediaItem.Builder {
        if (ch.startMs > 0L || ch.endMs > ch.startMs) {
            val clip = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(ch.startMs.coerceAtLeast(0L))
            if (ch.endMs > ch.startMs) {
                clip.setEndPositionMs(ch.endMs)
            }
            setClippingConfiguration(clip.build())
        }
        return this
    }

    private fun chapterExtras(book: ua.nichnyk.listen.data.BookWithChapters): Bundle =
        Bundle().apply { putString("book_id", book.book.id) }

    /**
     * Глави книги для **перегляду**: зверху назва глави.
     *
     * Відрізняється від [playbackQueue] навмисно. У списку глав людина шукає
     * главу, і книга повторювалася б у кожному рядку; у черзі й на шторці
     * зверху має бути те, що слухають, — книга.
     */
    fun chapterItems(book: ua.nichnyk.listen.data.BookWithChapters): List<MediaItem> {
        val extras = chapterExtras(book)
        return book.chapters.sortedBy { it.index }.map { ch ->
            MediaItem.Builder()
                .setMediaId(ch.id)
                .setUri(ch.uri.toUri())
                .setMediaMetadata(
                    browseChapterMetadata(
                        bookTitle = book.book.title,
                        author = book.book.author,
                        chapterTitle = ch.title,
                        artworkUri = CoverUris.artwork(context, book.book.coverPath),
                        extras = extras,
                    ),
                )
                .withChapterClipping(ch)
                .build()
        }
    }

    /** Книга як черга відтворення: зверху назва книги, під нею — глава. */
    fun playbackQueue(book: ua.nichnyk.listen.data.BookWithChapters): List<MediaItem> {
        val extras = chapterExtras(book)
        return book.chapters.sortedBy { it.index }.map { ch ->
            MediaItem.Builder()
                .setMediaId(ch.id)
                .setUri(ch.uri.toUri())
                .setMediaMetadata(
                    queueChapterMetadata(
                        bookTitle = book.book.title,
                        author = book.book.author,
                        chapterTitle = ch.title,
                        artworkUri = CoverUris.artwork(context, book.book.coverPath),
                        extras = extras,
                    ),
                )
                .withChapterClipping(ch)
                .build()
        }
    }

    /**
     * Опис одного вузла чи елемента за id: корінь, рядок-пояснення, категорія, книга або глава.
     * Auto питає getItem по тому, що вже показує, тож відповісти треба на кожен свій id.
     */
    suspend fun item(mediaId: String): LibraryResult<MediaItem> {
        if (mediaId == ROOT_ID) {
            return LibraryResult.ofItem(rootItem(), null)
        }
        // Рядок-пояснення теж мають описувати: Auto питає getItem по
        // тому, що вже показує, і без цієї гілки віддавали б помилку
        // на елемент, який самі ж і намалювали.
        if (mediaId.startsWith(EMPTY_PREFIX)) {
            return LibraryResult.ofItem(
                emptyItemFor(mediaId.removePrefix(EMPTY_PREFIX)),
                null,
            )
        }
        val category = categoryItem(mediaId)
        if (category != null) {
            return LibraryResult.ofItem(category, null)
        }
        val book = runCatching { db().library().getBook(mediaId) }.getOrNull()
        if (book != null) {
            // Саме bookItem, а не власна копія: інакше книга, яку
            // Auto питає поштучно, приходить без позначки
            // прослуханого й виглядає незачепленою.
            return LibraryResult.ofItem(bookItem(book), null)
        } else {
            val bookForCh = runCatching { db().library().getBookForChapter(mediaId) }.getOrNull()
            val ch = bookForCh?.chapters?.find { it.id == mediaId }
            if (bookForCh != null && ch != null) {
                val item = MediaItem.Builder()
                    .setMediaId(ch.id)
                    .setUri(ch.uri.toUri())
                    .setMediaMetadata(
                        browseChapterMetadata(
                            bookTitle = bookForCh.book.title,
                            author = bookForCh.book.author,
                            chapterTitle = ch.title,
                            artworkUri = CoverUris.artwork(context, bookForCh.book.coverPath),
                            extras = Bundle().apply { putString("book_id", bookForCh.book.id) },
                        )
                    )
                    .build()
                return LibraryResult.ofItem(item, null)
            } else {
                return LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            }
        }
    }
}

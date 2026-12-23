package ua.nichnyk.listen.data

import ua.nichnyk.listen.forAppLocale
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.UUID
import kotlin.coroutines.coroutineContext
import ua.nichnyk.listen.AppLog
import ua.nichnyk.listen.R

data class ImportedChapter(
    val title: String,
    val uri: String,
    val durationMs: Long,
    val metaTitle: String?,
    val metaAuthor: String?,
    val startMs: Long = 0L,
    val endMs: Long = 0L,
    /** Імʼя файла й номери доріжки/диска з тегів: лише для рішення про порядок глав, у базу не йдуть. */
    val sourceName: String = "",
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    /** Тег альбому як є: лише для рішення, чи це окрема книга (див. [StandaloneBooks]). */
    val album: String? = null,
)

/**
 * Обкладинка описується посиланням, а не байтами.
 *
 * Раніше кожен ImportedChapter ніс власний embeddedCover (~2 МБ), хоча
 * використовувалася лише перша обкладинка книги. На великій теці це давало
 * сотні мегабайтів марного сміття і OutOfMemoryError просто в getEmbeddedPicture().
 * Тепер байти читаються по одній обкладинці за раз, уже під час запису книги в БД.
 */
data class ImportDraft(
    val title: String,
    val author: String,
    val chapters: List<ImportedChapter>,
    /** Аудіофайл, з якого пробувати витягти вбудовану обкладинку. */
    val coverFromAudio: String?,
    /** Окремий файл обкладинки в теці книги. */
    val coverImageUri: String?,
    /**
     * true — [author] прийшов із тегів файла; false — це здогадка з імені файла
     * або «Невідомий автор».
     *
     * Розрізняти обов'язково: тег пише той, хто зібрав книгу, а ім'я файла
     * майже завжди «01 - Розділ перший», і розбір «Автор - Назва» дає з нього
     * автора «01». Без цієї ознаки таке число перемагало справжнього автора,
     * розібраного з імені теки.
     */
    val authorFromTags: Boolean = false,
    /** Дерево SAF, з якого зібрано чернетку (лише імпорт/доливання папки). */
    val sourceTreeUri: String? = null,
    /** Тека цієї книги всередині [sourceTreeUri]; див. [BookEntity.sourceFolderDocId]. */
    val sourceFolderDocId: String? = null,
    /** Байти обкладинки з ZIP-архіву (якщо книга розпакована з архіву з картинкою всередині). */
    val coverBytes: ByteArray? = null,
)

data class ImportProgress(
    val done: Int = 0,
    val total: Int = 0,
    val currentName: String? = null,
    val scanning: Boolean = false,
)

/**
 * Кандидат на нову книгу в головній папці бібліотеки (легкий скан без метаданих).
 */
data class LibraryBookCandidate(
    val treeUri: String,
    val folderDocId: String,
    val title: String,
    val author: String,
    val audioUris: List<String>,
    /** Один файл-книга поруч з іншими такими ж, а не вся тека (див. [StandaloneBooks]). */
    val standalone: Boolean = false,
)

class AudioImporter(private val context: Context) {

    private val access = SourceAccess(context)

    /**
     * Вибрані файли як одна книга. З [splitBooks] — кілька, якщо кожен файл є окремою
     * книгою (див. [StandaloneBooks]); при доливанні розділів у наявну книгу не ділимо.
     */
    suspend fun fromUris(
        uris: List<Uri>,
        splitBooks: Boolean = false,
        onProgress: (ImportProgress) -> Unit = {},
    ): List<ImportDraft> = withContext(Dispatchers.IO) {
        // Файли, створені цим імпортом (копії й розпаковане з архівів): якщо імпорт не
        // дійде до кінця, їх треба прибрати, бо жодна книга на них не посилатиметься.
        val copied = mutableListOf<File>()
        // Один знімок дозволів на весь імпорт (див. SourceAccess.GrantSnapshot).
        val grants = access.GrantSnapshot()
        try {
            // Імена знімаємо до копіювання: ACTION_SEND дає file:// з UUID, і сортування після
            // persistOrCopy розкладає розділи в випадковому порядку. Архів ZIP розгортається
            // у файли книги: ім'я запису в архіві (шлях) править за ключ порядку.
            var zipCoverBytes: ByteArray? = null
            var fromArchive = false
            val rawEntries = uris.flatMap { uri ->
                coroutineContext.ensureActive()
                val name = access.displayName(uri).orEmpty()
                if (isZip(uri, name)) {
                    fromArchive = true
                    val (extracted, coverFromZip) = extractZip(uri, name, onProgress)
                    if (zipCoverBytes == null && coverFromZip != null) {
                        zipCoverBytes = coverFromZip
                    }
                    copied += extracted.map { it.file }
                    extracted.map { it.file.toUri() to it.zipPath }
                } else {
                    listOf(uri to name)
                }
            }
            val imageEntries = rawEntries.filter { (uri, name) -> isImageName(name) || isImageMime(context.contentResolver.getType(uri)) }
            val bestImageUri = imageEntries.minByOrNull { (_, name) ->
                val n = name.lowercase()
                when {
                    n.contains("cover") -> 0
                    n.contains("folder") -> 1
                    n.contains("front") -> 2
                    else -> 10
                }
            }?.first?.toString()

            val nonImage = rawEntries.filterNot { (uri, name) -> isImageName(name) || isImageMime(context.contentResolver.getType(uri)) }
            // Непідтримувані формати відсіюємо до копіювання: глава з них не заграє.
            val audioEntries = nonImage.filterNot { (uri, name) ->
                isUnplayableAudio(name, runCatching { context.contentResolver.getType(uri) }.getOrNull())
            }
            if (audioEntries.isEmpty() && nonImage.isNotEmpty()) {
                throw ImportException(context.forAppLocale().getString(R.string.import_unsupported_format))
            }
            val ordered = (if (audioEntries.isNotEmpty()) audioEntries else rawEntries)
                .sortedWith { a, b -> naturalCompare(a.second, b.second) }
            val files = ordered.mapIndexed { index, (uri, name) ->
                coroutineContext.ensureActive()
                // Із запису архіву беремо лише ім'я файла: шлях у ньому — ключ порядку.
                val fileName = name.substringAfterLast('/')
                onProgress(ImportProgress(index, ordered.size, fileName.ifBlank { null }))
                val resolved = access.persistOrCopy(uri, fileName, grants)
                resolved.copiedFile?.let { copied += it }
                readExpanded(resolved.uri, fileName.ifBlank { null })
            }
            onProgress(ImportProgress(ordered.size, ordered.size))
            // Архів — завжди одна книга; картинка поруч із кількома книгами нічия.
            val filled = files.filter { it.isNotEmpty() }
            if (splitBooks && !fromArchive && StandaloneBooks.areSeparate(filled)) {
                filled.map { toDraft(it) }
            } else {
                listOf(toDraft(files.flatten(), bestImageUri, zipCoverBytes))
            }
        } catch (e: Throwable) {
            copied.forEach { runCatching { it.delete() } }
            throw e
        }
    }

    private fun isZip(uri: Uri, name: String): Boolean {
        if (name.substringAfterLast('.', "").equals("zip", ignoreCase = true)) return true
        return runCatching { context.contentResolver.getType(uri) }.getOrNull() in ZIP_MIME
    }

    /**
     * Розпаковує аудіо з архіву в `filesDir/imports` — файли лишаються книзі, як і
     * копії окремих файлів (видаляються разом із книгою). Місце перевіряємо до початку
     * за розміром архіву (аудіо майже не стискається) і далі під час запису.
     */
    private suspend fun extractZip(
        uri: Uri,
        name: String,
        onProgress: (ImportProgress) -> Unit,
    ): Pair<List<ExtractedAudio>, ByteArray?> {
        val dir = File(context.filesDir, "imports").apply { mkdirs() }
        val needed = access.sourceSize(uri)
        if (needed > 0L && access.availableSpace(dir) < needed + FREE_SPACE_MARGIN) {
            throw ImportException(context.forAppLocale().getString(R.string.import_no_space))
        }
        onProgress(ImportProgress(scanning = true, currentName = name.ifBlank { null }))
        val job = coroutineContext[kotlinx.coroutines.Job]
        val extractor = ZipBookExtractor(
            destDir = dir,
            freeSpace = { access.availableSpace(dir) },
            keepFreeBytes = FREE_SPACE_MARGIN,
            isAudio = ::isAudioName,
            skipPath = ::isJunkPath,
            checkCancelled = { job?.ensureActive() },
            onEntry = { path -> onProgress(ImportProgress(scanning = true, currentName = path.substringAfterLast('/'))) },
            isImage = ::isImageName,
        )
        return try {
            val audio = extractor.extract { context.contentResolver.openInputStream(uri) }
            audio to extractor.coverBytes
        } catch (_: ZipHasNoAudioException) {
            throw ImportException(context.forAppLocale().getString(R.string.import_zip_no_audio))
        } catch (_: ZipOutOfSpaceException) {
            throw ImportException(context.forAppLocale().getString(R.string.import_no_space))
        } catch (e: ZipUnreadableException) {
            AppLog.w("extractZip: архів не прочитано", e)
            throw ImportException(context.forAppLocale().getString(R.string.import_zip_unreadable))
        }
    }

    /**
     * Імпорт теки. Повертає список книг, а не одну.
     *
     * Правило те саме, що в хмарному імпортері, і застосовується на кожному рівні:
     * аудіо прямо в теці — ця тека є книгою (разом із «Бонусами»); лише підпапки-диски
     * (CD1, Диск 2) — теж одна книга; інакше спускаємося в кожну підпапку.
     * Раніше різався лише перший рівень від вибору, тож Автор/Місто і Автор/Драма
     * злипалися в одну книгу, а вказівка на книгу з CD1/CD2 давала дві книги-диски.
     */
    suspend fun fromTree(
        treeUri: Uri,
        onProgress: (ImportProgress) -> Unit = {},
    ): List<ImportDraft> = withContext(Dispatchers.IO) {
        // Дозвіл беремо на саме дерево: усі документи всередині лишаються доступними
        // разом із ним. Раніше дозвіл перевірявся для кожного дочірнього URI окремо,
        // той завжди відрізнявся від збереженого — і кожен файл копіювався
        // у сховище застосунку, хоча копіювати не було потреби.
        val treePersisted = access.persist(treeUri)
        onProgress(ImportProgress(scanning = true))
        val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: throw ImportException(context.forAppLocale().getString(R.string.import_folder_failed))

        val audioFiles = mutableListOf<TreeEntry>()
        val imageFiles = mutableListOf<TreeEntry>()
        val cueFiles = mutableListOf<TreeEntry>()
        val unplayable = mutableListOf<TreeEntry>()
        collectTree(
            treeUri, rootId, relative = "", depth = 0,
            audio = audioFiles, images = imageFiles, cues = cueFiles, unplayable = unplayable,
        )
        if (audioFiles.isEmpty()) throw ImportException(emptyFolderMessage(unplayable.isNotEmpty()))

        val bookFolders = findBookFolders(audioFiles.map { it.relativePath })
        val ordered = audioFiles.sortedWith { a, b -> naturalCompare(a.relativePath, b.relativePath) }
        val groups = ordered.groupBy { groupKey(it.relativePath, bookFolders) }
        val rootName = documentName(treeUri, rootId)?.substringBeforeLast('.')?.ifBlank { null }

        val copied = java.util.Collections.synchronizedList(mutableListOf<File>())
        val total = ordered.size
        val doneBefore = java.util.concurrent.atomic.AtomicInteger(0)
        try {
            val drafts = groups.flatMap { (key, entries) ->
                coroutineContext.ensureActive()
                // Прогрес рахуємо наскрізно по всіх книгах, інакше лічильник
                // скидався б на кожній підпапці.
                val files = readFiles(entries, treePersisted, copied, total, doneBefore, onProgress, cueFiles)
                splitLooseBooks(key, entries.zip(files)).map { group ->
                    folderDraft(treeUri, rootId, group, imageFiles, bookFolders, rootName)
                }
            }
            onProgress(ImportProgress(total, total))
            drafts
        } catch (e: Throwable) {
            // Не лише скасування: будь-який збій лишив би скопійовані файли без книги.
            copied.forEach { runCatching { it.delete() } }
            throw e
        }
    }

    /** Файли однієї майбутньої книги; [key] — її тека, [standalone] — книга з одного файла серед інших книг. */
    private class BookGroup(
        val key: String,
        val files: List<Pair<TreeEntry, List<ImportedChapter>>>,
        val standalone: Boolean = false,
    )

    /**
     * Тека-книга лишається цілою, якщо файли в ній — глави. Якщо ж кожен файл прямо в ній є
     * окремою книгою, ділимо: файли — по одному, а підпапки поруч — за звичайним правилом тек.
     */
    private fun splitLooseBooks(
        key: String,
        files: List<Pair<TreeEntry, List<ImportedChapter>>>,
    ): List<BookGroup> {
        val (direct, nested) = files.filter { it.second.isNotEmpty() }
            .partition { parentDir(it.first.relativePath) == key }
        if (!StandaloneBooks.areSeparate(direct.map { it.second })) return listOf(BookGroup(key, files))
        val folders = findBookFolders(nested.map { it.first.relativePath })
        return direct.map { BookGroup(key, listOf(it), standalone = true) } +
            nested.groupBy { groupKey(it.first.relativePath, folders) }.map { (k, f) -> BookGroup(k, f) }
    }

    private fun folderDraft(
        treeUri: Uri,
        rootId: String,
        group: BookGroup,
        images: List<TreeEntry>,
        bookFolders: Set<String>,
        rootName: String?,
    ): ImportDraft {
        val chapters = group.files.flatMap { it.second }
        if (group.standalone) return standaloneDraft(group.files.single().first, chapters, images)
        val key = group.key
        // Запасна обкладинка — лише з теки-предка, під якою ця книга одна, і лише
        // картинки прямо в ній. Раніше бралася група "" — туди падали й картинки
        // з тек без аудіо («!Smart AudioBook Player Statistics/Інша книга.jpg»),
        // і кожна книга без своєї обкладинки отримувала чужу.
        val ownImages = if (key in bookFolders) {
            images.filter { groupKey(it.relativePath, bookFolders) == key }
        } else {
            images.filter { it.relativePath.startsWith("$key/") }
        }
        val cover = findBestFolderCover(ownImages)
            ?: soleBookAncestors(key, bookFolders + key).firstNotNullOfOrNull { dir ->
                findBestFolderCover(images.filter { parentDir(it.relativePath) == dir })
            }
        val draft = toDraft(chapters, cover)
        val (folderAuthor, folderTitle) = parseFolderAuthorAndTitle(key, rootName)
        // Тег файла сильніший за ім'я теки, а здогадка з імені файла —
        // слабша: назву ми й так завжди беремо з теки,
        // і автор мусить іти за нею, інакше «Леся Українка - Лісова пісня»
        // з розділами «01 - …» давала книгу автора «01».
        val author = if (!draft.authorFromTags && !folderAuthor.isNullOrBlank()) folderAuthor else draft.author
        return draft.copy(
            title = folderTitle ?: draft.title,
            author = author,
            sourceTreeUri = treeUri.toString(),
            // Тека саме цієї книги, не корінь бібліотеки: інакше авто-скан
            // бачив би сусідні томи під тим самим tree grant.
            sourceFolderDocId = resolveFolderDocumentId(treeUri, rootId, key),
        )
    }

    /**
     * Книга з одного файла в теці з іншими книгами. Теку джерела свідомо не записуємо: авто-скан
     * нових розділів запропонував би долити в неї сусідні книги.
     */
    private fun standaloneDraft(
        entry: TreeEntry,
        chapters: List<ImportedChapter>,
        images: List<TreeEntry>,
    ): ImportDraft {
        val path = entry.relativePath.substringBeforeLast('.')
        val cover = images.firstOrNull { it.relativePath.substringBeforeLast('.').equals(path, ignoreCase = true) }
        return toDraft(chapters, cover?.uri?.toString())
    }

    /**
     * Усі аудіофайли в теці, рекурсивно — для перепривʼязки й авто-скану.
     *
     * [folderDocumentId] обмежує обхід підпапкою книги всередині збереженого
     * дерева. Без нього — від кореня [treeUri] (користувач обрав саме цю теку).
     * Метадані тут не читаються: потрібні лише імена й адреси.
     */
    suspend fun listAudioFiles(
        treeUri: Uri,
        folderDocumentId: String? = null,
    ): List<RelinkMatcher.Candidate> = withContext(Dispatchers.IO) {
        access.persist(treeUri)
        val rootId = folderDocumentId
            ?: runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: throw ImportException(context.forAppLocale().getString(R.string.import_folder_failed))
        val audio = mutableListOf<TreeEntry>()
        val images = mutableListOf<TreeEntry>()
        collectTree(treeUri, rootId, relative = "", depth = 0, audio = audio, images = images)
        audio.map {
            RelinkMatcher.Candidate(
                name = it.name,
                uri = it.uri.toString(),
                relativePath = it.relativePath,
            )
        }
    }

    /**
     * Чи є файли, що лежать поруч, окремими книгами (див. [StandaloneBooks]). Читає метадані,
     * тож спиняється на першому закороткому файлі: далі відповідь уже відома.
     */
    suspend fun areSeparateBooks(uris: List<String>): Boolean = withContext(Dispatchers.IO) {
        val files = uris.map { uri ->
            coroutineContext.ensureActive()
            val chapters = readExpanded(uri.toUri())
            if (chapters.sumOf { it.durationMs } < StandaloneBooks.MIN_BOOK_MS) return@withContext false
            chapters
        }
        StandaloneBooks.areSeparate(files)
    }

    /** Чи лишається чинним збережений користувачем tree grant. */
    fun isTreePermissionGranted(treeUri: Uri): Boolean {
        return context.contentResolver.persistedUriPermissions.any {
            it.isReadPermission && it.uri == treeUri
        }
    }

    /** Зберегти дозвіл на дерево (для головних папок бібліотеки без миттєвого імпорту). */
    fun takeTreePermission(treeUri: Uri): Boolean = access.persist(treeUri)

    /**
     * Легкий перелік книг у дереві: імена тек і URI файлів, без MediaMetadataRetriever.
     * Для авто-скану «чи зʼявилися нові книги» на полиці.
     */
    suspend fun listBookCandidates(
        treeUri: Uri,
        knownStandalone: Set<String> = emptySet(),
    ): List<LibraryBookCandidate> = withContext(Dispatchers.IO) {
        access.persist(treeUri)
        val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: throw ImportException(context.forAppLocale().getString(R.string.import_folder_failed))
        val audio = mutableListOf<TreeEntry>()
        val images = mutableListOf<TreeEntry>()
        collectTree(treeUri, rootId, relative = "", depth = 0, audio = audio, images = images)
        if (audio.isEmpty()) return@withContext emptyList()
        // Тека, з якої вже є книги-файли, — збірка книг: кожен новий файл у ній — нова книга,
        // а не привід вважати всю теку вже доданою.
        val looseDirs = audio.filter { it.uri.toString() in knownStandalone }.map { parentDir(it.relativePath) }.toSet()
        val (loose, foldered) = audio.partition { parentDir(it.relativePath) in looseDirs }
        val bookFolders = findBookFolders(foldered.map { it.relativePath })
        val rootName = documentName(treeUri, rootId)?.substringBeforeLast('.')?.ifBlank { null }
        val unknown = context.forAppLocale().getString(R.string.unknown_author)
        val looseCandidates = loose.filterNot { it.uri.toString() in knownStandalone }.mapNotNull { entry ->
            val folderDocId = resolveFolderDocumentId(treeUri, rootId, parentDir(entry.relativePath)) ?: return@mapNotNull null
            LibraryBookCandidate(
                treeUri = treeUri.toString(),
                folderDocId = folderDocId,
                title = entry.name.substringBeforeLast('.'),
                author = unknown,
                audioUris = listOf(entry.uri.toString()),
                standalone = true,
            )
        }
        looseCandidates + foldered.groupBy { groupKey(it.relativePath, bookFolders) }.mapNotNull { (key, entries) ->
            val folderDocId = resolveFolderDocumentId(treeUri, rootId, key) ?: return@mapNotNull null
            val (folderAuthor, folderTitle) = parseFolderAuthorAndTitle(key, rootName)
            LibraryBookCandidate(
                treeUri = treeUri.toString(),
                folderDocId = folderDocId,
                title = folderTitle ?: entries.first().name.substringBeforeLast('.'),
                author = folderAuthor ?: unknown,
                audioUris = entries.map { it.uri.toString() },
            )
        }
    }

    /**
     * Повний імпорт знайденого кандидата: зазвичай одна книга, а для теки з окремими
     * книгами-файлами — кілька.
     */
    suspend fun draftsFromCandidate(
        candidate: LibraryBookCandidate,
        onProgress: (ImportProgress) -> Unit = {},
    ): List<ImportDraft> = withContext(Dispatchers.IO) {
        val treeUri = candidate.treeUri.toUri()
        val treePersisted = access.persist(treeUri)
        onProgress(ImportProgress(scanning = true))
        val audio = mutableListOf<TreeEntry>()
        val images = mutableListOf<TreeEntry>()
        val cues = mutableListOf<TreeEntry>()
        val unplayable = mutableListOf<TreeEntry>()
        collectTree(
            treeUri, candidate.folderDocId, relative = "", depth = 0,
            audio = audio, images = images, cues = cues, unplayable = unplayable,
        )
        if (candidate.standalone) audio.retainAll { it.uri.toString() in candidate.audioUris }
        if (audio.isEmpty()) throw ImportException(emptyFolderMessage(unplayable.isNotEmpty()))
        val ordered = audio.sortedWith { a, b -> naturalCompare(a.relativePath, b.relativePath) }
        val copied = java.util.Collections.synchronizedList(mutableListOf<File>())
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        try {
            val files = readFiles(ordered, treePersisted, copied, ordered.size, done, onProgress, cues)
            if (candidate.standalone) {
                return@withContext listOf(standaloneDraft(ordered.first(), files.flatten(), images))
            }
            splitLooseBooks("", ordered.zip(files)).map { group ->
                if (group.standalone || group.key.isNotEmpty()) {
                    folderDraft(treeUri, candidate.folderDocId, group, images, setOf(""), rootName = null)
                } else {
                    toDraft(group.files.flatMap { it.second }, findBestFolderCover(images)).copy(
                        title = candidate.title,
                        author = candidate.author,
                        sourceTreeUri = candidate.treeUri,
                        sourceFolderDocId = candidate.folderDocId,
                    )
                }
            }
        } catch (e: Throwable) {
            // Не лише скасування: будь-який збій лишив би скопійовані файли без книги.
            copied.forEach { runCatching { it.delete() } }
            throw e
        }
    }

    /**
     * Document id підпапки [relativeKey] від кореня дерева.
     * Порожній ключ — сам корінь (одна книга = обрана тека).
     * Якщо сегмент не знайдено — `null`: краще без авто-скану, ніж скан ширший
     * за теку книги.
     */
    private fun resolveFolderDocumentId(treeUri: Uri, rootId: String, relativeKey: String): String? {
        if (relativeKey.isEmpty()) return rootId
        var docId = rootId
        for (segment in relativeKey.split('/').filter { it.isNotEmpty() }) {
            val child = listChildren(treeUri, docId, relative = "")
                .firstOrNull { it.isDirectory && it.name == segment }
                ?: return null
            docId = runCatching { DocumentsContract.getDocumentId(child.uri) }.getOrNull()
                ?: return null
        }
        return docId
    }

    /**
     * Один запис із SAF-курсора. Усе потрібне (ім'я, MIME, тип) зчитується одним
     * запитом на теку — DocumentFile робив окремий запит на кожну властивість
     * кожного файла, тобто ~4 IPC на файл замість одного на теку.
     */
    private data class TreeEntry(
        val uri: Uri,
        val name: String,
        val mime: String?,
        val isDirectory: Boolean,
        val relativePath: String,
    )

    private fun listChildren(treeUri: Uri, parentDocumentId: String, relative: String): List<TreeEntry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val out = mutableListOf<TreeEntry>()
        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                if (idIdx < 0) return@use
                while (c.moveToNext()) {
                    val docId = c.getString(idIdx) ?: continue
                    val name = (if (nameIdx >= 0) c.getString(nameIdx) else null).orEmpty()
                    val mime = if (mimeIdx >= 0) c.getString(mimeIdx) else null
                    out += TreeEntry(
                        uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                        name = name,
                        mime = mime,
                        isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                        relativePath = if (relative.isEmpty()) name else "$relative/$name",
                    )
                }
            }
        }
        return out
    }

    private fun documentName(treeUri: Uri, documentId: String): String? = runCatching {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
        context.contentResolver.query(
            docUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    private suspend fun collectTree(
        treeUri: Uri,
        documentId: String,
        relative: String,
        depth: Int,
        audio: MutableList<TreeEntry>,
        images: MutableList<TreeEntry>,
        cues: MutableList<TreeEntry>? = null,
        unplayable: MutableList<TreeEntry>? = null,
    ) {
        if (depth > 8) return
        coroutineContext.ensureActive()
        for (entry in listChildren(treeUri, documentId, relative)) {
            coroutineContext.ensureActive()
            // Службове (кошик Android, ресурсні файли macOS, приховані теки) книгою не є.
            if (isJunkName(entry.name)) continue
            when {
                entry.isDirectory -> {
                    val childId = runCatching { DocumentsContract.getDocumentId(entry.uri) }.getOrNull()
                    if (childId != null) {
                        collectTree(treeUri, childId, entry.relativePath, depth + 1, audio, images, cues, unplayable)
                    }
                }
                isUnplayableAudio(entry.name, entry.mime) -> unplayable?.add(entry)
                isAudioMime(entry.mime) || isAudioName(entry.name) -> audio += entry
                isImageMime(entry.mime) || isImageName(entry.name) -> images += entry
                isCueName(entry.name) -> cues?.add(entry)
            }
        }
    }

    /**
     * Глави кожного файла, у порядку [ordered].
     *
     * Метадані читаються паралельно: MediaMetadataRetriever на кожен файл — це
     * основний час імпорту, і послідовно він масштабується лінійно з кількістю розділів.
     * Паралелізм обмежений, бо кожен retriever тримає буфери.
     */
    private suspend fun readFiles(
        ordered: List<TreeEntry>,
        treePersisted: Boolean,
        copied: MutableList<File>,
        total: Int,
        done: java.util.concurrent.atomic.AtomicInteger,
        onProgress: (ImportProgress) -> Unit,
        cues: List<TreeEntry> = emptyList(),
    ): List<List<ImportedChapter>> = coroutineScope {
        val gate = Semaphore(METADATA_PARALLELISM)
        val grants = access.GrantSnapshot()
        // CUE читаємо один раз на теку, а не на кожен аудіофайл.
        val cueByDir = cues.groupBy { parentDir(it.relativePath) }
            .mapValues { (_, entries) -> entries.flatMap { readCueFiles(it) } }
        val audioPerDir = ordered.groupingBy { parentDir(it.relativePath) }.eachCount()
        ordered.map { entry ->
            async(Dispatchers.IO) {
                gate.withPermit {
                    coroutineContext.ensureActive()
                    val resolved = if (treePersisted) {
                        SourceAccess.ResolvedAudio(entry.uri)
                    } else {
                        access.persistOrCopy(entry.uri, entry.name, grants)
                    }
                    resolved.copiedFile?.let { copied += it }
                    val dir = parentDir(entry.relativePath)
                    val cueMarks = cueByDir[dir]?.let { files ->
                        CueParser.tracksFor(files, entry.name, singleAudio = audioPerDir[dir] == 1)
                    }.orEmpty()
                    val chapters = readExpanded(resolved.uri, entry.name, cueMarks)
                    onProgress(ImportProgress(done.incrementAndGet(), total, entry.name))
                    chapters
                }
            }
        }.awaitAll()
    }

    private fun findBestFolderCover(images: List<TreeEntry>): String? {
        if (images.isEmpty()) return null
        val best = images.minByOrNull { entry ->
            val name = entry.name.lowercase()
            when {
                name.contains("cover") -> 0
                name.contains("folder") -> 1
                name.contains("front") -> 2
                name.contains("album") -> 3
                name.contains("art") -> 4
                else -> 10
            }
        } ?: return null
        return best.uri.toString()
    }

    /**
     * Глави в порядку за номером доріжки з тегів, якщо імена файлів порядку не дають
     * (див. [ChapterOrdering]). Глави-діапазони одного файла (m4b, CHAP, CUE) не чіпаємо.
     */
    private fun orderedByTagsIfNeeded(chapters: List<ImportedChapter>): List<ImportedChapter> {
        if (chapters.any { it.startMs != 0L || it.endMs != 0L }) return chapters
        val order = ChapterOrdering.byTags(
            chapters.map { ChapterOrdering.Entry(it.sourceName.ifBlank { it.title }, it.discNumber, it.trackNumber) },
        ) ?: return chapters
        AppLog.d("AudioImporter", "порядок глав за номером доріжки з тегів")
        return order.map { chapters[it] }
    }

    private fun toDraft(
        rawChapters: List<ImportedChapter>,
        folderImageUri: String? = null,
        zipCoverBytes: ByteArray? = null,
    ): ImportDraft {
        if (rawChapters.isEmpty()) throw ImportException(context.forAppLocale().getString(R.string.import_audio_failed))
        val chapters = orderedByTagsIfNeeded(rawChapters)
        val firstChapter = chapters.first()
        // Файл із власними главами називаємо за іменем файла, а не першої глави («Chapter 1»).
        val label = if (firstChapter.endMs > 0L && firstChapter.sourceName.isNotBlank()) {
            chapterTitleOrNumber(firstChapter.sourceName, null)
        } else {
            firstChapter.title
        }
        val defaultUnknown = context.forAppLocale().getString(R.string.unknown_author)
        var author = chapters.mapNotNull { it.metaAuthor }.firstOrNull { it.isNotBlank() }
        val fromTags = !author.isNullOrBlank()
        var title = firstChapter.metaTitle?.takeIf { !it.isNullOrBlank() }

        if (author.isNullOrBlank()) {
            val (fileAuthor, fileTitle) = parseFolderAuthorAndTitle("", label)
            // «01 - Розділ перший» — це номер доріжки, а не автор. Те саме
            // правило, що відрізняє теку-диск від теки-книги: голе число до
            // двох цифр іменем бути не може.
            if (!fileAuthor.isNullOrBlank() && !isDiscFolder(fileAuthor)) {
                author = fileAuthor
                if (title.isNullOrBlank() && !fileTitle.isNullOrBlank()) {
                    title = fileTitle
                }
            }
        }
        if (title.isNullOrBlank()) {
            title = label.substringBeforeLast('.')
        }

        val safeTitle = title.ifBlank { context.forAppLocale().getString(R.string.new_book_title) }
        val safeAuthor = author?.ifBlank { defaultUnknown } ?: defaultUnknown
        return ImportDraft(
            title = safeTitle,
            author = safeAuthor,
            authorFromTags = fromTags,
            chapters = chapters,
            coverFromAudio = firstChapter.uri,
            coverImageUri = folderImageUri,
            coverBytes = zipCoverBytes,
        )
    }

    /**
     * Байти обкладинки — рівно один раз, під час запису книги.
     * Спершу вбудована в перший розділ, потім окремий файл у теці книги або з ZIP-архіву.
     */
    suspend fun loadCover(draft: ImportDraft): ByteArray? = withContext(Dispatchers.IO) {
        draft.coverFromAudio?.let { uri ->
            val embedded = runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri.toUri())
                    retriever.embeddedPicture
                } finally {
                    runCatching { retriever.release() }
                }
            }.getOrNull()
            if (embedded != null) return@withContext embedded
        }
        draft.coverImageUri?.let { uri ->
            val fromUri = runCatching {
                context.contentResolver.openInputStream(uri.toUri())?.use { it.readBytes() }
            }.getOrNull()
            if (fromUri != null) return@withContext fromUri
        }
        draft.coverBytes
    }

    private fun read(uri: Uri, knownName: String? = null): ImportedChapter? {
        val name = knownName?.ifBlank { null } ?: access.displayName(uri) ?: return null
        if (!isAudioName(name) && !isAudioMime(uri)) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            val author = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
            // getEmbeddedPicture() тут свідомо не викликається: обкладинка потрібна
            // одна на книгу, і читається вона окремо в loadCover().
            ImportedChapter(
                title = chapterTitleOrNumber(name, title),
                uri = uri.toString(),
                durationMs = duration,
                metaTitle = album ?: title,
                album = album,
                metaAuthor = author,
                sourceName = name,
                trackNumber = ChapterOrdering.parseNumber(
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER),
                ),
                discNumber = ChapterOrdering.parseNumber(
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER),
                ),
            )
        } catch (_: Exception) {
            ImportedChapter(
                title = chapterTitleOrNumber(name, null),
                uri = uri.toString(),
                durationMs = 0L,
                metaTitle = name.substringBeforeLast('.'),
                metaAuthor = null,
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Глави одного файла: вбудовані (m4b `chpl`, mp3 ID3 `CHAP`) важать більше за
     * CUE поряд із файлом ([cueMarks]) — вони записані в самому файлі й не
     * розходяться з ним. Менше двох глав — це не розбивка, лишаємо файл цілим.
     */
    private fun readExpanded(
        uri: Uri,
        knownName: String? = null,
        cueMarks: List<ChapterMark> = emptyList(),
    ): List<ImportedChapter> {
        val single = read(uri, knownName) ?: return emptyList()
        val name = (knownName ?: access.displayName(uri)).orEmpty().lowercase()
        val ranges = when {
            name.endsWith(".m4b") || name.endsWith(".m4a") || name.endsWith(".mp4") ->
                parseM4bChapters(uri, single.durationMs).ifEmpty { cueRanges(cueMarks, single.durationMs) }
            name.endsWith(".mp3") ->
                parseId3Chapters(uri, single.durationMs).ifEmpty { cueRanges(cueMarks, single.durationMs) }
            else -> cueRanges(cueMarks, single.durationMs)
        }
        if (ranges.size < 2) return listOf(single)
        return ranges.map { (mark, duration) ->
            ImportedChapter(
                title = mark.title,
                uri = uri.toString(),
                durationMs = duration,
                metaTitle = single.metaTitle,
                metaAuthor = single.metaAuthor,
                startMs = mark.startMs,
                endMs = mark.startMs + duration,
                sourceName = single.sourceName,
                album = single.album,
            )
        }
    }

    /** Початок першої глави тягнемо до 0: усе, що до неї, інакше стало б недосяжним. */
    private fun cueRanges(marks: List<ChapterMark>, durationMs: Long): List<Pair<ChapterMark, Long>> {
        if (marks.size < 2) return emptyList()
        val fromZero = listOf(marks.first().copy(startMs = 0L)) + marks.drop(1)
        return Mp4ChapterParser.toRanges(fromZero, durationMs)
    }

    private fun parseId3Chapters(uri: Uri, durationMs: Long): List<Pair<ChapterMark, Long>> {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { raw ->
                // Потоком: обкладинку на мегабайти в теґу перестрибуємо, а не читаємо.
                val marks = Id3ChapterParser.parse(raw.buffered(), MAX_ID3_BYTES) { n ->
                    context.forAppLocale().getString(R.string.chapter_number, n)
                }
                cueRanges(marks, durationMs)
            }.orEmpty()
        }.onFailure { AppLog.w("parseId3Chapters: глави не розібрано", it) }.getOrDefault(emptyList())
    }

    private fun readCueFiles(entry: TreeEntry): List<CueFile> = runCatching {
        val bytes = context.contentResolver.openInputStream(entry.uri)?.use { it.readCapped(MAX_CUE_BYTES) }
            ?: return@runCatching emptyList()
        CueParser.parse(CueParser.decode(bytes)) { n -> context.forAppLocale().getString(R.string.chapter_number, n) }
    }.onFailure { AppLog.w("readCueFiles: CUE не розібрано", it) }.getOrDefault(emptyList())

    private fun java.io.InputStream.readCapped(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        while (out.size() < limit) {
            val n = read(buf, 0, minOf(buf.size, limit - out.size()))
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun parentDir(relativePath: String): String = relativePath.substringBeforeLast('/', "")

    private fun parseM4bChapters(uri: Uri, durationMs: Long): List<Pair<ChapterMark, Long>> {
        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { fis ->
                    val size = pfd.statSize.takeIf { it > 0 } ?: fis.channel.size()
                    val marks = Mp4ChapterParser.parse(fis.channel, size, durationMs) { n ->
                        context.forAppLocale().getString(R.string.chapter_number, n)
                    }
                    Mp4ChapterParser.toRanges(marks, durationMs)
                }
            }.orEmpty()
        }.onFailure { AppLog.w("parseM4bChapters: глави не розібрано", it) }.getOrDefault(emptyList())
    }

    /** Назва глави з локалізованим запасним варіантом, коли ні метадані, ні імʼя файла не дали тексту. */
    private fun chapterTitleOrNumber(fileName: String, metaTitle: String?): String =
        prettyChapterTitle(fileName, metaTitle).ifBlank { context.forAppLocale().getString(R.string.chapter_word) }

    /** Порожня тека й тека лише з непідтримуваними форматами — різні поради слухачу. */
    private fun emptyFolderMessage(onlyUnplayable: Boolean): String =
        context.forAppLocale().getString(
            if (onlyUnplayable) R.string.import_unsupported_format else R.string.import_folder_empty,
        )

    private fun isAudioMime(uri: Uri): Boolean {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: return false
        return isAudioMime(mime)
    }

    companion object {
        /** Ліміт постійних SAF-дозволів системи: 128 до Android 11 (API 30), 512 починаючи з нього. */
        internal fun persistedGrantLimit(sdkInt: Int): Int = if (sdkInt >= 30) 512 else 128

        /** Запас до ліміту, щоб не впертися в нього впритул. */
        private const val GRANT_RESERVE = 8

        /** true — ще можна брати новий постійний дозвіл, не витісняючи старі. */
        internal fun persistedGrantsHaveRoom(count: Int, sdkInt: Int): Boolean =
            count < persistedGrantLimit(sdkInt) - GRANT_RESERVE

        /** Скільки файлів читати одночасно; більше — лише зайва пам'ять під буфери. */
        private const val METADATA_PARALLELISM = 4

        /** Запас понад розмір файла, щоб не заповнити сховище під нуль. */
        internal const val FREE_SPACE_MARGIN = 32L * 1024 * 1024

        private val AUDIO_EXT = setOf("mp3", "m4a", "m4b", "aac", "ogg", "opus", "flac", "wav", "mp4")

        /**
         * Аудіо, якого ExoPlayer без додаткових розширень не відтворює: WMA/ASF, APE, WavPack,
         * MIDI, RealAudio, DSD, Musepack. Раніше `wma` стояло серед аудіо, а будь-який
         * MIME «audio/…» приймався як аудіо, — і такі файли ставали главами, які не грають.
         */
        private val UNPLAYABLE_EXT = setOf("wma", "asf", "ape", "wv", "mid", "midi", "ra", "rm", "dsf", "dff", "mpc")
        private val UNPLAYABLE_MIME = setOf(
            "audio/x-ms-wma", "video/x-ms-asf", "audio/x-ape", "audio/ape", "audio/x-wavpack",
            "audio/midi", "audio/x-midi", "audio/sp-midi", "audio/x-pn-realaudio", "audio/vnd.rn-realaudio",
            "audio/x-musepack", "audio/x-dsf", "audio/x-dff",
        )

        fun isUnplayableAudio(name: String?, mime: String?): Boolean =
            name?.substringAfterLast('.', "")?.lowercase() in UNPLAYABLE_EXT ||
                mime?.lowercase() in UNPLAYABLE_MIME
        private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "bmp")

        fun isImageMime(mime: String?): Boolean {
            mime ?: return false
            return mime.startsWith("image/")
        }

        fun isImageName(name: String): Boolean {
            val ext = name.substringAfterLast('.', "").lowercase()
            return ext in IMAGE_EXT
        }

        /**
         * Службовий запис, який ніколи не буває частиною книги: усе, що починається з
         * крапки (`.trashed-<час>-імʼя.mp3` — кошик Android, де видалені файли лежать ще
         * 30 днів; `._01.mp3` — ресурсні копії macOS на флешках і в архівах; `.thumbnails`),
         * і тека `__MACOSX`. Без цього кошик давав у книзі «примарні» глави, а `__MACOSX`
         * із Mac-архіву — цілу фальшиву книгу.
         */
        fun isJunkName(name: String): Boolean =
            name.startsWith('.') || name.equals("__MACOSX", ignoreCase = true)

        /** Те саме для шляху «a/b/c.mp3»: службовим вважається шлях, у якому службовий хоч один сегмент. */
        fun isJunkPath(path: String): Boolean =
            path.replace('\\', '/').split('/').any { it.isNotEmpty() && isJunkName(it) }

        /**
         * Підпапка-диск (CD1, Диск 2, Part 3, «Глава 4», «01»), а не окрема книга.
         *
         * Голі числа — лише до двох цифр: «01» це диск, «1984» — назва книги.
         */
        private val DISC_FOLDER = Regex(
            """^(?:(?:cd|disc|disk|part|vol|volume|chapter|диск|частина|часть|том|глава|розділ|раздел)[\s._-]*\d+|\d{1,2})$""",
        )

        fun isDiscFolder(name: String): Boolean = DISC_FOLDER.matches(name.trim().lowercase())

        /**
         * Теки-книги в дереві відносних шляхів аудіо.
         *
         * Порожній ключ — книга це вся обрана тека. Інакше ключ = шлях до теки
         * книги від кореня вибору («Автор/Місто»).
         */
        fun findBookFolders(audioRelativePaths: List<String>): Set<String> {
            if (audioRelativePaths.isEmpty()) return emptySet()
            val out = linkedSetOf<String>()
            collectBookFolders("", audioRelativePaths, 0, out)
            return out
        }

        private fun collectBookFolders(
            prefix: String,
            paths: List<String>,
            depth: Int,
            out: MutableSet<String>,
        ) {
            if (depth > 8) {
                if (paths.any { it == prefix || prefix.isEmpty() || it.startsWith("$prefix/") }) {
                    out += prefix
                }
                return
            }
            val relative = if (prefix.isEmpty()) {
                paths
            } else {
                val head = "$prefix/"
                paths.mapNotNull { path ->
                    when {
                        path.startsWith(head) -> path.removePrefix(head)
                        else -> null
                    }
                }
            }
            val hasDirectAudio = relative.any { it.isNotEmpty() && !it.contains('/') }
            val childNames = relative.mapNotNull { rel ->
                rel.substringBefore('/').takeIf { it.isNotEmpty() && it != rel }
            }.toSet()
            // Два диски й більше — це одна книга, навіть якщо поряд лежить «Бонус»/«Extras»:
            // інакше CD1, CD2 і бонус ставали трьома окремими книгами. Один диск поряд з іншою
            // текою лишаємо за старим правилом: це може бути й бібліотека з теками-числами.
            val discChildren = childNames.count { isDiscFolder(it) }
            when {
                hasDirectAudio -> out += prefix
                childNames.isNotEmpty() && childNames.all { isDiscFolder(it) } -> out += prefix
                discChildren >= 2 -> out += prefix
                else -> childNames.forEach { child ->
                    val childPrefix = if (prefix.isEmpty()) child else "$prefix/$child"
                    collectBookFolders(childPrefix, paths, depth + 1, out)
                }
            }
        }

        /**
         * До якої книги належить файл. Найдовший ключ-префікс: обкладинка в
         * «Автор/Місто/cover.jpg» не має впасти в «Автор», якщо книга — «Автор/Місто».
         */
        fun groupKey(relativePath: String, bookFolders: Set<String>): String {
            val matches = bookFolders.filter { key ->
                key.isEmpty() || relativePath == key || relativePath.startsWith("$key/")
            }
            return matches.maxByOrNull { it.length } ?: ""
        }

        /**
         * Теки-предки книги, від найближчої до кореня вибору, під якими ця книга — єдина.
         * Лише з них можна позичити обкладинку: «Автор/cover.jpg» над єдиною
         * «Автор/Назва» — так; корінь бібліотеки на 30 книг чи сусідня тека без
         * аудіо — ні.
         */
        fun soleBookAncestors(bookKey: String, bookFolders: Set<String>): List<String> {
            if (bookKey.isEmpty()) return emptyList()
            val out = mutableListOf<String>()
            var dir = bookKey.substringBeforeLast('/', "")
            while (true) {
                val booksUnder = bookFolders.count { f ->
                    dir.isEmpty() || f == dir || f.startsWith("$dir/")
                }
                if (booksUnder != 1) break
                out += dir
                if (dir.isEmpty()) break
                dir = dir.substringBeforeLast('/', "")
            }
            return out
        }

        /** Назва на полиці — імʼя теки книги, не весь шлях «Жанр/Автор/Назва». */
        fun bookFolderTitle(bookFolder: String, selectedFolderName: String?): String? =
            bookFolder.substringAfterLast('/').ifBlank { selectedFolderName }.orEmpty()
                .ifBlank { null }

        /**
         * Розбір «Автор - Назва» (або «Автор — Назва») з імені теки чи відносного шляху.
         *
         *  - «Шевченко - Кобзар» -> ("Шевченко", "Кобзар")
         *  - «Підмогильний/Місто» -> ("Підмогильний", "Місто")
         *  - «Кобзар» -> (null, "Кобзар")
         */
        fun parseFolderAuthorAndTitle(
            bookFolder: String,
            selectedFolderName: String?,
        ): Pair<String?, String?> {
            val rawName = bookFolderTitle(bookFolder, selectedFolderName) ?: return null to null
            // Розширення знімаємо лише справжнє аудіо: імʼя теки з крапкою («H. G. Wells -
            // The Time Machine», «Том 2. Назва») не має втрачати все після останньої крапки.
            val cleanName = if (isAudioName(rawName)) rawName.substringBeforeLast('.') else rawName
            val parts = cleanName.split(Regex("""\s+[-–—]\s+"""), limit = 2)
            if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                return parts[0].trim() to parts[1].trim()
            }
            if (bookFolder.contains('/')) {
                val segments = bookFolder.split('/').filter { it.isNotBlank() && !isDiscFolder(it) }
                if (segments.size >= 2) {
                    val authorGuess = segments[segments.size - 2].trim()
                    val titleGuess = segments.last().trim()
                    if (authorGuess.isNotBlank() && titleGuess.isNotBlank()) {
                        return authorGuess to titleGuess
                    }
                }
            }
            return null to cleanName
        }

        /**
         * Чи лежить документ усередині збереженого дерева.
         *
         * Саме цього бракувало: дозвіл беруть на дерево, а URI кожного документа
         * всередині нього інший, тож пряме порівняння давало false — і імпорт папки
         * копіював кожен файл у сховище застосунку.
         */
        fun belongsToTree(documentUri: Uri, treeUri: Uri): Boolean {
            if (documentUri.authority != treeUri.authority) return false
            val documentTreeId = runCatching {
                DocumentsContract.getTreeDocumentId(documentUri)
            }.getOrNull() ?: return false
            val grantedTreeId = runCatching {
                DocumentsContract.getTreeDocumentId(treeUri)
            }.getOrNull() ?: return false
            return documentTreeId == grantedTreeId
        }

        fun isAudioMime(mime: String?): Boolean {

            mime ?: return false
            return mime.startsWith("audio/") || mime == "application/ogg"
        }

        fun isCueName(name: String): Boolean = name.substringAfterLast('.', "").equals("cue", ignoreCase = true)

        private val ZIP_MIME = setOf("application/zip", "application/x-zip-compressed", "application/x-zip")

        private const val MAX_ID3_BYTES = 16 * 1024 * 1024
        private const val MAX_CUE_BYTES = 1024 * 1024

        fun isAudioName(name: String): Boolean {
            val ext = name.substringAfterLast('.', "").lowercase()
            return ext in AUDIO_EXT
        }

        /** Порожній результат означає «назви немає» — підпис підбирає викликач. */
        fun prettyChapterTitle(fileName: String, metaTitle: String?): String {
            val fromFile = fileName.substringBeforeLast('.')
                .replace('_', ' ')
                .replace(Regex("\\s+"), " ")
                .trim()
            val meta = metaTitle?.trim().orEmpty()
            return if (meta.isNotEmpty() && meta.length <= 80) meta else fromFile
        }

        fun naturalCompare(a: String, b: String): Int {
            val chunk = Regex("\\d+|\\D+")
            val pa = chunk.findAll(a.lowercase()).map { it.value }.toList()
            val pb = chunk.findAll(b.lowercase()).map { it.value }.toList()
            val n = minOf(pa.size, pb.size)
            for (i in 0 until n) {
                val ca = pa[i]
                val cb = pb[i]
                val na = ca.toLongOrNull()
                val nb = cb.toLongOrNull()
                val cmp = if (na != null && nb != null) na.compareTo(nb) else ca.compareTo(cb)
                if (cmp != 0) return cmp
            }
            return pa.size.compareTo(pb.size)
        }
    }
}

fun newId(): String = UUID.randomUUID().toString()

package ua.nichnyk.listen.data

import ua.nichnyk.listen.forAppLocale
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.util.UUID
import ua.nichnyk.listen.AppLog
import ua.nichnyk.listen.R

/**
 * Доступ до вибраних файлів: постійні SAF-дозволи, копіювання у сховище застосунку,
 * вільне місце. Виділено з [AudioImporter]; поведінка та сама.
 */
internal class SourceAccess(private val context: Context) {

    internal data class ResolvedAudio(val uri: Uri, val copiedFile: File? = null)

    /**
     * Знімок постійних SAF-дозволів на час одного імпорту. `persistedUriPermissions` —
     * IPC до системи, а раніше його читали двічі на кожен файл (persist + isPersisted):
     * на архіві чи теці зі сотнями файлів це сотні зайвих викликів. Тепер список
     * читається один раз, а нові дозволи дописуються локально. Доступ із кількох
     * потоків (readChapters) серіалізовано.
     */
    inner class GrantSnapshot {
        private var readUris: MutableList<Uri>? = null
        private var total = 0

        @Synchronized
        private fun ensureLoaded() {
            if (readUris != null) return
            val all = runCatching { context.contentResolver.persistedUriPermissions }
                .getOrDefault(emptyList())
            total = all.size
            readUris = all.filter { it.isReadPermission }.map { it.uri }.toMutableList()
        }

        @Synchronized
        fun count(): Int {
            ensureLoaded()
            return total
        }

        @Synchronized
        fun hasRead(uri: Uri): Boolean {
            ensureLoaded()
            return readUris!!.any { it == uri }
        }

        /** Документ усередині збереженого дерева доступний разом із деревом. */
        @Synchronized
        fun coveredByTree(uri: Uri): Boolean {
            ensureLoaded()
            return readUris!!.any { AudioImporter.belongsToTree(uri, it) }
        }

        @Synchronized
        fun recordGranted(uri: Uri) {
            ensureLoaded()
            if (readUris!!.none { it == uri }) {
                readUris!!.add(uri)
                total++
            }
        }
    }

    fun persistOrCopy(
        uri: Uri,
        originalName: String = "",
        grants: GrantSnapshot = GrantSnapshot(),
    ): ResolvedAudio {
        // file:// постійного дозволу не має й не потребує. Раніше для кожного такого файла
        // (а це всі розпаковані з ZIP) ішов виклик до системи, що кидав SecurityException,
        // і в лог писався цілий стек: на архіві зі сотнею файлів — сотня зайвих викликів.
        if (uri.scheme == "file") return ResolvedAudio(uri)
        persist(uri, grants)
        if (isPersisted(uri, grants)) return ResolvedAudio(uri)
        return copyToLocal(uri, originalName)
    }

    fun isPersisted(uri: Uri, grants: GrantSnapshot): Boolean {
        if (grants.hasRead(uri)) return true
        // Документ усередині збереженого дерева доступний разом із деревом,
        // хоча його URI не збігається із записаним дозволом. Без цієї перевірки
        // кожен такий файл дарма копіювався у сховище застосунку.
        return grants.coveredByTree(uri)
    }

    fun copyToLocal(uri: Uri, originalName: String): ResolvedAudio {
        val rawName = originalName.ifBlank { displayName(uri) ?: "audio" }
        // Розширення йде в ім'я файла: лишаємо лише латиницю й цифри та обмежуємо довжину.
        val ext = rawName.substringAfterLast('.', "mp3").lowercase()
            .filter { it in 'a'..'z' || it in '0'..'9' }
            .take(8)
            .ifBlank { "mp3" }
        val stem = rawName.substringBeforeLast('.')
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .take(60)
            .ifBlank { "audio" }
        val dir = File(context.filesDir, "imports").apply { mkdirs() }
        // Файли з ACTION_SEND часто не дають постійного дозволу, тож їх доводиться копіювати.
        // Аудіокнига буває на гігабайти: без цієї перевірки копіювання мовчки заповнювало
        // сховище й падало посеред процесу, лишаючи по собі обрізаний файл.
        val needed = sourceSize(uri)
        if (needed > 0L && availableSpace(dir) < needed + AudioImporter.FREE_SPACE_MARGIN) {
            throw ImportException(context.forAppLocale().getString(R.string.import_no_space))
        }
        val dest = File(dir, "${UUID.randomUUID()}_$stem.$ext")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { input.copyTo(it) }
            } ?: throw ImportException(context.forAppLocale().getString(R.string.import_file_failed))
        } catch (e: Throwable) {
            // Обрізаний файл гірший за його відсутність: він пройде як «розділ» і зламає книгу.
            dest.delete()
            throw e
        }
        return ResolvedAudio(dest.toUri(), dest)
    }

    /**
     * Скільки місця реально доступно. StorageManager враховує кеш, який система готова
     * звільнити, тому usableSpace тут — лише запасний варіант: інакше імпорт відмовляв би
     * на пристрої, де місце є, просто зайняте чужими кешами.
     */
    fun availableSpace(dir: File): Long = runCatching {
        val storage = context.getSystemService(StorageManager::class.java)
        val uuid = storage.getUuidForPath(dir)
        storage.getAllocatableBytes(uuid)
    }.getOrElse { dir.usableSpace }

    /** Розмір джерела; 0 — невідомий (тоді перевірку місця пропускаємо). */
    fun sourceSize(uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.SIZE)
            if (c.moveToFirst() && idx >= 0 && !c.isNull(idx)) return@runCatching c.getLong(idx)
        }
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }?.takeIf { it > 0 } ?: 0L
    }.getOrDefault(0L)

    /** true — дозвіл збережено, отже копіювати файл не потрібно. */
    fun persist(uri: Uri, grants: GrantSnapshot = GrantSnapshot()): Boolean {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        // Система тримає обмежену кількість постійних дозволів (128 до Android 11,
        // 512 далі) і при переповненні мовчки відкликає найстаріші — тобто давно
        // імпортовані книги раптом втрачали б файли. Біля межі нових дозволів не
        // беремо: повертаємо false, і викликач копіює файл у памʼять застосунку.
        // Старі дозволи не чіпаємо — не можна ризикувати доступом до наявних книг.
        if (grants.hasRead(uri)) return true
        val count = grants.count()
        if (!AudioImporter.persistedGrantsHaveRoom(count, android.os.Build.VERSION.SDK_INT)) {
            AppLog.w("AudioImporter.persist: $count постійних дозволів, ліміт майже вичерпано — копіюємо файл")
            return false
        }
        return runCatching {
            context.contentResolver.takePersistableUriPermission(uri, flags)
            // Виклик міг пройти без винятку, а дозвіл система не зберегла (провайдер без
            // підтримки постійних дозволів): перевіряємо, що він справді з'явився, інакше
            // викликач скопіює файл. Один IPC на новий дозвіл, не на кожен файл.
            val present = context.contentResolver.persistedUriPermissions
                .any { it.uri == uri && it.isReadPermission }
            if (present) grants.recordGranted(uri) else AppLog.w("AudioImporter.persist: дозвіл не з'явився після take — копіюємо файл")
            present
        }.onFailure {
            // Не помилка сама по собі: ACTION_SEND часто не дає постійного дозволу,
            // і тоді файл доведеться копіювати. Але саме звідси ростуть скарги
            // «книга зникла після перезавантаження», тож слід має лишатися.
            AppLog.w("AudioImporter.persist: постійний дозвіл не видано", it)
        }.getOrDefault(false)
    }

    fun displayName(uri: Uri): String? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx)
                }
            }
        }
        if (runCatching { DocumentsContract.isDocumentUri(context, uri) }.getOrDefault(false)) {
            return runCatching { DocumentFile.fromSingleUri(context, uri)?.name }.getOrNull()
        }
        return uri.lastPathSegment
    }
}

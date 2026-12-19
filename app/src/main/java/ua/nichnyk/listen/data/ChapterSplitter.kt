package ua.nichnyk.listen.data

import android.content.Context
import androidx.room.withTransaction
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Застосування й скасування розбиття книги на глави (автоглави за паузами).
 *
 * Нові глави — звичайні [ChapterEntity] на тому самому файлі з `startMs`/`endMs`, тож схема БД
 * не змінюється. Позиція й закладки переносяться за абсолютним часом від початку книги.
 * Оригінальні глави до першого розбиття зберігаються у `filesDir/chapter_originals/<bookId>.json`
 * для скидання; повторне розбиття цей знімок не затирає.
 */
class ChapterSplitter(
    private val context: Context,
    private val db: ListenDatabase,
) {
    private val dao = db.library()

    private fun snapshotFile(bookId: String) = snapshotFile(context, bookId)

    /** true, якщо є знімок оригінальних глав, до яких можна повернутися. */
    fun canReset(bookId: String): Boolean = snapshotFile(bookId).exists()

    /**
     * Розрізає глави книги за [cuts] (id глави → точки розрізу в мс від її початку).
     * @return нові глави або null, якщо книги немає чи розрізів немає
     */
    suspend fun apply(
        bookId: String,
        cuts: Map<String, List<Long>>,
        titleOf: (Int) -> String,
    ): List<ChapterEntity>? {
        val book = dao.getBook(bookId) ?: return null
        val old = book.chapters.sortedBy { it.index }
        val updated = ChapterRestructure.split(old, cuts, { UUID.randomUUID().toString() }, titleOf)
        if (updated.size == old.size) return null
        writeSnapshotIfAbsent(bookId, old)
        replace(book, updated)
        return updated
    }

    /** Повертає оригінальні глави зі знімка. false — знімка немає. */
    suspend fun reset(bookId: String): Boolean {
        val book = dao.getBook(bookId) ?: return false
        val original = readSnapshot(bookId) ?: return false
        replace(book, original)
        withContext(Dispatchers.IO) { snapshotFile(bookId).delete() }
        return true
    }

    private suspend fun replace(book: BookWithChapters, updated: List<ChapterEntity>) {
        val old = book.chapters.sortedBy { it.index }
        val sorted = updated.sortedBy { it.index }
        db.withTransaction {
            val bookmarks = dao.getBookmarksOfBook(book.book.id)
            dao.deleteChaptersOfBook(book.book.id)
            dao.upsertChapters(sorted)
            for (bm in bookmarks) {
                val (chapterId, pos) = ChapterRestructure.remapBookmark(old, sorted, bm.chapterId, bm.positionMs)
                val title = sorted.firstOrNull { it.id == chapterId }?.title ?: bm.chapterTitle
                dao.updateBookmarkPlace(bm.id, chapterId, title, pos)
            }
            val (index, pos) = ChapterRestructure.remap(
                from = old,
                to = sorted,
                index = book.book.currentChapterIndex,
                positionMs = book.book.positionMs,
            )
            dao.updateProgress(
                bookId = book.book.id,
                chapterIndex = index,
                positionMs = pos,
                lastPlayedAt = null,
                durationHint = book.book.durationMs,
                speed = book.book.playbackSpeed,
                completed = null,
                now = System.currentTimeMillis(),
            )
            dao.recomputeBookDuration(book.book.id)
        }
    }

    private suspend fun writeSnapshotIfAbsent(bookId: String, chapters: List<ChapterEntity>) =
        withContext(Dispatchers.IO) {
            val file = snapshotFile(bookId)
            if (file.exists()) return@withContext
            file.parentFile?.mkdirs()
            val arr = JSONArray()
            for (c in chapters) {
                arr.put(
                    JSONObject()
                        .put("id", c.id).put("index", c.index).put("title", c.title)
                        .put("uri", c.uri).put("durationMs", c.durationMs)
                        .put("startMs", c.startMs).put("endMs", c.endMs),
                )
            }
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(file)) {
                file.writeText(arr.toString())
                tmp.delete()
            }
        }

    private suspend fun readSnapshot(bookId: String): List<ChapterEntity>? = withContext(Dispatchers.IO) {
        val file = snapshotFile(bookId)
        if (!file.exists()) return@withContext null
        runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                ChapterEntity(
                    id = o.getString("id"),
                    bookId = bookId,
                    index = o.getInt("index"),
                    title = o.getString("title"),
                    uri = o.getString("uri"),
                    durationMs = o.getLong("durationMs"),
                    startMs = o.optLong("startMs", 0L),
                    endMs = o.optLong("endMs", 0L),
                )
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    companion object {
        private const val SNAPSHOT_DIR = "chapter_originals"

        private fun snapshotFile(context: Context, bookId: String) =
            File(File(context.filesDir, SNAPSHOT_DIR), "$bookId.json")

        /** Прибирає знімок оригінальних глав разом із книгою. */
        fun deleteSnapshot(context: Context, bookId: String) {
            runCatching { snapshotFile(context, bookId).delete() }
        }
    }
}

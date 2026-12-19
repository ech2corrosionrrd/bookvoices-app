package ua.nichnyk.listen.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update as updateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ua.nichnyk.listen.AppLog
import ua.nichnyk.listen.data.BookWithChapters
import ua.nichnyk.listen.data.LibraryRepository

/**
 * Черга «Далі»: зміни стану через [QueueOps] і серіалізоване збереження в базу.
 *
 * Виділено з [PlayerManager]; пише в той самий [state]. Автоперехід після кінця
 * книги лишається в слухачі плеєра й питає [QueueOps.nextAfterEnd].
 */
internal class PlaybackQueue(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<PlayerUiState>,
    private val repo: LibraryRepository,
) {
    private val queueSaveMutex = Mutex()

    /** Остання черга, успішно записана в базу; доступ лише під [queueSaveMutex]. */
    private var lastSavedQueueIds: List<String>? = null

    fun add(book: BookWithChapters) {
        update { queue -> QueueOps.add(queue, book, state.value.book?.book?.id) { it.book.id } }
    }

    fun remove(bookId: String) {
        update { queue -> QueueOps.remove(queue, bookId) { it.book.id } }
    }

    fun move(fromIndex: Int, toIndex: Int) {
        update { queue -> QueueOps.move(queue, fromIndex, toIndex) }
    }

    fun clear() {
        update { emptyList() }
    }

    /**
     * Єдиний шлях зміни черги: оновити стан і одразу відкласти новий порядок на диск.
     *
     * Раніше черга жила лише в PlayerUiState, а систему ніщо не тримає від того, щоб
     * прибрати процес застосунку на паузі — і список «далі» зникав, нічого не сказавши.
     */
    private fun update(transform: (List<BookWithChapters>) -> List<BookWithChapters>) {
        val before = state.value.queue.map { it.book.id }
        state.updateFlow { s -> s.copy(queue = transform(s.queue)) }
        val after = state.value.queue.map { it.book.id }
        if (before == after) return
        scope.launch {
            // Збереження серіалізоване, а пишемо актуальну чергу на момент запису, а не
            // знімок виклику: раніше окремі корутини могли завершитися в іншому порядку,
            // і в базі лишалася стара черга.
            queueSaveMutex.withLock {
                val latest = state.value.queue.map { it.book.id }
                // Склеювання: при швидких перетягуваннях у мʼютекса стоїть десяток
                // корутин, і всі, крім першої, бачать уже записаний актуальний стан.
                if (latest == lastSavedQueueIds) return@withLock
                runCatching { repo.saveQueue(latest) }
                    .onSuccess { lastSavedQueueIds = latest }
                    .onFailure { AppLog.w("PlayerManager: черга не збереглася", it) }
            }
        }
    }

    /** Відновлює чергу з бази при старті процесу. Викликається один раз із initialize(). */
    suspend fun restore() {
        if (state.value.queue.isNotEmpty()) return
        val saved = runCatching { repo.loadQueue() }.getOrNull().orEmpty()
        if (saved.isEmpty()) return
        state.updateFlow { s -> if (s.queue.isEmpty()) s.copy(queue = saved) else s }
    }

    /**
     * Безумовно перечитує чергу з бази.
     *
     * Потрібне відновленню з бекапу: воно міняє queue_items повз плеєр, і копія
     * в памʼяті після цього описує вже неіснуючі книги.
     */
    suspend fun reload() {
        val saved = runCatching { repo.loadQueue() }.getOrNull().orEmpty()
        state.updateFlow { it.copy(queue = saved) }
    }

    /**
     * Черга, а не полиця: [add] — це стан самого плеєра, тому пакетний
     * варіант лишається тут. Закріплення, серія, мітки й видалення книг поїхали
     * з цього класу до тих, хто ними й розпоряджається, — ViewModel і репозиторій.
     */
    fun addAll(books: List<BookWithChapters>) {
        update { queue -> QueueOps.addAll(queue, books, state.value.book?.book?.id) { it.book.id } }
    }
}

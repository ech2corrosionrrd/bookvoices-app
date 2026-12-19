package ua.nichnyk.listen.playback

import androidx.media3.common.Player
import androidx.media3.session.MediaController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import ua.nichnyk.listen.data.LibraryRepository

/**
 * Облік прослуховування й збереження позиції.
 *
 * Виділено з [PlayerManager]. `playbackStarted` лишається в менеджері (його читають
 * prepare і тікер) і приходить лямбдою. Інваріанти: книгу, лише підвантажену при
 * старті, не чіпаємо; перемотка на паузі зберігає місце, але не оновлює `lastPlayedAt`.
 */
internal class ProgressRecorder(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<PlayerUiState>,
    private val repo: LibraryRepository,
    private val liveController: () -> MediaController?,
    private val playbackStarted: () -> Boolean,
) {
    private var lastPersistedPositionMs = -1L
    private var lastPersistedChapterIndex = -1
    private var pendingListenMs = 0L

    /** Додає прослухане за тик; скидає пачку в БД, коли набралося [flushAtMs]. */
    fun addListened(elapsedMs: Long) {
        pendingListenMs += elapsedMs
    }

    fun flushIfDue(flushAtMs: Long) {
        if (pendingListenMs >= flushAtMs) flush()
    }

    /** Нова книга чи перепідготовка: наступна позиція має записатися безумовно. */
    fun resetPersisted() {
        lastPersistedPositionMs = -1L
        lastPersistedChapterIndex = -1
    }

    /** Повна зупинка: заодно відкидає ще не записану пачку статистики. */
    fun resetAll() {
        resetPersisted()
        pendingListenMs = 0L
    }

    /** Статистику прослуховування накопичуємо в памʼяті й пишемо пачками, а не 150 разів на хвилину. */
    fun flush() {
        val delta = pendingListenMs
        if (delta <= 0L) return
        pendingListenMs = 0L
        val book = state.value.book
        val bookId = book?.book?.id
        val bookTitle = book?.book?.title
        val author = book?.book?.author
        scope.launch {
            runCatching {
                repo.recordListening(
                    deltaMs = delta,
                    bookId = bookId,
                    bookTitle = bookTitle,
                    author = author,
                )
            }
        }
    }

    fun persist(force: Boolean = false, afterSeek: Boolean = false) {
        // Книгу, яку лише підвантажили при старті додатка, не чіпаємо взагалі:
        // інакше вона вічно висіла б угорі полиці й у фільтрі «слухаю».
        // Свідома перемотка — виняток: місце зберігаємо, але полицю не піднімаємо.
        if (!playbackStarted() && !afterSeek) return
        val s = state.value
        val book = s.book ?: return
        val c = liveController() ?: return
        val ended = !c.hasNextMediaItem() && c.playbackState == Player.STATE_ENDED
        val changed = s.positionMs != lastPersistedPositionMs || s.chapterIndex != lastPersistedChapterIndex
        if (!force && !changed) return
        lastPersistedPositionMs = s.positionMs
        lastPersistedChapterIndex = s.chapterIndex
        scope.launch {
            runCatching {
                repo.saveProgress(
                    bookId = book.book.id,
                    chapterIndex = s.chapterIndex,
                    positionMs = s.positionMs,
                    durationHint = book.book.durationMs,
                    speed = s.speed,
                    // null = не чіпати позначку «завершено»: знімати її має лише реальний перезапуск книги.
                    completed = if (ended) true else null,
                    // «Востаннє грали» — це про звук, а не про дотик до смужки: від нього рахується
                    // розумний відкат після паузи. Перемотка на паузі місце зберігає, а час не чіпає.
                    touchLastPlayed = playbackStarted() && !afterSeek,
                )
            }
        }
    }
}

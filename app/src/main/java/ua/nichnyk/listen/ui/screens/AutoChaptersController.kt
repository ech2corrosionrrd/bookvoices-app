package ua.nichnyk.listen.ui.screens

import android.app.Application
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import ua.nichnyk.listen.AppLog
import ua.nichnyk.listen.R
import ua.nichnyk.listen.data.AutoChaptersLogic
import ua.nichnyk.listen.data.AutoChaptersParams
import ua.nichnyk.listen.data.AutoChaptersSummary
import ua.nichnyk.listen.data.BookWithChapters
import ua.nichnyk.listen.data.ChapterSplitter
import ua.nichnyk.listen.data.PcmEnvelopeReader
import ua.nichnyk.listen.data.UserPrefs
import ua.nichnyk.listen.forAppLocale
import ua.nichnyk.listen.playback.PlayerManager

/** Стан листка «Автоглави за паузами». */
sealed interface AutoChaptersUi {
    data object Hidden : AutoChaptersUi
    data class Analyzing(val progress: Float) : AutoChaptersUi
    data class Preview(val params: AutoChaptersParams, val summary: AutoChaptersSummary?) : AutoChaptersUi
    data object Applying : AutoChaptersUi
}

/**
 * Автоглави за паузами: аналіз звуку, попередній перегляд, застосування й скидання.
 *
 * Аналіз іде один раз, обвідні гучності лишаються в пам'яті, тож повзунки параметрів
 * перераховують підсумок миттєво. Pro перевіряється при запуску й повторно при застосуванні;
 * скидання безкоштовне, бо глави — це дані слухача. Аналіз живе в області видимості
 * екрана книги: вихід з екрана його скасовує, у БД до застосування нічого не змінюється.
 */
class AutoChaptersController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val bookId: String,
    private val prefs: UserPrefs,
    private val player: PlayerManager,
    private val splitter: ChapterSplitter,
    private val messages: SendChannel<String>,
) {
    private val reader = PcmEnvelopeReader(app)
    private val _ui = MutableStateFlow<AutoChaptersUi>(AutoChaptersUi.Hidden)
    val ui: StateFlow<AutoChaptersUi> = _ui.asStateFlow()

    private var job: Job? = null
    private var chapters: List<ua.nichnyk.listen.data.ChapterEntity> = emptyList()
    private var envelopes: Map<String, FloatArray> = emptyMap()

    /** true, якщо є знімок оригінальних глав (книгу вже розбивали). */
    fun canReset(): Boolean = splitter.canReset(bookId)

    fun start(book: BookWithChapters) {
        if (job?.isActive == true) return
        job = scope.launch {
            if (!prefs.settings.first().isPro) return@launch
            val list = book.chapters.sortedBy { it.index }
            if (list.isEmpty()) return@launch
            _ui.value = AutoChaptersUi.Analyzing(0f)
            val total = list.sumOf { it.durationMs }.coerceAtLeast(1L)
            var doneMs = 0L
            val result = mutableMapOf<String, FloatArray>()
            try {
                for (ch in list) {
                    val (from, to) = AutoChaptersLogic.rangeOf(ch)
                    val base = doneMs
                    val env = reader.read(android.net.Uri.parse(ch.uri), from, to) { p ->
                        _ui.value = AutoChaptersUi.Analyzing(((base + p * ch.durationMs) / total).coerceIn(0f, 1f))
                    }
                    if (env == null) {
                        fail(R.string.auto_chapters_failed)
                        return@launch
                    }
                    result[ch.id] = env
                    doneMs += ch.durationMs
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.w("AutoChapters: аналіз не вдався", e)
                fail(R.string.auto_chapters_failed)
                return@launch
            }
            chapters = list
            envelopes = result
            publishPreview(AutoChaptersParams())
        }
    }

    fun setParams(params: AutoChaptersParams) {
        if (_ui.value is AutoChaptersUi.Preview) publishPreview(params)
    }

    private fun publishPreview(params: AutoChaptersParams) {
        val cuts = AutoChaptersLogic.cuts(envelopes, params)
        _ui.value = AutoChaptersUi.Preview(params, AutoChaptersLogic.summarize(chapters, cuts))
    }

    fun apply() {
        val preview = _ui.value as? AutoChaptersUi.Preview ?: return
        if (preview.summary == null) return
        job = scope.launch {
            if (!prefs.settings.first().isPro) return@launch
            _ui.value = AutoChaptersUi.Applying
            val cuts = AutoChaptersLogic.cuts(envelopes, preview.params)
            val ctx = app.forAppLocale()
            val applied = try {
                player.restructuring(bookId) {
                    splitter.apply(bookId, cuts) { n -> ctx.getString(R.string.chapter_number, n) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.w("AutoChapters: не вдалося застосувати", e)
                null
            }
            envelopes = emptyMap()
            _ui.value = AutoChaptersUi.Hidden
            messages.trySend(
                if (applied != null) ctx.getString(R.string.auto_chapters_done, applied.size)
                else ctx.getString(R.string.auto_chapters_failed),
            )
        }
    }

    /** Повертає початкові глави; безкоштовно. */
    fun reset() {
        job = scope.launch {
            val ctx = app.forAppLocale()
            val ok = try {
                player.restructuring(bookId) { if (splitter.reset(bookId)) true else null } == true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.w("AutoChapters: скидання не вдалося", e)
                false
            }
            messages.trySend(ctx.getString(if (ok) R.string.auto_chapters_reset_done else R.string.auto_chapters_failed))
        }
    }

    fun dismiss() {
        job?.cancel()
        envelopes = emptyMap()
        _ui.update { AutoChaptersUi.Hidden }
    }

    private fun fail(res: Int) {
        _ui.value = AutoChaptersUi.Hidden
        messages.trySend(app.forAppLocale().getString(res))
    }
}

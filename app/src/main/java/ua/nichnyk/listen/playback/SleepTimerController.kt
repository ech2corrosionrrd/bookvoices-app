package ua.nichnyk.listen.playback

import androidx.media3.common.Player
import androidx.media3.session.MediaController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ua.nichnyk.listen.data.UserSettings

/**
 * Таймер сну: хвилинний, «до кінця глави» і «до кінця книги», згасання гучності,
 * нічний розклад і струшування в пільговому вікні після спрацювання.
 *
 * Виділено з [PlayerManager]; стан пише в той самий [state], а контролер плеєра
 * бере лише через лямбди (він перепідключається після смерті сервісу, кешувати не можна).
 */
internal class SleepTimerController(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<PlayerUiState>,
    private val liveController: () -> MediaController?,
    private val withLiveController: ((MediaController) -> Unit) -> Unit,
    private val settings: () -> UserSettings,
    private val shakeDetector: ShakeDetector,
    private val haptic: () -> Unit,
) {
    private var sleepJob: Job? = null

    /** Живе, поки триває пільгове вікно після спрацювання таймера сну. */
    private var sleepGraceJob: Job? = null

    /** У якому режимі був останній таймер — щоб струшування завело такий самий. */
    private var lastSleepMode: SleepTimerMode? = null

    /** Монотонний час ручного скасування таймера сну — щоб нічний розклад не вмикав його знову тієї ж ночі. */
    private var nightTimerDismissedAtElapsedMs: Long = 0L
    private var endOfChapterTargetIndex: Int? = null

    /**
     * Таймер заведено або йде пільгове вікно: автоперехід черги має чекати.
     * Завершена корутина таймера не рахується: раніше посилання на неї жило до
     * `clear()`, і після першого спрацювання черга більше не переходила далі.
     */
    val isEngaged: Boolean
        get() = isSleepEngaged(
            sleepModeSet = state.value.sleepMode != null,
            timerJobActive = sleepJob?.isActive == true,
            graceActive = sleepGraceJob != null,
        )

    /** Відтворення повернули кнопкою, а не струшуванням — пільгове вікно більше не потрібне. */
    fun onPlaying() {
        if (sleepGraceJob != null) {
            disarmSleepGrace()
            shakeDetector.stop()
        }
    }

    /** Реакція на зміну налаштувань: струшування вимкнули або ввімкнули. */
    fun onSettings(s: UserSettings) {
        if (!s.shakeToExtendSleep) {
            disarmSleepGrace()
            shakeDetector.stop()
        } else if (state.value.sleepRemainingMs != null || sleepGraceJob != null) {
            shakeDetector.start()
        }
    }

    /** Таймери скасовуємо до звільнення контролера. */
    fun release() {
        sleepJob?.cancel()
        sleepGraceJob?.cancel()
        shakeDetector.stop()
    }

    /**
     * [android.os.SystemClock.elapsedRealtime], а не системний час: синхронізація з NTP
     * або зміна часового поясу зсувала стінний годинник, і таймер сну спрацьовував
     * не тоді, коли його ставили.
     */
    fun startMinutes(minutes: Int) {
        nightTimerDismissedAtElapsedMs = 0L
        clear()
        var left = minutes * 60_000L
        lastSleepMode = SleepTimerMode.Minutes
        state.update {
            it.copy(sleepMode = SleepTimerMode.Minutes, sleepPresetMinutes = minutes, sleepRemainingMs = left)
        }
        if (settings().shakeToExtendSleep) shakeDetector.start()
        sleepJob = scope.launch {
            var lastTick = android.os.SystemClock.elapsedRealtime()
            while (isActive) {
                // Крок відліку — див. SleepLogic; ніколи не перестрибує кінець таймера.
                delay(nextSleepTickDelay(left))
                val now = android.os.SystemClock.elapsedRealtime()
                val elapsed = now - lastTick
                lastTick = now
                // Пауза зупиняє відлік. Доти таймер жив за стінним годинником і
                // догоряв у тиші: поставив 15 хвилин, зупинив на 20 — таймера вже
                // немає, хоча слухач вважає його заведеним. Два інші режими
                // рахують по відтворенню, і цей має рахувати так само.
                if (liveController()?.isPlaying != true) continue
                left -= elapsed
                if (left <= 0L) {
                    fadeAndPause()
                    state.update { it.copy(sleepRemainingMs = null, sleepMode = null, sleepPresetMinutes = null) }
                    armSleepGrace()
                    break
                }
                state.update { it.copy(sleepRemainingMs = left) }
            }
        }
    }

    fun untilChapterEnd() {
        nightTimerDismissedAtElapsedMs = 0L
        clear()
        lastSleepMode = SleepTimerMode.EndOfChapter
        state.update { it.copy(sleepMode = SleepTimerMode.EndOfChapter) }
        if (settings().shakeToExtendSleep) shakeDetector.start()

        sleepJob = scope.launch {
            val startCtrl = liveController()
            if (startCtrl == null) {
                // Без контролера таймер не запрацює: знімаємо режим сну, який виставили вище,
                // інакше інтерфейс лишився б у «сні» без жодного відліку.
                shakeDetector.stop()
                state.update { it.copy(sleepRemainingMs = null, sleepMode = null, sleepPresetMinutes = null) }
                return@launch
            }
            endOfChapterTargetIndex = startCtrl.currentMediaItemIndex
            while (isActive) {
                val ctrl = liveController()
                if (ctrl == null) {
                    dropSleepState()
                    return@launch
                }
                val targetIdx = endOfChapterTargetIndex ?: break
                val nowIdx = ctrl.currentMediaItemIndex
                val dur = ctrl.duration.takeIf { it > 0 } ?: state.value.durationMs
                val pos = ctrl.currentPosition
                val remaining = (dur - pos).coerceAtLeast(0L)

                state.update { it.copy(sleepRemainingMs = wallClockMs(remaining)) }

                // Згасання починається завчасно, щоб завершитися саме на межі глави.
                // Раніше поріг був 1 с, а саме згасання триває майже 3 с — плеєр
                // гарантовано встигав перейти в наступну главу до паузи.
                if (nowIdx != targetIdx || remaining <= sleepLeadContentMs() || ctrl.playbackState == Player.STATE_ENDED) {
                    val wasOnTarget = nowIdx == targetIdx
                    fadeAndPause()
                    if (wasOnTarget) {
                        // Якщо згасання все ж перетнуло межу, стаємо на початок нової глави:
                        // інакше збережена позиція опиняється всередині наступної,
                        // і слухач втрачає місце, на якому заснув.
                        val landed = liveController()?.currentMediaItemIndex
                        if (landed != null && landed != targetIdx) {
                            withLiveController { it.seekTo(landed, 0L) }
                        }
                    }
                    state.update { it.copy(sleepRemainingMs = null, sleepMode = null, sleepPresetMinutes = null) }
                    endOfChapterTargetIndex = null
                    armSleepGrace()
                    break
                }
                delay(SLEEP_POLL_MS)
            }
        }
    }

    fun untilBookEnd() {
        nightTimerDismissedAtElapsedMs = 0L
        clear()
        lastSleepMode = SleepTimerMode.EndOfBook
        state.update { it.copy(sleepMode = SleepTimerMode.EndOfBook) }
        if (settings().shakeToExtendSleep) shakeDetector.start()

        sleepJob = scope.launch {
            while (isActive) {
                // Без контролера чи книги таймер не відлічить: знімаємо режим сну, інакше
                // інтерфейс лишився б у «сні» без жодного відліку (як і в кінці глави).
                val ctrl = liveController()
                val book = state.value.book
                if (ctrl == null || book == null) {
                    dropSleepState()
                    return@launch
                }
                val chapters = book.chapters
                val currentIdx = ctrl.currentMediaItemIndex
                val currentPos = ctrl.currentPosition
                val currentDur = ctrl.duration.takeIf { it > 0 } ?: chapters.getOrNull(currentIdx)?.durationMs ?: 0L

                val remainingInCurrent = (currentDur - currentPos).coerceAtLeast(0L)
                val remainingInUpcoming = if (currentIdx + 1 < chapters.size) {
                    chapters.subList(currentIdx + 1, chapters.size).sumOf { it.durationMs }
                } else 0L
                val totalRemaining = remainingInCurrent + remainingInUpcoming

                state.update { it.copy(sleepRemainingMs = wallClockMs(totalRemaining)) }

                val isLastChapter = currentIdx >= chapters.size - 1
                if ((isLastChapter && remainingInCurrent <= sleepLeadContentMs()) || ctrl.playbackState == Player.STATE_ENDED) {
                    fadeAndPause()
                    state.update { it.copy(sleepRemainingMs = null, sleepMode = null, sleepPresetMinutes = null) }
                    armSleepGrace()
                    break
                }
                delay(SLEEP_POLL_MS)
            }
        }
    }

    /** Скидає видимий стан сну, коли таймер не може працювати (контролер втрачено). */
    private fun dropSleepState() {
        shakeDetector.stop()
        endOfChapterTargetIndex = null
        state.update { it.copy(sleepRemainingMs = null, sleepMode = null, sleepPresetMinutes = null) }
    }

    fun cancel() {
        if (state.value.sleepMode != null || sleepJob != null) {
            nightTimerDismissedAtElapsedMs = android.os.SystemClock.elapsedRealtime().coerceAtLeast(1L)
        }
        clear()
    }

    /** Для тестів: PlayerManager спільний між ними, і ручне скасування в одному не має глушити нічний таймер в іншому. */
    fun resetNightTimerDismissal() {
        nightTimerDismissedAtElapsedMs = 0L
    }

    fun clear() {
        sleepJob?.cancel()
        sleepJob = null
        disarmSleepGrace()
        shakeDetector.stop()
        endOfChapterTargetIndex = null
        withLiveController { it.volume = 1f }
        state.update { it.copy(sleepRemainingMs = null, sleepMode = null, sleepPresetMinutes = null) }
    }

    /**
     * Нічний таймер сну за розкладом: відтворення щойно почалося, ми в нічному вікні
     * і ніхто не заводив таймер сам — заводимо хвилинний. Годинник береться стінний
     * (вікно задане «за доби»), а сам відлік, як завжди, іде за відтворенням.
     */
    fun maybeStartNight() {
        val s = settings()
        val now = java.util.Calendar.getInstance()
        val nowMinute = now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE)
        if (!isInNightWindow(nowMinute, s.nightTimerStartMinute, s.nightTimerEndMinute)) {
            nightTimerDismissedAtElapsedMs = 0L
            return
        }
        val dismissedAgoMs = nightTimerDismissedAtElapsedMs
            .takeIf { it > 0L }
            ?.let { (android.os.SystemClock.elapsedRealtime() - it).coerceAtLeast(0L) }
        if (shouldStartNightTimer(
                enabled = s.nightTimerEnabled,
                timerActive = state.value.sleepMode != null,
                nowMinute = nowMinute,
                startMinute = s.nightTimerStartMinute,
                endMinute = s.nightTimerEndMinute,
                dismissedAgoMs = dismissedAgoMs,
            )
        ) {
            startMinutes(s.nightTimerMinutes)
        }
    }

    /**
     * Пільгове вікно після спрацювання таймера.
     *
     * Раніше акселерометр вимикався тієї ж миті, коли таймер ставив на паузу, — тобто
     * саме тоді, коли жест найпотрібніший: слухач куняє, за хвилину розплющує очі й
     * хоче продовжити, не шукаючи телефон. Тепер струшування ще [SLEEP_GRACE_MS]
     * повертає відтворення й заново заводить таймер у тому ж режимі.
     */
    private fun armSleepGrace() {
        if (!settings().shakeToExtendSleep) {
            shakeDetector.stop()
            return
        }
        sleepGraceJob?.cancel()
        shakeDetector.start()
        sleepGraceJob = scope.launch {
            delay(SLEEP_GRACE_MS)
            shakeDetector.stop()
            sleepGraceJob = null
        }
    }

    private fun disarmSleepGrace() {
        sleepGraceJob?.cancel()
        sleepGraceJob = null
    }

    fun onShakeDetected() {
        if (!settings().shakeToExtendSleep) return
        withLiveController { it.volume = 1f }
        if (state.value.sleepRemainingMs == null) {
            // Таймер уже спрацював: ми в пільговому вікні. Спершу знімаємо з паузи,
            // інакше заведений таймер відлічував би тишу.
            if (sleepGraceJob == null) return
            disarmSleepGrace()
            withLiveController { it.play() }
        }
        when (lastSleepMode) {
            SleepTimerMode.EndOfChapter -> untilChapterEnd()
            SleepTimerMode.EndOfBook -> untilBookEnd()
            else -> startMinutes(SLEEP_EXTEND_MINUTES)
        }
        haptic()
    }

    /** За скільки до кінця глави вмикати згасання, щоб воно завершилося на самій межі. */
    private fun sleepLeadMs(): Long =
        if (settings().fadeOnSleep) FADE_TOTAL_MS + SLEEP_POLL_MS else SLEEP_POLL_MS

    /**
     * Скільки часу справді лишилося слухати, якщо попереду [contentMs] книги.
     *
     * «До кінця глави» й «до кінця книги» вимірюють контент, а бейдж таймера
     * показує зворотний відлік — тобто реальні хвилини. На швидкості 1,5× без
     * цього перерахунку значок обіцяв 60 хвилин там, де їх було 40.
     */
    private fun wallClockMs(contentMs: Long): Long {
        val speed = state.value.speed.takeIf { it > 0f } ?: 1f
        return (contentMs / speed).toLong()
    }

    /**
     * Той самий перерахунок у зворотний бік: скільки контенту встигне пройти за
     * час згасання. Пороги спрацювання порівнюються з контентом, а згасання
     * триває реальні секунди.
     */
    private fun sleepLeadContentMs(): Long {
        val speed = state.value.speed.takeIf { it > 0f } ?: 1f
        return (sleepLeadMs() * speed).toLong()
    }

    private suspend fun fadeAndPause() {
        val c = liveController() ?: return
        if (settings().fadeOnSleep && c.isPlaying) {
            var volume = 1f
            while (volume > FADE_STEP) {
                volume -= FADE_STEP
                c.volume = volume.coerceAtLeast(0f)
                delay(FADE_STEP_MS)
            }
        }
        c.pause()
        c.volume = 1f
    }

    companion object {
        /** Крок і період згасання гучності перед паузою за таймером сну. */
        const val FADE_STEP = 0.06f
        const val FADE_STEP_MS = 180L

        /** Повна тривалість згасання: від 1.0 до нуля кроками FADE_STEP. */
        val FADE_TOTAL_MS = (1f / FADE_STEP).toLong() * FADE_STEP_MS

        /** Період опитування таймера «до кінця глави»: позицію в главі інакше не дізнатися. */
        const val SLEEP_POLL_MS = 500L

        /** Скільки після спрацювання таймера струшування ще повертає відтворення. */
        const val SLEEP_GRACE_MS = 5 * 60_000L

        /** На скільки струшування продовжує хвилинний таймер. */
        const val SLEEP_EXTEND_MINUTES = 10
    }
}

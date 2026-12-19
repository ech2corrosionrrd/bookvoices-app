package ua.nichnyk.listen.playback

import androidx.media3.common.Player
import androidx.media3.common.util.Util
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ua.nichnyk.listen.data.HeadsetAction

/**
 * Жести гарнітури: один тап — пауза/грати, два й три — дії з налаштувань.
 * Виділено з [PlaybackService]; плеєр, дії й закладка приходять лямбдами.
 */
internal class HeadsetGestures(
    private val scope: CoroutineScope,
    private val player: () -> Player,
    private val doubleTapAction: () -> HeadsetAction,
    private val tripleTapAction: () -> HeadsetAction,
    private val addBookmark: () -> Unit,
) {
    private var clickCount = 0
    private var clickJob: Job? = null

    fun enabled(): Boolean =
        doubleTapAction() != HeadsetAction.NONE || tripleTapAction() != HeadsetAction.NONE

    fun onClick() {
        clickCount++
        clickJob?.cancel()
        clickJob = scope.launch {
            // Скасування наступним тапом має лишити лічильник як є — тому
            // обнуляємо його лише після того, як дія справді виконалася.
            delay(PlaybackService.HEADSET_MULTI_TAP_WINDOW_MS)
            val taps = clickCount
            clickCount = 0
            when (taps) {
                1 -> togglePlayPause()
                2 -> execute(doubleTapAction())
                else -> execute(tripleTapAction())
            }
        }
    }

    /**
     * Те саме, що робить media3, коли ми не перехоплюємо медіакнопку.
     *
     * Своє «isPlaying ? pause : play» виглядає еквівалентним, але ним не є:
     * у STATE_IDLE (після помилки відтворення) воно кличе play() без
     * prepare(), і кнопка мовчки нічого не робить; у STATE_ENDED не
     * перезапускає книгу; а під час буферизації, коли isPlaying ще false, а
     * playWhenReady вже true, — вмикає замість того, щоб поставити на паузу.
     */
    private fun togglePlayPause() {
        Util.handlePlayPauseButtonAction(player())
    }

    private fun execute(action: HeadsetAction) {
        val p = player()
        when (action) {
            HeadsetAction.NONE -> Unit
            HeadsetAction.PLAY_PAUSE -> togglePlayPause()
            // Через player(): крок береться з налаштувань, а не з конструктора ExoPlayer.
            HeadsetAction.FORWARD -> p.seekForward()
            HeadsetAction.REWIND -> p.seekBack()
            HeadsetAction.NEXT_CHAPTER -> {
                if (p.hasNextMediaItem()) p.seekToNextMediaItem()
            }
            HeadsetAction.PREVIOUS_CHAPTER -> {
                if (p.hasPreviousMediaItem()) p.seekToPreviousMediaItem()
            }
            HeadsetAction.BOOKMARK -> addBookmark()
        }
    }
}

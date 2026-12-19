package ua.nichnyk.listen.ui.screens

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Timer
import ua.nichnyk.listen.ui.theme.Spacing
import ua.nichnyk.listen.ui.theme.CardShape
import ua.nichnyk.listen.data.UserSettings
import ua.nichnyk.listen.ui.components.listeningTimeText
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.border
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import ua.nichnyk.listen.R
import ua.nichnyk.listen.data.formatClock
import ua.nichnyk.listen.data.formatSpeed
import ua.nichnyk.listen.playback.AbLoopState
import ua.nichnyk.listen.playback.PlaybackTick
import ua.nichnyk.listen.playback.PlayerUiState
import ua.nichnyk.listen.playback.sleepBadgeMinutes

/**
 * Кнопка перемотки з числом секунд усередині стрілки: крок налаштовується
 * (10/15/30/45/60 с), а голий значок не казав, на скільки саме перемотає.
 */
@Composable
internal fun SeekIcon(
    painter: androidx.compose.ui.graphics.painter.Painter,
    seconds: Int,
    contentDescription: String,
    size: androidx.compose.ui.unit.Dp,
) {
    Box(contentAlignment = Alignment.Center) {
        Icon(painter, contentDescription = contentDescription, modifier = Modifier.size(size))
        // Число лише для екрана: звучить підпис кнопки, а не «15» окремо.
        Text(
            seconds.toString(),
            modifier = Modifier.clearAndSetSemantics {},
            // Розмір у dp, перерахований в sp без масштабу шрифту: стрілка не росте разом із
            // шрифтом, тож число мусить лишатись усередині неї (підпис кнопки для озвучення
            // від масштабу не залежить, число — лише для ока).
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { (size * 0.36f).toSp() },
            ),
            color = LocalContentColor.current,
        )
    }
}

/** Швидкість, перемотування, пуск/пауза й таймер сну. */
@Composable
internal fun PlayerTransport(
    state: PlayerUiState,
    settings: UserSettings,
    metrics: PlayerMetrics,
    onSpeed: () -> Unit,
    onSleep: () -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onPlayPause: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Рамка, а не голий жовтий текст: «1×» має читатися кнопкою, а не підписом.
        Text(
            state.speed.formatSpeed(),
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(CircleShape)
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                .clickable(role = Role.Button, onClick = onSpeed)
                .padding(horizontal = Spacing.m, vertical = Spacing.s),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        IconButton(onClick = onSkipBack, modifier = Modifier.size(metrics.seekButton)) {
            SeekIcon(
                painterResource(R.drawable.ic_seek_replay),
                seconds = settings.skipBackMs / 1000,
                contentDescription = stringResource(R.string.rewind_sec, settings.skipBackMs / 1000),
                size = metrics.seekIcon,
            )
        }
        Box(
            Modifier
                .size(metrics.playButton)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .clickable(role = Role.Button, onClick = onPlayPause),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (state.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                contentDescription = if (state.isPlaying) stringResource(R.string.pause) else stringResource(R.string.play),
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(metrics.playIcon),
            )
        }
        IconButton(onClick = onSkipForward, modifier = Modifier.size(metrics.seekButton)) {
            SeekIcon(
                painterResource(R.drawable.ic_seek_forward),
                seconds = settings.skipForwardMs / 1000,
                contentDescription = stringResource(R.string.forward_sec, settings.skipForwardMs / 1000),
                size = metrics.seekIcon,
            )
        }
        Box {
            IconButton(onClick = onSleep) {
                Icon(
                    Icons.Outlined.Timer,
                    contentDescription = stringResource(R.string.sleep_timer),
                    tint = if (state.sleepRemainingMs != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
            val sleepLeft = state.sleepRemainingMs
            if (sleepLeft != null) {
                val label = when {
                    state.isSleepEndOfChapter -> stringResource(R.string.sleep_badge_chapter)
                    state.isSleepEndOfBook -> "\uD83D\uDCD6"
                    else -> sleepBadgeMinutes(sleepLeft).toString()
                }
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = Spacing.xxs, end = Spacing.xxs),
                )
            }
        }
    }
}

/**
 * Смужка перегляду з годинником «пройдено / лишилося».
 *
 * Окрема функція не заради краси: позиція оновлюється 2,5 рази на секунду, і
 * поки ці рядки стояли просто в тілі PlayerScreen, кожен тик перемальовував
 * увесь екран разом із обома гілками розкладки. Тепер область рекомпозиції —
 * рівно цей блок, якому позиція справді потрібна.
 *
 * Стан перетягування живе тут же, а не на верхньому рівні екрана: за межами
 * слайдера його ніхто не читає, а підняте нагору воно рекомпозило все тіло на
 * кожен рух пальця.
 *
 * Раніше цей блок стояв двома копіями — в горизонтальній і вертикальній
 * гілках. Різнилися вони лише стилем підписів, тому [timeStyle] і лишився
 * параметром.
 */
@Composable
internal fun ChapterProgress(
    tick: State<PlaybackTick>,
    markersMs: List<Long>,
    onSeek: (Long) -> Unit,
    timeStyle: TextStyle,
    abLoop: AbLoopState? = null,
    /** Шкала — уся книга, а не розділ. Діє, лише якщо шкала книги надійна (`bookDurationMs > 0`). */
    wholeBook: Boolean = false,
    onWholeBookChange: (Boolean) -> Unit = {},
    onSeekBook: (Long) -> Unit = {},
    // Ширину задає той, хто викликає, і задає явно: доти обидві копії були голим
    // `Column {}` і тримали повну ширину лише тому, що так їх міряв батько.
    // Типовим значенням тут якийсь час стояв `Modifier.fillMaxWidth()` — це
    // ховало ту саму неявність усередині функції, а Compose очікує, що типовий
    // модифікатор порожній і нічого не нав'язує.
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    var goToTime by remember { mutableStateOf(false) }

    val now = tick.value
    // Шкала книги можлива лише з кількох розділів із відомими тривалостями; інакше
    // перемикача не видно, а повзунок лишається на розділі, хоч би що стояло в налаштуваннях.
    val bookScaleAvailable = now.bookDurationMs > 0L
    val book = wholeBook && bookScaleAvailable
    val positionMs = if (book) now.bookPositionMs else now.positionMs
    val durationMs = if (book) now.bookDurationMs else now.durationMs
    val seek: (Long) -> Unit = if (book) onSeekBook else onSeek
    val sliderMax = durationMs.coerceAtLeast(1L).toFloat()
    val shownMs = if (dragging) dragValue.toLong() else positionMs
    if (goToTime) {
        GoToTimeDialog(
            currentMs = positionMs,
            maxMs = durationMs,
            onGo = { seek(it); goToTime = false },
            onDismiss = { goToTime = false },
        )
    }
    Column(modifier) {
        Box {
        Slider(
            value = if (dragging) dragValue else positionMs.toFloat().coerceIn(0f, sliderMax),
            onValueChange = {
                dragging = true
                dragValue = it
            },
            onValueChangeFinished = {
                seek(dragValue.toLong())
                dragging = false
            },
            valueRange = 0f..sliderMax,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
            ),
        )
        // Крапки закладок і межі повтору A–B під смужкою розділу (на шкалі книги — ні:
        // вони прив'язані до розділу, а дрібні крапки на 40 годинах нічого б не сказали).
        if (!book && (markersMs.isNotEmpty() || abLoop != null) && now.durationMs > 0L) {
            val dotColor = MaterialTheme.colorScheme.tertiary
            val loopColor = MaterialTheme.colorScheme.primary
            Canvas(Modifier.matchParentSize()) {
                val inset = 2.dp.toPx()
                val usable = size.width - 2 * inset
                val y = size.height / 2f + 16.dp.toPx()
                if (abLoop != null) {
                    val startX = inset + usable * (abLoop.startMs.toFloat() / now.durationMs).coerceIn(0f, 1f)
                    if (abLoop.endMs != null) {
                        val endX = inset + usable * (abLoop.endMs.toFloat() / now.durationMs).coerceIn(0f, 1f)
                        drawLine(
                            color = loopColor,
                            start = androidx.compose.ui.geometry.Offset(startX, y),
                            end = androidx.compose.ui.geometry.Offset(endX, y),
                            strokeWidth = 3.dp.toPx(),
                        )
                    } else {
                        drawCircle(
                            color = loopColor,
                            radius = 3.dp.toPx(),
                            center = androidx.compose.ui.geometry.Offset(startX, y),
                        )
                    }
                }
                markersMs.forEach { ms ->
                    val fraction = (ms.toFloat() / now.durationMs).coerceIn(0f, 1f)
                    drawCircle(
                        dotColor,
                        radius = 2.5.dp.toPx(),
                        center = androidx.compose.ui.geometry.Offset(inset + usable * fraction, y),
                    )
                }
            }
        }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Торкання пройденого часу — «Перейти до часу» у тій самій шкалі.
            Text(
                shownMs.formatClock(),
                style = timeStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(CardShape)
                    .clickable(onClickLabel = stringResource(R.string.go_to_time_title)) { goToTime = true }
                    .padding(horizontal = Spacing.xxs),
            )
            if (bookScaleAvailable) {
                val scopeLabel = stringResource(if (book) R.string.seek_scope_book else R.string.seek_scope_chapter)
                val toggleLabel = stringResource(R.string.seek_scope_toggle)
                TextButton(
                    onClick = { onWholeBookChange(!wholeBook) },
                    // TalkBack: «що робить» і «що зараз», а не голе «Розділ».
                    modifier = Modifier.semantics {
                        contentDescription = toggleLabel
                        stateDescription = scopeLabel
                    },
                ) {
                    Text(scopeLabel, style = MaterialTheme.typography.labelMedium)
                }
            }
            Text(
                "-${(durationMs - shownMs).coerceAtLeast(0).formatClock()}",
                style = timeStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * «Перейти до часу»: ввести «1:23:45» замість перетягування повзунка в довгому розділі.
 * Шкала та сама, що й у повзунка (розділ або вся книга). Розбір — [TimeInput.parse].
 */
@Composable
internal fun GoToTimeDialog(
    currentMs: Long,
    maxMs: Long,
    onGo: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(currentMs.formatClock()) }
    val parsed = ua.nichnyk.listen.playback.TimeInput.parse(text)
    val valid = parsed != null && parsed <= maxMs
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.go_to_time_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    isError = text.isNotBlank() && !valid,
                    placeholder = { Text(stringResource(R.string.go_to_time_hint)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = {
                        Text(
                            if (text.isNotBlank() && !valid) {
                                stringResource(R.string.go_to_time_invalid, maxMs.formatClock())
                            } else {
                                stringResource(R.string.go_to_time_range, maxMs.formatClock())
                            },
                        )
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { parsed?.let(onGo) }, enabled = valid) {
                Text(stringResource(R.string.go_to_time_go))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/** «Прочитано NN%». Теж окремо — рахується з позиції, тобто змінюється на кожен тик. */
@Composable
internal fun BookProgressLabel(
    tick: State<PlaybackTick>,
    chapterIndex: Int,
    chapterCount: Int,
    bookDurationMs: Long,
    speed: Float,
    modifier: Modifier = Modifier,
) {
    // Смужка вище показує розділ, а відсоток — усю книгу; у підписі це названо
    // обоє. Для книги з одного розділу «розділ 1 з 1» нічого не каже.
    val progress = tick.value.bookProgress
    val percent = (progress * 100).toInt()
    // Скільки лишилося слухати саме при поточній швидкості: 10 годин книги на 1,5×
    // — це шість з половиною, а відсоток цього не каже.
    val leftMs = ((1f - progress) * bookDurationMs / speed.coerceAtLeast(0.1f)).toLong()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            if (chapterCount > 1) {
                stringResource(R.string.book_progress_chapter, chapterIndex + 1, chapterCount, percent)
            } else {
                stringResource(R.string.book_progress, percent)
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (bookDurationMs > 0L && leftMs >= 1_000L) {
            Text(
                stringResource(R.string.book_time_left, listeningTimeText(leftMs), speed.formatSpeed()),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

package ua.nichnyk.listen.ui.screens

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Repeat
import ua.nichnyk.listen.ui.theme.Spacing
import ua.nichnyk.listen.ui.theme.CardShape
import ua.nichnyk.listen.data.UserSettings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import ua.nichnyk.listen.data.BookWithChapters
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import ua.nichnyk.listen.R
import ua.nichnyk.listen.data.formatClock
import ua.nichnyk.listen.playback.AbLoopState
import ua.nichnyk.listen.playback.JumpBackTarget
import ua.nichnyk.listen.ui.components.LampCover
import kotlin.math.abs
import kotlin.math.hypot


/**
 * Обкладинка з жестами перемотування — спільна для обох розкладок.
 *
 * Свайп і однопальцевий double-tap — те саме, що кнопки транспорту (H6).
 * Два пальці подвійним тапом — миттєва закладка без діалогу (J3).
 */
@Composable
internal fun PlayerCover(
    coverPath: String?,
    playing: Boolean,
    progress: () -> Float,
    settings: UserSettings,
    feedback: String?,
    onFeedback: (String) -> Unit,
    onSkipBack: () -> Unit,
    onSkipForward: () -> Unit,
    onInstantBookmark: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val secondsUnit = stringResource(R.string.unit_seconds_short)
    val forwardLabel = "\u23E9 +${settings.skipForwardMs / 1000} $secondsUnit"
    val backLabel = "\u23EA -${settings.skipBackMs / 1000} $secondsUnit"

    Box(
        modifier = modifier
            .clip(MaterialTheme.shapes.extraLarge)
            .pointerInput(forwardLabel, backLabel) {
                var totalDrag = 0f
                detectHorizontalDragGestures(
                    onDragStart = { totalDrag = 0f },
                    onHorizontalDrag = { _, dragAmount -> totalDrag += dragAmount },
                    onDragEnd = {
                        if (abs(totalDrag) > 60f) {
                            if (totalDrag > 0) {
                                onSkipForward()
                                onFeedback(forwardLabel)
                            } else {
                                onSkipBack()
                                onFeedback(backLabel)
                            }
                        }
                    },
                )
            }
            .pointerInput(settings.doubleTapSeek, forwardLabel, backLabel) {
                if (settings.doubleTapSeek) {
                    detectTapGestures(
                        onDoubleTap = { offset ->
                            if (offset.x < size.width / 2f) {
                                onSkipBack()
                                onFeedback(backLabel)
                            } else {
                                onSkipForward()
                                onFeedback(forwardLabel)
                            }
                        },
                    )
                }
            }
            .pointerInput(Unit) {
                // detectTapGestures бачить лише один палець — для J3 свій цикл.
                // Події з ≥2 пальцями споживаємо, інакше однопальцевий double-tap
                // seek також спрацює на тому ж жесті.
                val slop = viewConfiguration.touchSlop
                val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
                var lastTwoFingerTapUptime = 0L
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var maxPointers = 1
                    var dragged = false
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed > maxPointers) maxPointers = pressed
                        if (maxPointers >= 2) {
                            event.changes.forEach { it.consume() }
                        }
                        for (change in event.changes) {
                            val dx = change.position.x - change.previousPosition.x
                            val dy = change.position.y - change.previousPosition.y
                            if (hypot(dx.toDouble(), dy.toDouble()) > slop) {
                                dragged = true
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    if (!dragged && maxPointers >= 2) {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - lastTwoFingerTapUptime in 1..doubleTapTimeout) {
                            lastTwoFingerTapUptime = 0L
                            onInstantBookmark()
                        } else {
                            lastTwoFingerTapUptime = now
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        LampCover(
            path = coverPath,
            playing = playing,
            progress = progress,
            modifier = Modifier.fillMaxSize(),
        )

        if (feedback != null) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                    .padding(horizontal = Spacing.xl, vertical = Spacing.m),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = feedback,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/** Лише «назад»: решта дій у вертикальній розкладці живе внизу, з підписами. */
@Composable
internal fun PlayerBackBar(
    onBack: () -> Unit,
    isPro: Boolean,
    abLoop: AbLoopState?,
    onAbLoop: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back))
        }
        Spacer(Modifier.weight(1f))
        AbRepeatIconButton(isPro = isPro, abLoop = abLoop, onClick = onAbLoop)
    }
}

@Composable
internal fun AbRepeatIconButton(
    isPro: Boolean,
    abLoop: AbLoopState?,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick) {
        Box {
            Icon(
                Icons.Outlined.Repeat,
                contentDescription = stringResource(R.string.ab_repeat_title),
                tint = if (abLoop != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            val badge = when {
                !isPro -> "\uD83D\uDC8E"
                abLoop?.isComplete == true -> "AB"
                abLoop != null -> "A"
                else -> null
            }
            if (badge != null) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }
        }
    }
}

/**
 * Нижній ряд дій з підписами: черга, персонажі, розділи, закладка.
 *
 * Чотири значки вгорі без тексту читалися лише тими, хто вже знав, що вони
 * роблять, а закладку — найчастішу з них — доводилося тягнутися до верху екрана.
 * Тепер вони під великим пальцем, і кожна має слово.
 */
@Composable
internal fun PlayerBottomActions(
    queueSize: Int,
    isPro: Boolean,
    onQueue: () -> Unit,
    onCharacters: () -> Unit,
    onChapters: () -> Unit,
    onBookmark: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = Spacing.s),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        PlayerBottomAction(
            Icons.AutoMirrored.Outlined.PlaylistPlay,
            stringResource(R.string.player_action_queue),
            onQueue,
            badge = queueSize.takeIf { it > 0 }?.toString(),
            modifier = Modifier.weight(1f),
        )
        // Не `enabled = isPro`: вимкнена кнопка мовчить (див. PlayerTopActions).
        PlayerBottomAction(
            Icons.Outlined.Person,
            stringResource(R.string.characters_title),
            onCharacters,
            badge = if (isPro) null else "\uD83D\uDC8E",
            modifier = Modifier.weight(1f),
        )
        PlayerBottomAction(
            Icons.AutoMirrored.Outlined.List,
            stringResource(R.string.chapters),
            onChapters,
            modifier = Modifier.weight(1f),
        )
        PlayerBottomAction(
            Icons.Outlined.BookmarkAdd,
            stringResource(R.string.bookmark),
            onBookmark,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun PlayerBottomAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
) {
    Column(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            // Підпис озвучує сам рядок, тож значок без власного опису.
            Icon(icon, contentDescription = null)
            if (badge != null) {
                Text(
                    badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }
        }
        // Підпис стискається до свого місця, а не обрізається трикрапкою: при великому
        // шрифті «Characters» інакше ставало «Char…», і не було видно, що це за кнопка.
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
                minFontSize = 5.sp,
                maxFontSize = MaterialTheme.typography.labelMedium.fontSize,
            ),
        )
    }
}

/** Верхня панель дій: назад, черга, персонажі, глави, закладка. */
@Composable
internal fun PlayerTopActions(
    queueSize: Int,
    isPro: Boolean,
    abLoop: AbLoopState?,
    onBack: () -> Unit,
    onAbLoop: () -> Unit,
    onQueue: () -> Unit,
    onCharacters: () -> Unit,
    onChapters: () -> Unit,
    onBookmark: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back))
        }
        Spacer(Modifier.weight(1f))
        AbRepeatIconButton(isPro = isPro, abLoop = abLoop, onClick = onAbLoop)
        IconButton(onClick = onQueue) {
            Box {
                Icon(Icons.AutoMirrored.Outlined.PlaylistPlay, contentDescription = stringResource(R.string.queue_title))
                if (queueSize > 0) {
                    Text(
                        text = queueSize.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                }
            }
        }
        // Не `enabled = isPro`: вимкнена кнопка мовчить, і користувач не дізнається
        // ні що це Pro, ні де його взяти. Замок показуємо значком, а дотик веде
        // до paywall — так само, як на екрані книги.
        IconButton(onClick = onCharacters) {
            Box {
                Icon(Icons.Outlined.Person, contentDescription = stringResource(R.string.characters_title))
                if (!isPro) {
                    Text(
                        text = "\uD83D\uDC8E",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                }
            }
        }
        IconButton(onClick = onChapters) {
            Icon(Icons.AutoMirrored.Outlined.List, contentDescription = stringResource(R.string.chapters))
        }
        IconButton(onClick = onBookmark) {
            Icon(Icons.Outlined.BookmarkAdd, contentDescription = stringResource(R.string.bookmark))
        }
    }
}

@Composable
internal fun AbLoopChip(
    loop: AbLoopState?,
    onToggle: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(visible = loop != null, modifier = modifier) {
        if (loop != null) {
            val label = if (loop.endMs != null) {
                stringResource(R.string.ab_repeat_active, loop.startMs.formatClock(), loop.endMs.formatClock())
            } else {
                stringResource(R.string.ab_repeat_waiting_b, loop.startMs.formatClock())
            }
            Surface(
                shape = CardShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                onClick = { if (loop.endMs == null) onToggle() else onClear() },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = Spacing.m, end = Spacing.xxs, top = Spacing.hair, bottom = Spacing.hair),
                ) {
                    Icon(
                        Icons.Outlined.Repeat,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(Spacing.xs))
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    IconButton(onClick = onClear, modifier = Modifier.size(24.dp)) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.cancel),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * «Далі в циклі»: книгу дослухано, черга порожня, а в циклі є наступна недослухана
 * ([ua.nichnyk.listen.playback.SeriesNext]). Назва — повністю, без обрізання (BookTitleDisplayTest).
 */
@Composable
internal fun NextInSeriesCard(
    next: BookWithChapters?,
    onPlay: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(visible = next != null, modifier = modifier) {
        Surface(
            shape = CardShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.padding(top = Spacing.s),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = Spacing.m, end = Spacing.xxs, top = Spacing.xs, bottom = Spacing.xs),
            ) {
                Column(Modifier.weight(1f, fill = false)) {
                    Text(
                        stringResource(R.string.next_in_series_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    Text(
                        next?.book?.title.orEmpty(),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                Spacer(Modifier.width(Spacing.s))
                TextButton(onClick = onPlay) { Text(stringResource(R.string.next_in_series_play)) }
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.cancel),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

/** Пропозиція повернутися туди, звідки щойно перемотали. */
@Composable
internal fun JumpBackChip(
    target: JumpBackTarget?,
    onJump: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(visible = target != null, modifier = modifier) {
        Surface(
            shape = CardShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            onClick = onJump,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = Spacing.m, end = Spacing.xxs, top = Spacing.hair, bottom = Spacing.hair),
            ) {
                Icon(
                    Icons.Outlined.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(Spacing.xs))
                Text(
                    stringResource(R.string.jump_back_to, target?.timeLabel.orEmpty()),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(24.dp)) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.jump_back_dismiss),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

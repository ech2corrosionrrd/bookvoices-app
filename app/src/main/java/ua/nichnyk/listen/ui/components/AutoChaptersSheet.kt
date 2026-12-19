package ua.nichnyk.listen.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import ua.nichnyk.listen.R
import ua.nichnyk.listen.data.AutoChaptersLogic
import ua.nichnyk.listen.data.AutoChaptersParams
import ua.nichnyk.listen.data.formatClock
import ua.nichnyk.listen.ui.screens.AutoChaptersUi
import ua.nichnyk.listen.ui.theme.Spacing

/** Листок «Автоглави за паузами»: прогрес аналізу, параметри, попередній перегляд, застосування. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AutoChaptersSheet(
    state: AutoChaptersUi,
    onParams: (AutoChaptersParams) -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (state is AutoChaptersUi.Hidden) return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.xl)
                .padding(bottom = Spacing.xxl),
        ) {
            Text(stringResource(R.string.auto_chapters_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(Spacing.xs))
            Text(
                stringResource(R.string.auto_chapters_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Spacing.l))
            when (state) {
                is AutoChaptersUi.Analyzing -> {
                    val percent = (state.progress * 100).toInt().coerceIn(0, 100)
                    Text(stringResource(R.string.auto_chapters_analyzing, percent))
                    Spacer(Modifier.height(Spacing.s))
                    LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                }

                is AutoChaptersUi.Applying -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

                is AutoChaptersUi.Preview -> {
                    Text(stringResource(R.string.auto_chapters_min_pause), style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(Spacing.xs))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        for (ms in AutoChaptersLogic.PAUSE_OPTIONS_MS) {
                            FilterChip(
                                selected = state.params.minPauseMs == ms,
                                onClick = { onParams(state.params.copy(minPauseMs = ms)) },
                                label = { Text(stringResource(R.string.auto_chapters_sec, secondsLabel(ms))) },
                            )
                        }
                    }
                    Spacer(Modifier.height(Spacing.m))
                    Text(stringResource(R.string.auto_chapters_min_chapter), style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(Spacing.xs))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        for (ms in AutoChaptersLogic.CHAPTER_OPTIONS_MS) {
                            FilterChip(
                                selected = state.params.minChapterMs == ms,
                                onClick = { onParams(state.params.copy(minChapterMs = ms)) },
                                label = { Text(stringResource(R.string.auto_chapters_min, (ms / 60_000L).toInt())) },
                            )
                        }
                    }
                    Spacer(Modifier.height(Spacing.l))
                    val summary = state.summary
                    if (summary == null) {
                        Text(
                            stringResource(R.string.auto_chapters_none),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            stringResource(
                                R.string.auto_chapters_result,
                                summary.count,
                                summary.minMs.formatClock(),
                                summary.maxMs.formatClock(),
                            ),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    Spacer(Modifier.height(Spacing.l))
                    Button(onClick = onApply, enabled = summary != null, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.auto_chapters_apply))
                    }
                }

                AutoChaptersUi.Hidden -> Unit
            }
            Spacer(Modifier.height(Spacing.s))
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.cancel))
            }
        }
    }
}

/** 1000 → «1», 1500 → «1,5» (крапку замінює локаль через форматування рядка). */
private fun secondsLabel(ms: Long): String =
    if (ms % 1000L == 0L) (ms / 1000L).toString() else String.format(java.util.Locale.getDefault(), "%.1f", ms / 1000.0)

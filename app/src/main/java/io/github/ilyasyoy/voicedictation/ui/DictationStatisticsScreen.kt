package io.github.ilyasyoy.voicedictation.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.ilyasyoy.voicedictation.R
import io.github.ilyasyoy.voicedictation.data.DictationStatistics
import io.github.ilyasyoy.voicedictation.data.RecognitionTimingSource
import io.github.ilyasyoy.voicedictation.data.StageTime
import java.text.NumberFormat

@Composable
internal fun StatisticsButton(enabled: Boolean, onOpen: () -> Unit) {
    val label = stringResource(R.string.stats_title)
    IconButton(onOpen, Modifier.testTag("open_statistics").semantics { contentDescription = label }, enabled = enabled) {
        val color = LocalContentColor.current
        Canvas(Modifier.size(24.dp)) {
            listOf(.33f, .68f, .50f).forEachIndexed { index, height ->
                drawRect(color, Offset(size.width * (.17f + index * .26f), size.height * (.85f - height)),
                    Size(size.width * .14f, size.height * height))
            }
        }
    }
}

@Composable
internal fun DictationStatisticsScreen(stats: DictationStatistics?, onBack: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val back = stringResource(R.string.current_back)
    Surface(Modifier.fillMaxSize().testTag("statistics_screen")) {
        Column(Modifier.safeDrawingPadding().fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack, Modifier.testTag("close_statistics").semantics { contentDescription = back }) { BackGlyph() }
                Text(stringResource(R.string.stats_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            }
            Column(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (stats == null) {
                    Text(stringResource(R.string.stats_unavailable), color = colors.onSurfaceVariant)
                } else {
                    Text(stringResource(R.string.stats_saved), color = colors.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(integer(stats.saved), Modifier.testTag("statistics_saved"), color = colors.primary,
                            style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                        SummaryCell(R.string.stats_recognized, stats.recognized, Modifier.weight(1f))
                        SummaryCell(R.string.stats_no_result, stats.noResult, Modifier.weight(1f))
                    }
                    stats.pace?.let { pace ->
                        StatsCard(R.string.stats_pace, primary = true) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                StatValue(stringResource(R.string.stats_words_per_minute, integer(pace.originalWordsPerMinute)),
                                    R.string.stats_pace_original, Modifier.weight(1f).testTag("statistics_pace_original"))
                                StatValue(stringResource(R.string.stats_words_per_minute, integer(pace.finalWordsPerMinute)),
                                    R.string.stats_pace_final, Modifier.weight(1f).testTag("statistics_pace_final"))
                            }
                        }
                    }
                    StatsCard(R.string.stats_recognition, primary = true) {
                        StatValue(integer(stats.words), R.string.stats_recognized_words, large = true)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatValue(stats.meanWords?.let(::integer), R.string.stats_average_words, Modifier.weight(1f))
                            StatValue(stats.minWords?.let(::integer), R.string.stats_min_words, Modifier.weight(1f))
                            StatValue(stats.maxWords?.let(::integer), R.string.stats_max_words, Modifier.weight(1f))
                        }
                        if (stats.recognitionTime.isNotEmpty()) HorizontalDivider()
                        RecognitionTimingSource.entries.forEach { source ->
                            stats.recognitionTime[source]?.let { data ->
                                val label = when (source) {
                                    RecognitionTimingSource.OPEN_AI -> stringResource(R.string.stats_openai)
                                    RecognitionTimingSource.PARAKEET -> stringResource(R.string.stats_parakeet)
                                    RecognitionTimingSource.FALLBACK -> stringResource(R.string.stats_fallback)
                                }
                                Timing(label, data)
                            }
                        }
                    }
                    StatsCard(R.string.stats_editing, primary = false) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatValue(integer(stats.edited), R.string.stats_edited_count, Modifier.weight(1f))
                            StatValue(integer(stats.editedWords), R.string.stats_edited_words, Modifier.weight(1f))
                        }
                        if (stats.editingTime != null || stats.topEditor != null) HorizontalDivider()
                        stats.editingTime?.let { Timing(null, it) }
                        stats.topEditor?.let { Metric(stringResource(R.string.stats_most_used), displayEditor(it)) }
                    }
                }
            }
        }
    }
}

private fun integer(value: Int): String = NumberFormat.getIntegerInstance().format(value)
private fun decimal(value: Double): String = NumberFormat.getNumberInstance().apply {
    minimumFractionDigits = 1
    maximumFractionDigits = 1
}.format(value)

private fun displayEditor(model: String) = if (model == "gpt-6-luna") "GPT-6 Luna" else model

@Composable
private fun SummaryCell(label: Int, value: Int, modifier: Modifier) {
    Surface(modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        StatValue(integer(value), label, Modifier.padding(horizontal = 10.dp, vertical = 7.dp))
    }
}

@Composable
private fun StatsCard(title: Int, primary: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(title), color = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun StatValue(value: String?, label: Int, modifier: Modifier = Modifier, large: Boolean = false) {
    Column(modifier) {
        Text(value ?: stringResource(R.string.stats_not_measured),
            style = if (large) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold)
        Text(stringResource(label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Timing(label: String?, data: StageTime) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (label != null) Text(label, fontWeight = FontWeight.SemiBold)
        Metric(stringResource(R.string.stats_mean_time),
            stringResource(R.string.stats_seconds, decimal(data.meanMillis / 1000.0)))
        data.p90Millis?.let {
            Metric(stringResource(R.string.stats_p90_time), stringResource(R.string.stats_seconds, decimal(it / 1000.0)))
        }
        Text(stringResource(R.string.stats_samples, integer(data.samples)), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.widthIn(max = 168.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

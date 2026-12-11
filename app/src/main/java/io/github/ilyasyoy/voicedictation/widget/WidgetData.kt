package io.github.ilyasyoy.voicedictation.widget

import io.github.ilyasyoy.voicedictation.data.SavedRecording
import io.github.ilyasyoy.voicedictation.data.SavedRecordingKind
import io.github.ilyasyoy.voicedictation.data.SavedRecordingStatus
import io.github.ilyasyoy.voicedictation.data.dictationStatistics
import io.github.ilyasyoy.voicedictation.session.RecordingRecoveryState

internal data class WidgetStats(val saved: Int?, val words: Int?, val wordsPerMinute: Int?)
internal data class WidgetRecording(val id: String, val createdAt: Long, val durationSeconds: Int)

internal fun widgetStats(state: RecordingRecoveryState): WidgetStats {
    if (!state.capacity.readable || state.storageProblem) return WidgetStats(null, null, null)
    val stats = dictationStatistics(state.records)
    return WidgetStats(stats.saved, stats.words, stats.pace?.finalWordsPerMinute)
}

/** Launcher content contains only metadata, never transcripts, paths or audio. */
internal fun widgetRecordings(records: List<SavedRecording>): List<WidgetRecording> = records.asSequence()
    .filter { it.kind == SavedRecordingKind.RECORD && it.status in visibleStatuses }
    .sortedWith(compareByDescending<SavedRecording> { it.createdAt }.thenByDescending { it.id })
    .take(3).map { WidgetRecording(it.id, it.createdAt, it.durationSeconds) }.toList()

private val visibleStatuses = setOf(SavedRecordingStatus.PENDING, SavedRecordingStatus.UPLOADING, SavedRecordingStatus.COMPLETE,
    SavedRecordingStatus.FAILED, SavedRecordingStatus.INTERRUPTED)

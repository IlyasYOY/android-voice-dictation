package io.github.ilyasyoy.voicedictation.widget

import io.github.ilyasyoy.voicedictation.data.HistoryCapacity
import io.github.ilyasyoy.voicedictation.data.SavedRecording
import io.github.ilyasyoy.voicedictation.data.SavedRecordingKind
import io.github.ilyasyoy.voicedictation.data.SavedRecordingStatus
import io.github.ilyasyoy.voicedictation.data.TextProcessingStatus
import io.github.ilyasyoy.voicedictation.session.RecordingRecoveryState
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetDataTest {
    private val complete = SavedRecording("base", 100, 100, SavedRecordingStatus.COMPLETE, 10,
        transcript = "one two three four", processedText = "one two", processingStatus = TextProcessingStatus.COMPLETE)

    @Test fun summaryMatchesTheAppAndDoesNotInventPaceOrUnavailableZeros() {
        val state = RecordingRecoveryState(records = listOf(complete), capacity = HistoryCapacity(readable = true))
        assertEquals(WidgetStats(1, 4, 12), widgetStats(state))
        assertEquals(WidgetStats(0, 0, null), widgetStats(state.copy(records = emptyList())))
        assertEquals(WidgetStats(null, null, null), widgetStats(state.copy(storageProblem = true)))
        assertEquals(WidgetStats(null, null, null), widgetStats(state.copy(capacity = HistoryCapacity(readable = false))))
    }

    @Test fun historyShowsOnlyThreeMostRecentAudioMetadataRows() {
        val rows = listOf(complete.copy(id = "b", createdAt = 200),
            complete.copy(id = "deleted", createdAt = 900, status = SavedRecordingStatus.DELETING),
            complete.copy(id = "legacy", createdAt = 800, kind = SavedRecordingKind.LEGACY_TEXT),
            complete.copy(id = "capturing", createdAt = 700, status = SavedRecordingStatus.CAPTURING),
            complete.copy(id = "d", createdAt = 400, status = SavedRecordingStatus.FAILED, durationSeconds = 5),
            complete.copy(id = "c", createdAt = 300), complete)
        assertEquals(listOf(WidgetRecording("d", 400, 5), WidgetRecording("c", 300, 10), WidgetRecording("b", 200, 10)),
            widgetRecordings(rows))
    }
}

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

    @Test fun historyIncludesEverySavedRowInAppOrder() {
        val saved = (100 downTo 1).map { index ->
            complete.copy(id = "record-$index", createdAt = index.toLong())
        }
        val legacy = complete.copy(id = "legacy", kind = SavedRecordingKind.LEGACY_TEXT)
        val rows = listOf(complete.copy(id = "deleted", status = SavedRecordingStatus.DELETING),
            complete.copy(id = "capturing", status = SavedRecordingStatus.CAPTURING)) + saved + legacy
        val visible = widgetRecordings(rows)
        assertEquals(101, visible.size)
        assertEquals(saved.map { it.id } + "legacy", visible.map { it.id })
        assertEquals(1L, visible[99].createdAt)
        assertEquals(10, visible.first().durationSeconds)
    }
}

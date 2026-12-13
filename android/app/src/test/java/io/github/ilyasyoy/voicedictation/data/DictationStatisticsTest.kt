package io.github.ilyasyoy.voicedictation.data

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DictationStatisticsTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun row(n: Int, text: String, status: SavedRecordingStatus = SavedRecordingStatus.COMPLETE) =
        SavedRecording(n.toString(), n.toLong(), n.toLong(), status, durationSeconds = 40, transcript = text)

    @Test fun summarizesSavedResultsAndWordsWithoutInventingLegacyTimes() {
        val rows = listOf(row(1, "Привет, world!"), row(2, "Ещё три другие слова").copy(onDevice = true),
            row(3, "Один два три четыре пять шесть").copy(editingSkipped = true),
            row(4, "", SavedRecordingStatus.FAILED), row(5, "", SavedRecordingStatus.CAPTURING),
            row(6, "", SavedRecordingStatus.DELETING), row(7, "", SavedRecordingStatus.UNAVAILABLE))
        val stats = dictationStatistics(rows)
        assertEquals(4, stats.saved)
        assertEquals(3, stats.recognized)
        assertEquals(1, stats.noResult)
        assertEquals(12, stats.words)
        assertEquals(4, stats.meanWords)
        assertEquals(2, stats.minWords)
        assertEquals(6, stats.maxWords)
        assertTrue(stats.recognitionTime.isEmpty())
        assertNull(stats.editingTime)
    }

    @Test fun newestHundredAndMeasuredRoutesStaySeparate() {
        val rows = (1..110).map { row(it, if (it <= 10) "excluded words" else "kept") }.reversed()
        val measured = rows.map {
            when (it.id.toInt()) {
                in 101..110 -> it.copy(recognitionMillis = it.id.toLong())
                100 -> it.copy(onDevice = true, recognitionMillis = 20)
                99 -> it.copy(onDevice = true, recognitionFallback = true, recognitionMillis = 150)
                else -> it
            }
        }
        val stats = dictationStatistics(measured)
        assertEquals(100, stats.saved)
        assertEquals(100, stats.words)
        assertEquals(DictationPace(2, 2), stats.pace)
        assertEquals(StageTime(10, 105.5, 109L), stats.recognitionTime[RecognitionTimingSource.OPEN_AI])
        assertEquals(StageTime(1, 20.0, null), stats.recognitionTime[RecognitionTimingSource.PARAKEET])
        assertEquals(StageTime(1, 150.0, null), stats.recognitionTime[RecognitionTimingSource.FALLBACK])
    }

    @Test fun paceUsesSameAudioForOriginalAndFinalAndWeightsByDuration() {
        val edited = row(1, "one two three four five six").copy(durationSeconds = 10,
            processedText = "four five six", successfulEditorModel = "gpt-6-luna",
            processingStatus = TextProcessingStatus.FAILED)
        val unchanged = row(2, "one two three four five six").copy(durationSeconds = 50, editingSkipped = true)
        val noDuration = row(3, "not part of either rate").copy(durationSeconds = 0)
        val legacyText = row(4, "text only").copy(kind = SavedRecordingKind.LEGACY_TEXT)
        val failed = row(5, "old failed text", SavedRecordingStatus.FAILED)
        val stats = dictationStatistics(listOf(edited, unchanged, noDuration, legacyText, failed))
        assertEquals(DictationPace(12, 9), stats.pace)
    }

    @Test fun paceIsHiddenWithoutAudioDurationAndWorksWithoutEditing() {
        val row = row(1, "два слова").copy(durationSeconds = 8, editingSkipped = true)
        assertNull(dictationStatistics(listOf(row.copy(durationSeconds = 0))).pace)
        assertEquals(DictationPace(15, 15), dictationStatistics(listOf(row)).pace)
    }

    @Test fun failedEditRetryDoesNotRelabelTheLastSuccessfulEdit() {
        val root = temporary.newFolder()
        val store = RecordingRepository(root)
        val clip = store.allocate().also { it.writeText("synthetic"); store.finalized(it) }
        val upload = checkNotNull(store.beginUpload(clip))
        assertTrue(store.complete(upload, "raw words", recognitionMillis = 895L))
        val a = checkNotNull(store.beginProcessing(upload.id, TextProcessingSettings(model = "gpt-6-luna")))
        assertTrue(store.completeProcessing(a, "different", 220L))
        val b = checkNotNull(store.beginProcessing(upload.id, TextProcessingSettings(model = "gpt-6")))
        store.endProcessing(b)
        val restored = dictationStatistics(RecordingRepository(root).records())
        assertEquals("gpt-6-luna", restored.topEditor)
        assertEquals(1, restored.edited)
        assertEquals(2, restored.editedWords)
        assertEquals(StageTime(1, 220.0, null), restored.editingTime)
        assertEquals(StageTime(1, 895.0, null), restored.recognitionTime[RecognitionTimingSource.OPEN_AI])
    }

    @Test fun replayReplacesRecognitionTimingOnTheSameRecording() {
        val root = temporary.newFolder()
        val store = RecordingRepository(root)
        val clip = store.allocate().also { it.writeText("synthetic"); store.finalized(it) }
        val upload = checkNotNull(store.beginUpload(clip))
        assertTrue(store.complete(upload, "local", onDevice = true, recognitionMillis = 43L))
        store.finishCloudReplay(checkNotNull(store.beginCloudReplay(upload.id)), "cloud words", 88L)
        val stats = dictationStatistics(RecordingRepository(root).records())
        assertEquals(1, stats.saved)
        assertEquals(2, stats.words)
        assertEquals(mapOf(RecognitionTimingSource.OPEN_AI to StageTime(1, 88.0, null)), stats.recognitionTime)
    }
}

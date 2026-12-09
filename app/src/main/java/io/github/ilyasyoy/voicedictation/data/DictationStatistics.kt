package io.github.ilyasyoy.voicedictation.data

import kotlin.math.ceil
import kotlin.math.roundToInt

internal enum class RecognitionTimingSource { OPEN_AI, PARAKEET, FALLBACK }
internal data class StageTime(val samples: Int, val meanMillis: Double, val p90Millis: Long?)
internal data class DictationPace(val originalWordsPerMinute: Int, val finalWordsPerMinute: Int)
internal data class DictationStatistics(
    val saved: Int,
    val recognized: Int,
    val words: Int,
    val meanWords: Int?,
    val minWords: Int?,
    val maxWords: Int?,
    val recognitionTime: Map<RecognitionTimingSource, StageTime>,
    val edited: Int,
    val editedWords: Int,
    val editingTime: StageTime?,
    val topEditor: String?,
    val pace: DictationPace? = null,
) {
    val noResult: Int get() = saved - recognized
}

private val word = Regex("""[\p{L}\p{N}][\p{L}\p{M}\p{N}]*(?:['’\-][\p{L}\p{N}][\p{L}\p{M}\p{N}]*)*""")
private fun wordCount(text: String) = word.findAll(text).count()

private fun stageTime(samples: List<Long>): StageTime? {
    if (samples.isEmpty()) return null
    val p90 = if (samples.size >= 10) samples.sorted()[ceil(samples.size * .90).toInt() - 1] else null
    return StageTime(samples.size, samples.average(), p90)
}

internal fun dictationStatistics(records: List<SavedRecording>): DictationStatistics {
    val saved = records.asSequence()
        .filter { it.status !in setOf(SavedRecordingStatus.CAPTURING, SavedRecordingStatus.DELETING, SavedRecordingStatus.UNAVAILABLE) }
        .sortedWith(compareByDescending<SavedRecording> { it.createdAt }.thenByDescending { it.id })
        .take(100).toList()
    val recognized = saved.filter { it.status == SavedRecordingStatus.COMPLETE && it.transcript.isNotBlank() }
    val words = recognized.associate { it.id to wordCount(it.transcript) }
    val edited = recognized.filter {
        it.processedText.isNotBlank() && (it.successfulEditorModel != null || it.processingStatus == TextProcessingStatus.COMPLETE)
    }
    val editedById = edited.associateBy { it.id }
    val timedAudio = recognized.filter { it.kind == SavedRecordingKind.RECORD && it.durationSeconds > 0 }
    val audioSeconds = timedAudio.sumOf { it.durationSeconds.toLong() }
    val pace = if (audioSeconds > 0) {
        val originalWords = timedAudio.sumOf { words.getValue(it.id).toLong() }
        val finalWords = timedAudio.sumOf {
            (editedById[it.id]?.let { edit -> wordCount(edit.processedText) } ?: words.getValue(it.id)).toLong()
        }
        DictationPace((originalWords * 60.0 / audioSeconds).roundToInt(),
            (finalWords * 60.0 / audioSeconds).roundToInt())
    } else null
    val editor = edited.mapNotNull { (it.successfulEditorModel ?: it.processingModel).takeIf(String::isNotBlank) }
        .groupingBy { it }.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).firstOrNull()?.key
    val timings = recognized.groupBy {
        when {
            it.recognitionFallback -> RecognitionTimingSource.FALLBACK
            it.onDevice -> RecognitionTimingSource.PARAKEET
            else -> RecognitionTimingSource.OPEN_AI
        }
    }.mapNotNull { (source, rows) -> stageTime(rows.mapNotNull { it.recognitionMillis })?.let { source to it } }.toMap()
    return DictationStatistics(saved.size, recognized.size, words.values.sum(),
        words.values.takeIf { it.isNotEmpty() }?.average()?.roundToInt(),
        words.values.minOrNull(), words.values.maxOrNull(), timings, edited.size,
        edited.sumOf { words.getValue(it.id) }, stageTime(edited.mapNotNull { it.editingMillis }), editor, pace)
}

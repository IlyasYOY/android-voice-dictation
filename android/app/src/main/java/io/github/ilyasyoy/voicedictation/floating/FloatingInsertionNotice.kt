package io.github.ilyasyoy.voicedictation.floating

/** A transient confirmation belongs to the editor where the write was actually verified. */
internal class FloatingInsertionNotice {
    private var editor: EditorToken? = null
    val active get() = editor != null

    fun complete(result: InsertionResult, origin: EditorToken): Boolean {
        editor = origin.takeIf { result == InsertionResult.INSERTED }
        return active
    }

    fun dropIfEditorChanged(current: EditorToken): Boolean {
        if (editor?.sameEditor(current) != false) return false
        clear()
        return true
    }

    fun clear() { editor = null }

    companion object { const val DurationMs = 3_200L }
}

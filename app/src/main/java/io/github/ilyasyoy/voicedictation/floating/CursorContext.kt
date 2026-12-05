package io.github.ilyasyoy.voicedictation.floating

/** Bounded, ephemeral recognition hints; nothing from this policy is persisted. */
internal object CursorContext {
    const val BEFORE = 160
    const val AFTER = 80

    fun eligible(editor: EditorToken): Boolean = editor.session > 0 && EditorPolicy.allowed(editor) &&
        editor.selectionStart >= 0 && editor.selectionEnd == editor.selectionStart &&
        editor.composingStart < 0 && editor.composingEnd < 0

    fun sameTarget(origin: EditorToken, current: EditorToken?): Boolean =
        current != null && eligible(origin) && eligible(current) && origin.sameEditor(current) &&
            origin.selectionStart == current.selectionStart

    fun prompt(editor: EditorToken, surrounding: EditorSurrounding?): String? {
        // Unlike insertion, optional cloud context requires a known absolute cursor offset.
        if (!eligible(editor) || surrounding == null || surrounding.offset < 0 ||
            !surrounding.matchesCaret(editor)) return null
        val caret = surrounding.start
        val text = surrounding.text
        val before = cleaned(text.subSequence(maxOf(0, caret - BEFORE), caret))
        val after = cleaned(text.subSequence(caret, caret + minOf(AFTER, text.length - caret)))
        if (before.none { it.isLetterOrDigit() } && after.none { it.isLetterOrDigit() }) return null
        return "Nearby existing text for spelling/context only; do not copy it unless spoken. " +
            "Before cursor: ‹$before›. After cursor: ‹$after›."
    }

    private fun cleaned(input: CharSequence): String = buildString {
        input.forEachIndexed { index, c ->
            when {
                c.isHighSurrogate() && (index == input.lastIndex || !input[index + 1].isLowSurrogate()) -> Unit
                c.isLowSurrogate() && (index == 0 || !input[index - 1].isHighSurrogate()) -> Unit
                c.isWhitespace() -> append(' ')
                c.isISOControl() || c in "\u202A\u202B\u202C\u202D\u202E\u2066\u2067\u2068\u2069" -> Unit
                c == '‹' || c == '›' -> append(' ')
                else -> append(c)
            }
        }
    }.trim()
}

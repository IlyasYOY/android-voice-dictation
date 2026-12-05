package io.github.ilyasyoy.voicedictation.floating

import org.junit.Assert.*
import org.junit.Test

class CursorContextTest {
    private val editor = EditorToken("example.notes", 1, "field", 2, 20, 20, false, false, 1, 0, -1, -1)

    @Test fun `bounded hint includes both sides but excludes outer text`() {
        val left = "outer-private" + "a".repeat(155) + " Rex "
        val right = "Neovim " + "b".repeat(73) + "outer-private"
        val token = editor.copy(selectionStart = left.length + 37, selectionEnd = left.length + 37)
        val prompt = CursorContext.prompt(token, EditorSurrounding(left + right, 37, left.length, left.length))!!
        assertTrue(prompt.contains("Rex"))
        assertTrue(prompt.contains("Neovim"))
        assertFalse(prompt.contains("outer-private"))
    }

    @Test fun `empty unsupported malformed and stale buffers are not context`() {
        val text = "Rex and Neovim"
        for (sample in listOf(
            null, EditorSurrounding("    ", 19, 1, 1), EditorSurrounding(text, -1, 4, 4),
            EditorSurrounding(text, 20, 4, 4), EditorSurrounding(text, 18, 2, 3),
            EditorSurrounding(text, 18, -1, -1), EditorSurrounding(text, 20, 100, 100),
        )) assertNull(CursorContext.prompt(editor, sample))
    }

    @Test fun `password sensitive numeric no personalized learning or composing fields are excluded`() {
        val sample = EditorSurrounding("Rex", 20, 0, 0)
        for (target in listOf(
            editor.copy(password = true), editor.copy(sensitive = true), editor.copy(inputType = 2),
            editor.copy(inputType = 0x81), editor.copy(imeOptions = 0x1000000), editor.copy(viewId = "card_number"),
            editor.copy(selectionEnd = 21), editor.copy(composingStart = 16, composingEnd = 20), editor.copy(session = 0),
        )) assertNull(CursorContext.prompt(target, sample))
    }

    @Test fun `same target requires same app instance field and caret`() {
        assertTrue(CursorContext.sameTarget(editor, editor.copy()))
        for (changed in listOf(null, editor.copy(packageName = "example.mail"), editor.copy(windowId = 3),
            editor.copy(viewId = "another"), editor.copy(session = 6), editor.copy(selectionStart = 0, selectionEnd = 0),
            editor.copy(sensitive = true))) assertFalse(CursorContext.sameTarget(editor, changed))
    }
}

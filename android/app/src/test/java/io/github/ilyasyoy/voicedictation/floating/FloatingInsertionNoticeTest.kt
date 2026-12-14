package io.github.ilyasyoy.voicedictation.floating

import org.junit.Assert.*
import org.junit.Test

class FloatingInsertionNoticeTest {
    private val origin = EditorToken("fixture.messages", 1, "body", 2, 7, 7, false, false, 1, 0, -1, -1)

    @Test fun onlyVerifiedInsertionCanShowSuccess() {
        val notice = FloatingInsertionNotice()
        assertFalse(notice.active)
        for (result in InsertionResult.entries) {
            assertTrue(notice.complete(InsertionResult.INSERTED, origin))
            assertEquals(result == InsertionResult.INSERTED, notice.complete(result, origin))
            assertEquals(result == InsertionResult.INSERTED, notice.active)
        }
    }

    @Test fun successSurvivesCaretAdvancementButCannotMoveToAnotherEditor() {
        val notice = FloatingInsertionNotice()
        notice.complete(InsertionResult.INSERTED, origin)
        assertFalse(notice.dropIfEditorChanged(origin.copy(selectionStart = 12, selectionEnd = 12)))
        assertTrue(notice.active)
        assertTrue(notice.dropIfEditorChanged(origin.copy(viewId = "reply")))
        assertFalse(notice.active)
        assertFalse(notice.dropIfEditorChanged(origin))
        assertFalse(notice.active)
    }

    @Test fun clearingForTimeoutOrNewRecordingCannotReviveOldSuccess() {
        val notice = FloatingInsertionNotice()
        notice.complete(InsertionResult.INSERTED, origin)
        notice.clear()
        assertFalse(notice.active)
        assertFalse(notice.dropIfEditorChanged(origin))
        assertFalse(notice.active)
    }
}

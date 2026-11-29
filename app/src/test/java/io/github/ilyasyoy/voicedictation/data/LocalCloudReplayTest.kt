package io.github.ilyasyoy.voicedictation.data

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class LocalCloudReplayTest {
    @Test fun localSourceSurvivesRestartAndFailedCloudReplayThenUpdatesSameRow() {
        val root = Files.createTempDirectory("local-replay").toFile()
        try {
            val store = RecordingRepository(root)
            val audio = store.allocate().apply { writeBytes(byteArrayOf(1, 2, 3)) }
            store.finalized(audio)
            val token = checkNotNull(store.beginUpload(audio))
            assertTrue(store.complete(token, "local text", onDevice = true))
            val reopened = RecordingRepository(root)
            assertTrue(checkNotNull(reopened.record(token.id)).onDevice)
            val failed = checkNotNull(reopened.beginCloudReplay(token.id))
            assertFalse(reopened.discard(token.id))
            reopened.finishCloudReplay(failed, null)
            assertEquals("local text", reopened.record(token.id)?.transcript)
            assertTrue(checkNotNull(reopened.record(token.id)).onDevice)
            val success = checkNotNull(reopened.beginCloudReplay(token.id))
            reopened.finishCloudReplay(success, "cloud text")
            val final = RecordingRepository(root)
            assertEquals("cloud text", final.record(token.id)?.transcript)
            assertFalse(checkNotNull(final.record(token.id)).onDevice)
            assertEquals(1, final.records().size)
            assertArrayEquals(byteArrayOf(1, 2, 3), final.audio(token.id).readBytes())
        } finally { root.deleteRecursively() }
    }
}

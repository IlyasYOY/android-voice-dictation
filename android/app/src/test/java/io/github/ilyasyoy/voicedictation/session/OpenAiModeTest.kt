package io.github.ilyasyoy.voicedictation.session

import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class OpenAiModeTest {
    @Test fun enabledModeRejectsEveryCloudActionUntilExplicitlyReenabled() = runTest {
        val writes = mutableListOf<Boolean>()
        val mode = OpenAiMode(false) { writes += it; true }
        assertEquals("cloud", mode.request { "cloud" })
        assertTrue(mode.setLocalOnly(true))
        repeat(3) {
            val result = runCatching { mode.request { fail("Must not start cloud request") } }
            assertTrue(result.exceptionOrNull() is CloudDisabled)
        }
        assertTrue(mode.setLocalOnly(false))
        assertEquals("cloud again", mode.request { "cloud again" })
        assertEquals(listOf(true, false), writes)
    }

    @Test fun switchCancelsExistingTransportAndDoesNotRestartIt() = runTest {
        val mode = OpenAiMode(false) { true }
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val call = async {
            runCatching {
                mode.request {
                    started.complete(Unit)
                    try { awaitCancellation() } finally { stopped.complete(Unit) }
                }
            }
        }
        started.await()
        assertTrue(mode.setLocalOnly(true))
        stopped.await()
        assertTrue(call.await().exceptionOrNull() is CloudDisabled)
        assertTrue(mode.setLocalOnly(false))
        assertTrue(call.isCompleted)
    }

    @Test fun aFailedSettingsWriteDoesNotSilentlyTurnCloudBackOn() = runTest {
        val mode = OpenAiMode(true) { false }
        assertFalse(mode.setLocalOnly(false))
        assertTrue(mode.localOnly.value)
        assertTrue(runCatching { mode.request { "cloud" } }.exceptionOrNull() is CloudDisabled)
    }

    @Test fun localOnlyRoutesLocallyEvenWithNetworkAndNeverUploadsWhenMissingModel() = runTest {
        assertEquals(RoutedTranscript("text", true), routeTranscription(true, true, 200,
            cloud = { error("Cloud disabled") }, local = { "text" }, localOnly = true))
        val missing = runCatching { routeTranscription(true, false, 200,
            cloud = { error("Cloud disabled") }, local = { error("No model") }, localOnly = true) }
        assertTrue(missing.exceptionOrNull() is OfflineModelRequired)
    }
}

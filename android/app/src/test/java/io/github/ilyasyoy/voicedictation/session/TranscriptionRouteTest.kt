package io.github.ilyasyoy.voicedictation.session

import io.github.ilyasyoy.voicedictation.data.ApiFailure
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class TranscriptionRouteTest {
    @Test fun airplaneModeAndMissingCredentialUseOnlyLocalWhenInstalled() = runTest {
        val result = routeTranscription(false, true, 1000, cloud = { error("Unexpected upload") }, local = { "text" })
        assertEquals(RoutedTranscript("text", true), result)
    }

    @Test fun workingCloudNeverInvokesLocal() = runTest {
        val result = routeTranscription(true, true, 1000, cloud = { "cloud" }, local = { error("Unexpected fallback") })
        assertEquals(RoutedTranscript("cloud", false), result)
    }

    @Test fun connectedButUnreachableOrUnavailableFallsBackWithoutRetryingCloud() = runTest {
        for (error in listOf(SocketTimeoutException(), ApiFailure(503), ApiFailure(403, unavailable = true), ApiFailure(404, unavailable = true))) {
            var cloudRequests = 0
            val result = routeTranscription(true, true, 1000, cloud = { cloudRequests++; throw error }, local = { "text" })
            assertEquals(RoutedTranscript("text", true, afterCloudAttempt = true), result)
            assertEquals(1, cloudRequests)
        }
    }

    @Test fun credentialErrorsAndCancellationDoNotTriggerFallback() = runTest {
        for (error in listOf(ApiFailure(401), ApiFailure(403), CancellationException())) {
            try {
                routeTranscription(true, true, 1000, cloud = { throw error }, local = { fail("Unexpected fallback"); "" })
                fail("Expected original failure")
            } catch (e: Exception) {
                // Coroutine stack-trace recovery may wrap/copy CancellationException.
                assertEquals(error.javaClass, e.javaClass)
                if (e is ApiFailure) assertEquals((error as ApiFailure).status, e.status)
            }
        }
    }

    @Test fun undownloadedModelNeverRunsLocalAndDeadlineEnablesFallback() = runTest {
        assertEquals(RoutedTranscript("cloud", false),
            routeTranscription(true, false, 1000, cloud = { "cloud" }, local = { error("Model absent") }))
        assertEquals(RoutedTranscript("text", true, afterCloudAttempt = true),
            routeTranscription(true, true, 100, cloud = { awaitCancellation() }, local = { "text" }))
    }
}

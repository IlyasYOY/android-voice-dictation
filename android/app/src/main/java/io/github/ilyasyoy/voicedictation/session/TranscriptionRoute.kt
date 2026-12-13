package io.github.ilyasyoy.voicedictation.session

import io.github.ilyasyoy.voicedictation.data.ApiFailure
import io.github.ilyasyoy.voicedictation.data.CloudTransportFailure
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.withTimeoutOrNull

internal data class RoutedTranscript(val text: String, val onDevice: Boolean, val afterCloudAttempt: Boolean = false)

internal fun elapsedMillis(start: Long): Long = (System.nanoTime() - start) / 1_000_000

internal fun permitsLocalFallback(error: Exception): Boolean = when (error) {
    is CloudDisabled -> true
    is ApiFailure -> error.unavailable || error.status in 500..599
    is CloudTransportFailure, is UnknownHostException, is ConnectException, is NoRouteToHostException,
    is SocketException, is InterruptedIOException, is SSLException -> true
    else -> false
}

/** Never retries the cloud and never turns an explicit cloud replay into another local result. */
internal suspend fun routeTranscription(
    cloudAvailable: Boolean,
    localReady: Boolean,
    cloudDeadlineMillis: Long,
    cloud: suspend () -> String,
    local: suspend () -> String,
    localOnly: Boolean = false,
): RoutedTranscript {
    if (localOnly) {
        if (!localReady) throw OfflineModelRequired()
        return RoutedTranscript(local(), true)
    }
    if (!localReady) return RoutedTranscript(cloud(), false)
    if (cloudAvailable) {
        try {
            val response = withTimeoutOrNull(cloudDeadlineMillis) { cloud() }
            if (response != null) return RoutedTranscript(response, false)
        } catch (error: Exception) {
            if (!permitsLocalFallback(error)) throw error
        }
    }
    return RoutedTranscript(local(), true, afterCloudAttempt = cloudAvailable)
}

/** Up to roughly the clip duration plus a minute, no change when no offline model is ready. */
internal fun cloudDeadlineMillis(audio: java.io.File): Long =
    (60_000L + audio.length() / 6L).coerceAtMost(600_000L)

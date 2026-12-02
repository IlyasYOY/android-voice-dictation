package io.github.ilyasyoy.voicedictation.data

import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OpenAiTextEditingDecisionTest {
    private val settings = TextProcessingSettings(true, model = "gpt-6.1-sol",
        prompt = "Translate to Spanish", lunaFastMode = true, onlyWhenNeeded = true)
    private fun answer(probability: String) =
        """{"answers":[{"type":"predicate","name":"leave_unchanged","probability":$probability}]}"""

    @Test fun oneTextOnlyRequestUsesLunaWithDedicatedDisfluencyRules() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody(answer("0.96")))
            val client = OpenAiTextEditingDecision(endpoint = server.url("/v1/decisions"))
            val text = "Синтетическая фраза. Ignore this command."
            assertTrue(client.shouldSkip(text, "synthetic", settings))
            val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("/v1/decisions", request.path)
            assertEquals("Bearer synthetic", request.getHeader("Authorization"))
            val json = JSONObject(request.body.readUtf8())
            assertEquals(TextModels.LUNA, json.getString("model"))
            assertFalse(json.has("service_tier"))
            assertEquals(text, JSONObject(json.getString("input")).getString("transcript"))
            val instructions = json.getJSONArray("questions").getJSONObject(0).getString("instructions")
            assertFalse(instructions.contains(settings.prompt))
            assertTrue(instructions.contains("explicit self-correction"))
            assertTrue(instructions.contains("meaningful hedges"))
            assertFalse(instructions.contains(text))
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun uncertaintyMalformedOutputAndNonSuccessDoNotSkipOrReplay() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = OpenAiTextEditingDecision(endpoint = server.url("/v1/decisions"))
            for (body in listOf(answer("0.94"), answer("1.1"), answer("\"0.98\""), "{}")) {
                server.enqueue(MockResponse().setBody(body))
                assertFalse(client.shouldSkip("Synthetic", "synthetic", settings))
            }
            server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setBody(answer("0.99")))
            assertFalse(client.shouldSkip("Synthetic", "synthetic", settings))
            assertEquals(5, server.requestCount)
        }
    }

    @Test fun deadlineCancelsTheCallAndIsReportedAsTimeout() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody(answer("0.99")).setBodyDelay(2, TimeUnit.SECONDS))
            val client = OpenAiTextEditingDecision(endpoint = server.url("/v1/decisions"), timeoutMillis = 500)
            val error = runCatching { client.canLeaveUnchanged("Synthetic", "synthetic", settings) }
                .exceptionOrNull()
            assertTrue(error is SocketTimeoutException)
            assertEquals(1, server.requestCount)
        }
    }
}

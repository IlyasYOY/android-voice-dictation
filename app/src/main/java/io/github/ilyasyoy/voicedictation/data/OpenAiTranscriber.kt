package io.github.ilyasyoy.voicedictation.data

import io.github.ilyasyoy.voicedictation.diagnostics.*

import io.github.ilyasyoy.voicedictation.domain.AudioPolicy
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import org.json.JSONObject

fun interface Transcriber {
    suspend fun transcribe(audio: File, key: String): String
    suspend fun transcribe(audio: File, key: String, contextPrompt: String?): String = transcribe(audio, key)
}
class ApiFailure(val status: Int, val unavailable: Boolean = false) : IOException()
class InvalidTranscript : IOException()
internal class CloudTransportFailure(cause: IOException) : IOException(cause)

/** Endpoint injection is for tests only; the shipped application always uses HTTPS OpenAI. */
class OpenAiTranscriber(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(10, TimeUnit.MINUTES).connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES).writeTimeout(2, TimeUnit.MINUTES).followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).build(),
    private val endpoint: HttpUrl = "https://api.openai.com/v1/audio/transcriptions".toHttpUrl(),
    private val keywords: () -> List<String> = { emptyList() },
) : Transcriber {
    override suspend fun transcribe(audio: File, key: String): String = transcribe(audio, key, null)

    override suspend fun transcribe(audio: File, key: String, contextPrompt: String?): String {
        Diagnostics.record(DiagnosticArea.NETWORK, DiagnosticAction.START)
        try {
            return requestTranscript(audio, key, contextPrompt).also { Diagnostics.record(DiagnosticArea.NETWORK, DiagnosticAction.STOP) }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            Diagnostics.record(DiagnosticArea.NETWORK, DiagnosticAction.CANCEL, DiagnosticCode.CANCELLED)
            throw cancel
        } catch (error: Exception) {
            Diagnostics.failure(DiagnosticArea.NETWORK, DiagnosticAction.PROCESS, error)
            throw error
        }
    }
    private suspend fun requestTranscript(audio: File, key: String, contextPrompt: String?): String {
        require(audio.length() in 1..AudioPolicy.UPLOAD_BYTES)
        require(key.isNotBlank() && key.none { it.isWhitespace() || it.code < 32 })
        val words = keywords().toList()
        // Repeat the documented multipart array field; do not turn terms into instructions/prompt.
        words.forEach { VocabularyRepository.validated(it, emptyList()) }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", "gpt-transcribe")
            .addFormDataPart("response_format", "json")
            .addFormDataPart("file", "dictation.m4a", audio.asRequestBody("audio/mp4".toMediaType()))
            .apply {
                words.forEach { addFormDataPart("keywords[]", it) }
                if (!contextPrompt.isNullOrBlank()) addFormDataPart("prompt", contextPrompt)
            }
            .build()
        val call = client.newCall(Request.Builder().url(endpoint)
            .header("Authorization", "Bearer $key").post(body.singleAttempt()).build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(CloudTransportFailure(e))
                }
                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (!it.isSuccessful) {
                                // Inspect only a bounded, allowlisted signal. Never persist provider bodies.
                                val status = it.code
                                val code = if (status in setOf(403, 404)) runCatching {
                                    JSONObject(it.peekBody(8192).string()).optJSONObject("error")?.optString("code")
                                }.getOrNull() else null
                                throw ApiFailure(status, code in setOf("unsupported_country_region_territory", "model_not_found", "model_not_available"))
                            }
                            // Bound memory without exposing server messages, audio or credentials in logs/UI.
                            val source = it.body?.source() ?: throw InvalidTranscript()
                            val payload = try {
                                if (source.request(1_000_001)) throw InvalidTranscript()
                                source.readUtf8()
                            } catch (e: InvalidTranscript) { throw e }
                            catch (e: IOException) { throw CloudTransportFailure(e) }
                            val json = JSONObject(payload)
                            val text = json.opt("text") as? String ?: throw InvalidTranscript()
                            text.trim().ifEmpty { throw InvalidTranscript() }
                        }
                    }
                    if (continuation.isActive) result.fold(continuation::resume, continuation::resumeWithException)
                }
            })
        }
    }
}

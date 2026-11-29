package io.github.ilyasyoy.voicedictation.session

import io.github.ilyasyoy.voicedictation.diagnostics.*

import android.content.Context
import android.net.ConnectivityManager
import io.github.ilyasyoy.voicedictation.offline.ParakeetModel
import java.io.File
import io.github.ilyasyoy.voicedictation.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Application composition root. Shared transports/storage; fresh audio and lifecycle per owner. */
internal object DictationSessions {
    private var sharedFileTranscription: Transcriber? = null
    @Synchronized private fun fileTranscription(context: Context): Transcriber {
        sharedFileTranscription?.let { return it }
        val app = context.applicationContext
        val provider = OpenAiTranscriber(keywords = { AndroidVocabularyStorage.repository(app).snapshot() })
        return Transcriber { audio, key -> withContext(Dispatchers.IO) { provider.transcribe(audio, key) } }
            .also { sharedFileTranscription = it }
    }
    private var keys: ApiKeyStore? = null
    @Synchronized private fun keys(context: Context): ApiKeyStore =
        keys ?: AndroidApiKeyStore(context.applicationContext).also { keys = it }

    fun prepare(context: Context) {
        runCatching {AndroidRecordingStorage.repository(context)}
            .onSuccess {RecordingRecovery.processOwned.attach(it)}
            .onFailure {Diagnostics.failure(DiagnosticArea.RECOVERY, DiagnosticAction.STORAGE, it);RecordingRecovery.processOwned.storageUnavailable()}
    }

    fun create(context: Context, scope: CoroutineScope, keyStore: ApiKeyStore? = null,
               fileTranscriber: Transcriber? = null, mainDraft:Boolean=false): DictationSession {
        val app = context.applicationContext
        prepare(app)
        val offline = ParakeetModel.get(app)
        return DictationSession(scope, DeferredAudioRecorder {prepare(app);AndroidAudioRecorder(app)}, fileTranscriber ?: fileTranscription(app),
            keyStore ?: keys(app),
            StoredRecordingRetention({AndroidRecordingStorage.repository(app)},mainDraft),
            processingSettings = { TextProcessingPreferences(app).read() },
            localTranscriber = if (fileTranscriber == null) ({ audio ->
                offline.transcribe(audio, AndroidVocabularyStorage.repository(app).snapshot())
            }) else null,
            localReady = { fileTranscriber == null && offline.ready },
            hasNetwork = { hasNetwork(app) })
    }

    private fun hasNetwork(context: Context) =
        context.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null

    suspend fun transcribeRetainedWithFallback(context: Context, audio: File): RoutedTranscript {
        val offline = ParakeetModel.get(context)
        val key = keys(context).load()
        return routeTranscription(key != null && hasNetwork(context), offline.ready, cloudDeadlineMillis(audio),
            cloud = {
                if (!hasNetwork(context)) throw java.net.NoRouteToHostException()
                fileTranscription(context).transcribe(audio, key ?: throw MissingSavedKey())
            },
            local = { offline.transcribe(audio, AndroidVocabularyStorage.repository(context).snapshot()) })
    }

    suspend fun transcribeRetained(context: Context, audio: File): String {
        val key=keys(context).load() ?: throw MissingSavedKey()
        return fileTranscription(context).transcribe(audio,key)
    }
    suspend fun processRetained(context: Context, id: String, settings: TextProcessingSettings): String? =
        processSavedText(AndroidRecordingStorage.repository(context), id, settings,
            loadKey = { keys(context).load() ?: throw MissingSavedKey() }, processor = OpenAiTextProcessor())
    suspend fun textModels(context: Context): List<String> {
        val key = keys(context).load() ?: throw MissingSavedKey()
        return OpenAiTextModels().list(key)
    }
}

internal class MissingSavedKey : java.io.IOException("Saved key unavailable")

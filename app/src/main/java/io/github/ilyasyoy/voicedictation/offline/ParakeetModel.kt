package io.github.ilyasyoy.voicedictation.offline

import android.content.Context
import android.os.Build
import android.os.storage.StorageManager
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

internal enum class ModelStatus { MISSING, DOWNLOADING, READY, FAILED, NO_SPACE, UNSUPPORTED }
internal data class ModelState(val status: ModelStatus, val percent: Int = 0)
internal class LocalRecognitionFailure : IOException()

internal class ParakeetModel private constructor(context: Context) {
    private val root = File(context.noBackupFilesDir, "parakeet-ultra")
    private val storage = checkNotNull(context.getSystemService(StorageManager::class.java))
    private fun allocatableSpace() = storage.getAllocatableBytes(storage.getUuidForPath(root))
    private val active = File(root, REVISION)
    private val staging = File(root, "download")
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS).build()
    private var downloadJob: Job? = null
    private val supported = Build.SUPPORTED_ABIS.any { it == "arm64-v8a" || it == "x86_64" }
    private val mutable = MutableStateFlow(ModelState(when {
        !supported -> ModelStatus.UNSUPPORTED
        installed() -> ModelStatus.READY
        else -> ModelStatus.MISSING
    }))
    val state = mutable.asStateFlow()
    val ready get() = state.value.status == ModelStatus.READY

    private fun installed() = FILES.all { item -> File(active, item.name).let { it.isFile && it.length() == item.bytes } }

    @Synchronized fun download() {
        if (!supported || ready || downloadJob?.isActive == true) return
        mutable.value = ModelState(ModelStatus.DOWNLOADING)
        downloadJob = scope.launch {
            mutex.withLock {
                try {
                    check(root.isDirectory || root.mkdirs())
                    check(staging.deleteRecursively() && staging.mkdir())
                    if (allocatableSpace() < TOTAL_BYTES + 32_000_000L) {
                        mutable.value = ModelState(ModelStatus.NO_SPACE)
                        return@withLock
                    }
                    var completed = 0L
                    for (item in FILES) {
                        transfer(item, completed)
                        completed += item.bytes
                    }
                    ensureActive()
                    check(active.deleteRecursively())
                    Files.move(staging.toPath(), active.toPath(), StandardCopyOption.ATOMIC_MOVE)
                    mutable.value = ModelState(ModelStatus.READY)
                } catch (e: CancellationException) {
                    mutable.value = ModelState(ModelStatus.MISSING)
                    throw e
                } catch (_: Exception) {
                    mutable.value = ModelState(if (runCatching { allocatableSpace() < 32_000_000L }.getOrDefault(false)) ModelStatus.NO_SPACE else ModelStatus.FAILED)
                } finally {
                    staging.deleteRecursively()
                }
            }
        }
    }

    private suspend fun transfer(item: Asset, completed: Long) = withContext(Dispatchers.IO) {
        val call = client.newCall(Request.Builder().url("$BASE/$REVISION/${item.name}").build())
        // Cancel the blocking socket read as well as the coroutine.
        coroutineScope {
            val guard = launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { call.cancel() }
            }
            try {
                call.execute().use { response ->
                    check(response.isSuccessful)
                    val body = checkNotNull(response.body)
                    val digest = MessageDigest.getInstance("SHA-256")
                    var written = 0L
                    body.byteStream().use { input ->
                        File(staging, item.name).outputStream().use { output ->
                            val buffer = ByteArray(128 * 1024)
                            while (true) {
                                ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                written += n
                                check(written <= item.bytes)
                                digest.update(buffer, 0, n)
                                output.write(buffer, 0, n)
                                mutable.value = ModelState(ModelStatus.DOWNLOADING, ((completed + written) * 100 / TOTAL_BYTES).toInt().coerceAtMost(99))
                            }
                            output.fd.sync()
                        }
                    }
                    check(written == item.bytes && digest.digest().joinToString("") { "%02x".format(it) } == item.sha)
                }
            } catch (error: IOException) {
                ensureActive()
                throw error
            } finally { guard.cancel() }
        }
    }

    @Synchronized fun cancel() {
        if (state.value.status == ModelStatus.DOWNLOADING) {
            downloadJob?.cancel()
            mutable.value = ModelState(ModelStatus.MISSING)
        }
    }
    fun remove() {
        if (!ready) return
        scope.launch { mutex.withLock {
            if (!ready) return@withLock
            mutable.value = ModelState(if (active.deleteRecursively()) ModelStatus.MISSING else ModelStatus.FAILED)
        } }
    }
    suspend fun transcribe(audio: File, words: List<String>): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!ready || !installed()) throw LocalRecognitionFailure()
            try { recognizeWithParakeet(active, audio, words) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { throw LocalRecognitionFailure() }
            catch (_: LinkageError) { throw LocalRecognitionFailure() }
        }
    }

    private data class Asset(val name: String, val bytes: Long, val sha: String)
    companion object {
        private const val BASE = "https://huggingface.co/Alexqwqw/parakeet-ultra-sherpa-onnx-int8/resolve"
        private const val REVISION = "3e585661a664da28ff5d9293c5baaca22f930b8e"
        private val FILES = listOf(
            Asset("tokens.txt", 93939, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
            Asset("bpe.vocab", 117408, "41d5e71b3591642eff088151efd7acd4e750124cc0054c8ba9fa3245187a4804"),
            Asset("encoder.int8.onnx", 652282395, "4ef28650a81a38bc05124745dcfe776ff2bca7ac1d6009893a0f87d64bdf8b43"),
            Asset("decoder.int8.onnx", 11845275, "94373c6405c8149d1c9d1e9862514e0e3e88dab1c7de18fac9d5df9c6ba5efdd"),
            Asset("joiner.int8.onnx", 6355277, "8a71aaccfdba3d451775507a889afd2257d2e754463fd81095a8c8f290f924c2"),
        )
        val TOTAL_BYTES = FILES.sumOf { it.bytes }
        private var model: ParakeetModel? = null
        @Synchronized fun get(context: Context): ParakeetModel =
            model ?: ParakeetModel(context.applicationContext).also { model = it }
    }
}

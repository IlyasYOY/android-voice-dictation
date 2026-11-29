package io.github.ilyasyoy.voicedictation.session

import android.content.Context
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class CloudDisabled : IOException()
internal class OfflineModelRequired : IOException()
private class CloudDisabledCancellation : CancellationException("OpenAI disabled")

/** One gate for the app, overlay, and both history entry points. */
internal class OpenAiMode(initialLocalOnly: Boolean, private val persist: (Boolean) -> Boolean) {
    private val lock = Any()
    private val pending = mutableSetOf<Deferred<*>>()
    private val mutable = MutableStateFlow(initialLocalOnly)
    val localOnly = mutable.asStateFlow()

    fun setLocalOnly(value: Boolean): Boolean {
        val cancelled = synchronized(lock) {
            if (value == mutable.value) return true
            if (!persist(value)) return false
            mutable.value = value
            if (value) pending.toList().also { pending.clear() } else emptyList()
        }
        cancelled.forEach { it.cancel(CloudDisabledCancellation()) }
        return true
    }

    suspend fun <T> request(block: suspend () -> T): T = supervisorScope {
        val work = async(start = CoroutineStart.LAZY) { block() }
        val allowed = synchronized(lock) {
            if (mutable.value) false else pending.add(work)
        }
        if (!allowed) {
            work.cancel()
            throw CloudDisabled()
        }
        try { work.await() }
        catch (_: CloudDisabledCancellation) {
            currentCoroutineContext().ensureActive()
            throw CloudDisabled()
        } finally {
            synchronized(lock) { pending.remove(work) }
        }
    }

    companion object {
        private var instance: OpenAiMode? = null
        @Synchronized fun get(context: Context): OpenAiMode {
            instance?.let { return it }
            val store = context.applicationContext.getSharedPreferences("openai_mode", Context.MODE_PRIVATE)
            // An unreadable preference cannot silently enable a provider for a local-only user.
            val initial = runCatching { store.getBoolean("local_only", false) }.getOrDefault(true)
            return OpenAiMode(initial) { value ->
                runCatching { store.edit().putBoolean("local_only", value).commit() }.getOrDefault(false)
            }.also { instance = it }
        }
    }
}

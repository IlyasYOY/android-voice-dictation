package io.github.ilyasyoy.voicedictation.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.ilyasyoy.voicedictation.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class VocabularyViewModel(application: Application) : AndroidViewModel(application) {
    private val mutable = MutableStateFlow(VocabularyState())
    val state = mutable.asStateFlow()
    private val mutableBusy = MutableStateFlow(true)
    val busy = mutableBusy.asStateFlow()
    private val mutableIssue = MutableStateFlow<VocabularyIssue?>(null)
    val issue = mutableIssue.asStateFlow()
    private var repository: VocabularyRepository? = null
    private val initialized = CompletableDeferred<Unit>()
    init { viewModelScope.launch {
        val store = try { withContext(Dispatchers.IO) { AndroidVocabularyStorage.repository(application) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { mutableIssue.value = VocabularyIssue.STORAGE; null }
        repository = store
        mutableBusy.value = false
        initialized.complete(Unit)
        if (store == null) return@launch
        store.state.collect { mutable.value = it }
    } }
    fun clearIssue() { mutableIssue.value = null }
    fun save(original: String?, input: String, onSuccess: () -> Unit) = mutate(onSuccess) {
        if (original == null) add(input) else edit(original, input)
    }
    fun delete(word: String) = delete(word) {}
    fun delete(word: String, onSuccess: () -> Unit) = mutate(onSuccess) { delete(word) }
    fun deleteAll(words: Set<String>, onSuccess: () -> Unit) = mutate(onSuccess) { deleteAll(words) }
    fun importWords(uri: Uri, onSuccess: (Int) -> Unit) = afterInitialization {
        var added = 0
        mutate({ onSuccess(added) }) {
            val resolver = getApplication<Application>().contentResolver
            val incoming = try {
                resolver.openInputStream(uri)?.use(VocabularyTransfer::read)
                    ?: throw VocabularyFailure(VocabularyIssue.FILE)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { throw VocabularyFailure(VocabularyIssue.FILE) }
            added = mergeWords(incoming)
        }
    }
    fun exportWords(uri: Uri, data: ByteArray, onSuccess: () -> Unit) = afterInitialization {
        perform(onSuccess) {
            try {
                val resolver = getApplication<Application>().contentResolver
                val stream = resolver.openOutputStream(uri, "wt") ?: throw VocabularyFailure(VocabularyIssue.FILE)
                stream.use { it.write(data) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { throw VocabularyFailure(VocabularyIssue.FILE) }
        }
    }
    // An Activity result may be restored before the re-created ViewModel has a store.
    private fun afterInitialization(action: () -> Unit) {
        if (initialized.isCompleted) action()
        else viewModelScope.launch { initialized.await(); action() }
    }
    fun reload() = mutate({}) { refresh(); snapshot() }
    private fun mutate(onSuccess: () -> Unit, action: VocabularyRepository.() -> Unit) = perform(onSuccess) {
        (repository ?: throw VocabularyFailure(VocabularyIssue.STORAGE)).action()
    }
    private fun perform(onSuccess: () -> Unit, action: () -> Unit) {
        if (mutableBusy.value) return
        mutableBusy.value = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                mutableIssue.value = null; onSuccess()
            } catch (e: CancellationException) { throw e }
            catch (e: VocabularyFailure) { mutableIssue.value = e.issue }
            catch (_: Exception) { mutableIssue.value = VocabularyIssue.STORAGE }
            finally { mutableBusy.value = false }
        }
    }
}

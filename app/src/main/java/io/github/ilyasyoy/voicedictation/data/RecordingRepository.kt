package io.github.ilyasyoy.voicedictation.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Properties
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

internal enum class SavedRecordingStatus { CAPTURING, PENDING, UPLOADING, FAILED, INTERRUPTED, COMPLETE, DELETING, UNAVAILABLE }
internal enum class SavedRecordingFailure { KEY, AUTH, NETWORK, SERVICE, STORAGE, OFFLINE_MODEL }
internal enum class RecordingTextSlot { MAIN, FLOATING }
internal enum class TextProcessingStatus { NONE, PROCESSING, COMPLETE, FAILED, INTERRUPTED }
internal data class TextProcessingAttempt(val id: String, val attempt: Long)
/** LEGACY_TEXT is read-only compatibility for already saved text; new capture creates RECORD only. */
internal enum class SavedRecordingKind(val storedValue: String) { RECORD("RECORD"), LEGACY_TEXT("LIVE");
    companion object { fun fromStored(value: String) = entries.first { it.storedValue == value } }
}
internal data class SavedRecordingDraft(val text:String,val sourceId:String?) {
    override fun toString()="SavedRecordingDraft(textLength=${text.length}, sourceId=$sourceId)"
}
internal interface RecordingDeletion {
    fun delete(file:File) {Files.deleteIfExists(file.toPath())}
    fun sync(directory:File) {AtomicRecordingCommit.syncDirectory(directory)}
}
internal object DurableRecordingDeletion:RecordingDeletion
internal data class HistoryRollover(val limit: Int, val throughCreatedAt: Long, val throughId: String)
internal data class SavedRecording(
    val id: String,
    val createdAt: Long,
    val updatedAt: Long,
    val status: SavedRecordingStatus,
    val durationSeconds: Int = 0,
    val transcript: String = "",
    val failure: SavedRecordingFailure? = null,
    val attempt: Long = 0,
    val legacyName: String? = null,
    val kind: SavedRecordingKind = SavedRecordingKind.RECORD,
    val partial: Boolean = false,
    val processedText: String = "",
    val processingStatus: TextProcessingStatus = TextProcessingStatus.NONE,
    val processingModel: String = "",
    val processingPrompt: String = "",
    val processingAttempt: Long = 0,
    val rollover: HistoryRollover? = null,
    val onDevice: Boolean = false,
    val editingSkipped: Boolean = false,
    val recognitionMillis: Long? = null,
    val recognitionFallback: Boolean = false,
    val successfulEditorModel: String? = null,
    val editingMillis: Long? = null,
) {
    override fun toString()="SavedRecording(id=$id, status=$status, transcriptLength=${transcript.length}, kind=$kind)"
}
internal data class RecordingUpload(val id: String, val attempt: Long)

/** File commit boundary, injectable for interruption/failure tests. Never truncates the last commit. */
internal fun interface RecordingCommit {
    fun write(target: File, values: Properties)
}

internal object AtomicRecordingCommit : RecordingCommit {
    override fun write(target: File, values: Properties) {
        val staging = File(target.parentFile, "${target.name}.tmp")
        FileOutputStream(staging).use { stream -> values.store(stream, null); stream.fd.sync() }
        Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        syncDirectory(checkNotNull(target.parentFile))
    }
    fun syncDirectory(directory: File) {
        FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
    }
}

/**
 * Private, single-process recording ledger. Each metadata replacement is atomic and synced.
 * A restarted process only restores data: it never owns a microphone, credential, editor or upload.
 * A submission token prevents a cancelled/late request from committing over a newer attempt.
 */
internal class RecordingRepository(
    private val root: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val commit: RecordingCommit = AtomicRecordingCommit,
    private val deletion:RecordingDeletion=DurableRecordingDeletion,
) {
    private val rows = linkedMapOf<String, SavedRecording>()
    private val reserved = mutableSetOf<String>()
    private var countLimit = HistoryCapacity.DEFAULT_LIMIT
    private var limitReadable = true
    private val uploading = mutableSetOf<RecordingUpload>()
    private val processing = mutableSetOf<TextProcessingAttempt>()
    private val receivedOnDevice = mutableSetOf<String>()
    private val received=mutableMapOf<String,String>() // Copy remains possible if disk commit fails.
    private val observers = CopyOnWriteArrayList<() -> Unit>()
    var migrationPending=false
        private set

    init {
        val created=root.mkdirs()
        check(created || root.isDirectory) { "Recording directory unavailable" }
        if(created)root.parentFile?.let(AtomicRecordingCommit::syncDirectory)
        readHistoryLimit()
        root.listFiles()?.filter { it.isDirectory && validId(it.name) }?.forEach { directory ->
            // A crash after the final tombstone unlink may leave an empty directory, never audio.
            if(directory.listFiles()?.isEmpty()==true) {
                runCatching {deletion.delete(directory);deletion.sync(root)}
                return@forEach
            }
            val record = try { read(directory) } catch (_: Exception) {
                SavedRecording(directory.name, directory.lastModified(), clock(), SavedRecordingStatus.UNAVAILABLE)
            }
            rows[record.id] = record
        }
        rows.values.toList().forEach { record ->
            if (record.processingStatus == TextProcessingStatus.PROCESSING) {
                val restored = record.copy(processingStatus = TextProcessingStatus.INTERRUPTED, updatedAt = clock())
                try { save(restored) } catch (_: Exception) { rows[record.id] = restored }
            }
            when (record.status) {
                SavedRecordingStatus.CAPTURING, SavedRecordingStatus.UPLOADING -> {
                    val restored=record.copy(status = SavedRecordingStatus.INTERRUPTED, updatedAt = clock())
                    try {save(restored)} catch(_:Exception) {rows[record.id]=restored.copy(failure=SavedRecordingFailure.STORAGE)}
                }
                SavedRecordingStatus.DELETING -> runCatching { erase(record.id) }
                else -> Unit
            }
        }
        trimHistory()
    }

    @Synchronized fun capacity() = HistoryCapacity(countLimit, rows.size, limitReadable)
    @Synchronized fun requireCapacity() {
        if (!limitReadable) throw IOException("History limit unavailable")
    }
    @Synchronized fun setHistoryLimit(limit: Int) {
        require(limit > 0)
        val values = Properties().apply { setProperty("format", "1"); setProperty("limit", limit.toString()) }
        try { commit.write(File(root, "history-limit.properties"), values) }
        catch (e: Exception) {
            // A directory-sync failure can happen after atomic replacement. Match the
            // visible setting instead of admitting against a stale, possibly larger limit.
            readHistoryLimit(); changed(); throw e
        }
        countLimit = limit; limitReadable = true
        changed()
    }
    private fun readHistoryLimit() {
        val setting = File(root, "history-limit.properties")
        try {
            val restored = if (!setting.exists()) HistoryCapacity.DEFAULT_LIMIT else {
                val p = Properties().apply { setting.inputStream().use { load(it) } }
                require(p.getProperty("format") == "1")
                checkNotNull(HistoryCapacity.parse(p.getProperty("limit", "")))
            }
            countLimit = restored; limitReadable = true
        } catch (_: Exception) { limitReadable = false }
    }
    private val historyOrder get() = compareBy<SavedRecording>({ it.createdAt }, { it.id })
    @Synchronized fun records(): List<SavedRecording> = rows.values.sortedWith(historyOrder.reversed())

    // Give newly kept clips a stable position even on same-millisecond starts or clock rollback.
    private fun nextCreatedAt(now: Long): Long {
        val latest = rows.values.maxOfOrNull { it.createdAt } ?: return now
        return if (latest == Long.MAX_VALUE) now else maxOf(now, latest + 1)
    }

    private fun countsForRollover(row: SavedRecording) =
        row.status !in setOf(SavedRecordingStatus.UNAVAILABLE, SavedRecordingStatus.DELETING)

    private fun rolloverFor(id: String): HistoryRollover? {
        if (!limitReadable || id !in reserved) return null
        val kept = rows.values.filter { countsForRollover(it) && (it.id == id || it.id !in reserved) }
        val excess = kept.size - countLimit
        if (excess <= 0) return null
        val last = kept.sortedWith(historyOrder)[excess - 1]
        return HistoryRollover(countLimit, last.createdAt, last.id)
    }

    // Persist the limit and the last eligible older row with the incoming recording.
    // A later setting decrease or new capture cannot move that boundary forward.
    private fun trimHistory(protectedId: String? = null) {
        if (!limitReadable) return
        val pending = rows.values.filter { it.rollover != null && countsForRollover(it) && it.id !in reserved }
        if (pending.isEmpty()) return
        val saved = rows.values.filter { countsForRollover(it) && it.id !in reserved }.sortedWith(historyOrder)
        val trimCount = pending.maxOf { row ->
            val marker = checkNotNull(row.rollover)
            val end = saved.binarySearch { older ->
                compareValues(older.createdAt, marker.throughCreatedAt).takeUnless { it == 0 }
                    ?: compareValues(older.id, marker.throughId)
            }
            val eligible = if (end < 0) -end - 1 else end + 1
            minOf(eligible, (saved.size - maxOf(marker.limit, countLimit)).coerceAtLeast(0))
        }
        for (oldest in saved.take(trimCount)) {
            if (oldest.id == protectedId || !runCatching { discard(oldest.id) }.getOrDefault(false)) return
        }
        pending.forEach { row ->
            val current = rows[row.id]
            if (current != null) runCatching { save(current.copy(rollover = null)) }
        }
    }
    @Synchronized fun pending(): List<SavedRecording> = rows.values.filter {
        it.id !in reserved && it.kind==SavedRecordingKind.RECORD && audio(it.id).length()>0 &&
            it.status in setOf(SavedRecordingStatus.PENDING, SavedRecordingStatus.FAILED, SavedRecordingStatus.INTERRUPTED)
    }.sortedBy { it.createdAt }
    @Synchronized fun record(file: File): SavedRecording? = id(file)?.let(rows::get)
    @Synchronized fun record(id: String): SavedRecording? = rows[id]
    @Synchronized fun receivedText(id:String):String?=received[id]
    @Synchronized fun receivedIsOnDevice(id: String) = id in receivedOnDevice
    @Synchronized fun receivedTexts():Map<String,String> = received.toMap()
    @Synchronized fun ownedIds():Set<String> = reserved.toSet() + processing.map { it.id } + uploading.map { it.id }
    @Synchronized fun savedText(slot: RecordingTextSlot): String = savedDraft(slot).text
    @Synchronized fun savedDraft(slot: RecordingTextSlot): SavedRecordingDraft {
        val file = File(root, "${slot.name.lowercase()}-text.properties")
        if (!file.exists()) return SavedRecordingDraft("",null)
        val values = Properties().apply { file.inputStream().use { load(it) } }
        require(values.getProperty("format") == "1")
        val source=values.getProperty("sourceId")
        if(source!=null && rows[source]?.status in listOf(null,SavedRecordingStatus.DELETING))return SavedRecordingDraft("",null)
        return SavedRecordingDraft(values.getProperty("text") ?: throw IOException("Missing saved text"),source)
    }
    @Synchronized fun saveText(slot: RecordingTextSlot, text: String,sourceId:String?=null) {
        val file=File(root,"${slot.name.lowercase()}-text.properties")
        if(file.exists()) {
            val old=Properties().apply {file.inputStream().use {load(it)}}
            require(old.getProperty("format")=="1") {"Unknown saved text format"}
        }
        val values = Properties().apply {
            setProperty("format", "1"); setProperty("text", text); setProperty("updatedAt", clock().toString())
            sourceId?.let {require(validId(it));setProperty("sourceId",it)}
        }
        commit.write(file, values)
    }
    @Synchronized fun duration(file:File,seconds:Int) {
        val record=checkNotNull(record(file));save(record.copy(durationSeconds=seconds.coerceAtLeast(0),updatedAt=clock()))
    }
    fun observe(observer: () -> Unit): () -> Unit { observers += observer; return { observers -= observer } }
    private fun changed() { observers.forEach { runCatching(it) } }
    private fun directory(id: String): File { require(validId(id)); return File(root, id) }
    fun audio(id: String): File = File(directory(id), "audio.m4a")
    private fun metadata(id: String) = File(directory(id), "record.properties")
    private fun id(file: File): String? {
        val parent = file.parentFile ?: return null
        return parent.name.takeIf { validId(it) && file.name == "audio.m4a" && parent.parentFile?.canonicalFile == root.canonicalFile }
    }

    @Synchronized fun allocate(): File {
        requireCapacity()
        val id = UUID.randomUUID().toString()
        val now = clock()
        check(directory(id).mkdir()) { "Recording directory unavailable" }
        reserved += id
        try {
            AtomicRecordingCommit.syncDirectory(root)
            save(SavedRecording(id, nextCreatedAt(now), now, SavedRecordingStatus.CAPTURING))
        }
        catch (e: Exception) {
            // Track even a partially committed allocation. No audio has started yet;
            // unknown metadata/bytes stay intact and count until explicit cleanup.
            reserved -= id
            rows[id] = SavedRecording(id, now, now, SavedRecordingStatus.UNAVAILABLE, failure = SavedRecordingFailure.STORAGE)
            changed()
            throw e
        }
        return audio(id)
    }

    @Synchronized fun finalized(file: File, seconds: Int = 0) {
        val record = checkNotNull(record(file))
        require(file.length() > 0) { "Empty recording" }
        FileChannel.open(file.toPath(), StandardOpenOption.WRITE).use { it.force(true) }
        save(record.copy(status = SavedRecordingStatus.PENDING, durationSeconds = seconds.coerceAtLeast(0), updatedAt = clock()))
    }

    /** Only transfers a completed source after its bytes AND metadata are committed. Safe to repeat. */
    @Synchronized fun retain(file: File, failure: SavedRecordingFailure? = null): File {
        val existing = record(file)
        val record = if (existing != null) existing else {
            require(file.isFile && file.length() > 0)
            val now = clock()
            val new = SavedRecording(UUID.randomUUID().toString(), now, now, SavedRecordingStatus.PENDING)
            check(directory(new.id).mkdir())
            AtomicRecordingCommit.syncDirectory(root)
            val target = audio(new.id)
            FileOutputStream(target).use { output -> file.inputStream().use { it.copyTo(output) }; output.fd.sync() }
            save(new)
            file.delete()
            new
        }
        check(record.status !in setOf(SavedRecordingStatus.COMPLETE, SavedRecordingStatus.DELETING, SavedRecordingStatus.UNAVAILABLE))
        val rollover = record.rollover ?: if (record.status != SavedRecordingStatus.CAPTURING && file.length() > 0)
            rolloverFor(record.id) else null
        uploading.removeAll { it.id == record.id }
        reserved -= record.id
        val detached=record.copy(status = if (failure == null) SavedRecordingStatus.PENDING else SavedRecordingStatus.FAILED,
            failure = failure, updatedAt = clock(), rollover = rollover)
        try {
            save(detached)
            trimHistory(protectedId = record.id)
        } catch (_: Exception) {
            // Already-durable bytes still have their previous disk record. Release resources even
            // when storage is full; restart conservatively restores any old UPLOADING state.
            rows[record.id]=detached.copy(failure=SavedRecordingFailure.STORAGE, rollover = record.rollover)
        }
        changed()
        return audio(record.id)
    }

    @Synchronized fun beginUpload(file: File): RecordingUpload? {
        val record = record(file) ?: return null
        if (record.status !in setOf(SavedRecordingStatus.PENDING, SavedRecordingStatus.FAILED, SavedRecordingStatus.INTERRUPTED) || !file.isFile) return null
        val token = RecordingUpload(record.id, record.attempt + 1)
        save(record.copy(status = SavedRecordingStatus.UPLOADING, attempt = token.attempt, failure = null, updatedAt = clock()))
        uploading += token
        return token
    }

    @Synchronized fun complete(token: RecordingUpload, transcript: String, protectResult: Boolean = false, onDevice: Boolean = false,
        recognitionMillis: Long? = null, recognitionFallback: Boolean = false): Boolean {
        require(transcript.isNotBlank())
        val record = owned(token) ?: return false
        val protectedId = token.id.takeIf { protectResult || it in reserved }
        try {save(record.copy(status = SavedRecordingStatus.COMPLETE, transcript = transcript, failure = null, updatedAt = clock(),
            rollover = record.rollover ?: rolloverFor(token.id), onDevice = onDevice,
            recognitionMillis = recognitionMillis, recognitionFallback = recognitionFallback))}
        catch(e:Exception) {received[token.id]=transcript; if (onDevice) receivedOnDevice += token.id else receivedOnDevice -= token.id; changed();throw e}
        received.remove(token.id); receivedOnDevice -= token.id
        uploading -= token; reserved -= token.id
        trimHistory(protectedId)
        changed()
        return true
    }

    // A cloud replay of local text is transient; interruption leaves the durable local row untouched.
    @Synchronized fun beginCloudReplay(id: String): RecordingUpload? {
        val row = rows[id]?.takeIf { it.onDevice && it.status == SavedRecordingStatus.COMPLETE } ?: return null
        if (uploading.any { it.id == id } || processing.any { it.id == id } || !audio(id).isFile) return null
        val token = RecordingUpload(id, row.attempt + 1)
        uploading += token
        changed()
        return token
    }

    @Synchronized fun finishCloudReplay(token: RecordingUpload, text: String?, recognitionMillis: Long? = null) {
        if (token !in uploading) return
        try {
            val row = rows[token.id]
            if (text != null && text.isNotBlank() && row?.onDevice == true) {
                save(row.copy(transcript = text, onDevice = false, updatedAt = clock(), attempt = token.attempt,
                    processedText = "", processingStatus = TextProcessingStatus.NONE, editingSkipped = false,
                    processingModel = "", processingPrompt = "", successfulEditorModel = null, editingMillis = null,
                    recognitionMillis = recognitionMillis, recognitionFallback = false))
            }
        } finally {
            uploading -= token
            changed()
        }
    }

    @Synchronized fun resumeHistoryCleanup() {
        trimHistory()
    }

    @Synchronized fun failed(token: RecordingUpload, failure: SavedRecordingFailure?): Boolean {
        val record = owned(token) ?: return false
        val failed=record.copy(status = SavedRecordingStatus.FAILED, failure = failure, updatedAt = clock())
        try {save(failed)} catch(e:Exception) {
            rows[record.id]=failed.copy(failure=SavedRecordingFailure.STORAGE)
            throw e
        } finally {uploading -= token;changed()}
        if (token.id !in reserved) trimHistory()
        changed()
        return true
    }
    @Synchronized fun markFailed(file: File, failure: SavedRecordingFailure) {
        val record = checkNotNull(record(file))
        check(record.status in setOf(SavedRecordingStatus.PENDING, SavedRecordingStatus.FAILED, SavedRecordingStatus.INTERRUPTED))
        save(record.copy(status = SavedRecordingStatus.FAILED, failure = failure, updatedAt = clock()))
    }
    private fun owned(token: RecordingUpload): SavedRecording? = rows[token.id]?.takeIf {
        token in uploading && it.attempt == token.attempt && it.status == SavedRecordingStatus.UPLOADING
    }

    /** Original transcript is already durably COMPLETE before the second request is claimed. */
    @Synchronized fun beginProcessing(id: String, settings: TextProcessingSettings): TextProcessingAttempt? {
        require(settings.valid)
        val record = rows[id]?.takeIf { it.transcript.isNotBlank() &&
            it.status == SavedRecordingStatus.COMPLETE && uploading.none { token -> token.id == id } && processing.none { token -> token.id == id } } ?: return null
        val token = TextProcessingAttempt(id, record.processingAttempt + 1)
        save(record.copy(processingStatus = TextProcessingStatus.PROCESSING, editingSkipped = false, processingModel = settings.model,
            processingPrompt = settings.prompt, processingAttempt = token.attempt, updatedAt = clock(),
            successfulEditorModel = record.successfulEditorModel ?: record.processingModel
                .takeIf { it.isNotBlank() && record.processingStatus == TextProcessingStatus.COMPLETE }))
        processing += token
        changed()
        return token
    }
    private fun processingOwned(token: TextProcessingAttempt) = rows[token.id]?.takeIf {
        token in processing && it.processingAttempt == token.attempt && it.processingStatus == TextProcessingStatus.PROCESSING
    }
    @Synchronized fun completeProcessing(token: TextProcessingAttempt, text: String, editingMillis: Long? = null): Boolean {
        require(text.isNotBlank())
        val record = processingOwned(token) ?: return false
        save(record.copy(processedText = text, processingStatus = TextProcessingStatus.COMPLETE, updatedAt = clock(),
            successfulEditorModel = record.processingModel, editingMillis = editingMillis))
        processing -= token; trimHistory(); changed()
        return true
    }
    @Synchronized fun skipProcessing(token: TextProcessingAttempt): Boolean {
        val record = processingOwned(token) ?: return false
        save(record.copy(processedText = "", processingStatus = TextProcessingStatus.NONE, editingSkipped = true,
            processingModel = "", processingPrompt = "", updatedAt = clock(), successfulEditorModel = null, editingMillis = null))
        processing -= token; trimHistory(); changed()
        return true
    }
    @Synchronized fun endProcessing(token: TextProcessingAttempt, interrupted: Boolean = false) {
        val record = processingOwned(token) ?: return
        val next = record.copy(processingStatus = if (interrupted) TextProcessingStatus.INTERRUPTED else TextProcessingStatus.FAILED,
            updatedAt = clock())
        try { save(next) } finally {
            // Even failed storage cannot authorize a late response or keep a dead owner reserved.
            rows[token.id] = next; processing -= token; changed()
        }
        trimHistory()
    }

    @Synchronized fun discard(id: String): Boolean {
        val record = rows[id] ?: return false
        if (id in reserved || uploading.any { it.id == id } || processing.any { it.id == id }) return false
        save(record.copy(status = SavedRecordingStatus.DELETING, updatedAt = clock()))
        erase(id)
        return true
    }
    /** Only the stopped capture/session owner may release its reservation for explicit Cancel. */
    @Synchronized fun discardOwned(file:File):Boolean {
        val record=record(file) ?: return false
        if(uploading.any {it.id==record.id})return false
        reserved-=record.id
        return discard(record.id)
    }
    private fun erase(id: String) {
        RecordingTextSlot.entries.forEach {slot ->
            val file=File(root,"${slot.name.lowercase()}-text.properties")
            if(file.exists()) {
                val values=Properties().apply {file.inputStream().use {load(it)}}
                if(values.getProperty("format")=="1" && values.getProperty("sourceId")==id)saveText(slot,"")
            }
        }
        val folder = directory(id)
        val tombstone=metadata(id)
        // The deletion intent must outlive every audio/text byte and its directory sync.
        folder.listFiles()?.filter {it!=tombstone}?.forEach {deletion.delete(it)}
        deletion.sync(folder)
        deletion.delete(tombstone);deletion.sync(folder)
        deletion.delete(folder);deletion.sync(root)
        rows.remove(id); reserved -= id; received.remove(id); receivedOnDevice -= id;changed()
    }

    /** Upgrade-only import; old cache is never swept before all recognized bytes are committed. */
    @Synchronized fun migrateLegacy(cache: File) {
        cache.listFiles()?.filter { it.isFile && it.extension == "m4a" && it.length() > 0 }?.forEach { source ->
            val previous = rows.values.firstOrNull { it.legacyName == source.name }
            if (previous != null) { source.delete(); return@forEach }
            val now = clock()
            val id = UUID.nameUUIDFromBytes(("legacy:" + source.name).toByteArray(Charsets.UTF_8)).toString()
            // A failed pre-commit import may have copied the bytes but left no metadata yet.
            // Reuse that known destination; never overwrite an unknown future metadata format.
            if (metadata(id).exists()) throw IOException("Legacy destination has unrecognized metadata")
            val record = SavedRecording(id, source.lastModified().coerceAtMost(now), now,
                SavedRecordingStatus.INTERRUPTED, legacyName = source.name)
            check(directory(record.id).mkdir() || directory(record.id).isDirectory)
            AtomicRecordingCommit.syncDirectory(root)
            FileOutputStream(audio(record.id)).use { output -> source.inputStream().use { it.copyTo(output) }; output.fd.sync() }
            save(record)
            source.delete()
        }
        migrationPending=false
    }
    fun migrationFailed() {migrationPending=true;changed()}

    private fun save(record: SavedRecording) {
        val values = Properties().apply {
            setProperty("format", "1"); setProperty("id", record.id)
            setProperty("createdAt", record.createdAt.toString()); setProperty("updatedAt", record.updatedAt.toString())
            setProperty("status", record.status.name); setProperty("seconds", record.durationSeconds.toString())
            setProperty("transcript", record.transcript); setProperty("attempt", record.attempt.toString())
            if (record.onDevice) setProperty("onDevice", "true")
            if (record.editingSkipped) setProperty("editingSkipped", "true")
            record.recognitionMillis?.let { setProperty("recognitionMillis", it.toString()) }
            if (record.recognitionFallback) setProperty("recognitionFallback", "true")
            record.successfulEditorModel?.let { setProperty("successfulEditorModel", it) }
            record.editingMillis?.let { setProperty("editingMillis", it.toString()) }
            setProperty("kind",record.kind.storedValue);setProperty("partial",record.partial.toString())
            setProperty("processedText", record.processedText); setProperty("processingStatus", record.processingStatus.name)
            setProperty("processingModel", record.processingModel); setProperty("processingPrompt", record.processingPrompt)
            setProperty("processingAttempt", record.processingAttempt.toString())
            record.rollover?.let {
                setProperty("rolloverLimit", it.limit.toString())
                setProperty("rolloverThroughCreatedAt", it.throughCreatedAt.toString())
                setProperty("rolloverThroughId", it.throughId)
            }
            record.failure?.let { setProperty("failure", it.name) }; record.legacyName?.let { setProperty("legacyName", it) }
        }
        commit.write(metadata(record.id), values)
        rows[record.id] = record
        changed()
    }
    private fun read(directory: File): SavedRecording {
        val p = Properties().apply { File(directory, "record.properties").inputStream().use { load(it) } }
        require(p.getProperty("format") == "1" && p.getProperty("id") == directory.name)
        val limit = p.getProperty("rolloverLimit")?.toIntOrNull()?.takeIf { it > 0 }
        val throughCreatedAt = p.getProperty("rolloverThroughCreatedAt")?.toLongOrNull()
        val throughId = p.getProperty("rolloverThroughId")?.takeIf(::validId)
        val rollover = if (limit != null && throughCreatedAt != null && throughId != null)
            HistoryRollover(limit, throughCreatedAt, throughId) else null
        return SavedRecording(directory.name, p.getProperty("createdAt").toLong(), p.getProperty("updatedAt").toLong(),
            SavedRecordingStatus.valueOf(p.getProperty("status")), p.getProperty("seconds").toInt(), p.getProperty("transcript"),
            p.getProperty("failure")?.let(SavedRecordingFailure::valueOf), p.getProperty("attempt").toLong(), p.getProperty("legacyName"),
            SavedRecordingKind.fromStored(p.getProperty("kind","RECORD")),p.getProperty("partial","false").toBooleanStrict(),
            p.getProperty("processedText", ""), TextProcessingStatus.valueOf(p.getProperty("processingStatus", "NONE")),
            p.getProperty("processingModel", ""), p.getProperty("processingPrompt", ""), p.getProperty("processingAttempt", "0").toLong(),
            rollover, p.getProperty("onDevice") == "true", p.getProperty("editingSkipped") == "true",
            p.getProperty("recognitionMillis")?.toLongOrNull()?.takeIf { it >= 0 },
            p.getProperty("recognitionFallback") == "true", p.getProperty("successfulEditorModel"),
            p.getProperty("editingMillis")?.toLongOrNull()?.takeIf { it >= 0 })
    }
    companion object { private fun validId(id: String) = runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false) }
}

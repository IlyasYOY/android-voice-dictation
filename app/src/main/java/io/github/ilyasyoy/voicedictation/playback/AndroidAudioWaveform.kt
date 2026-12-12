package io.github.ilyasyoy.voicedictation.playback

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Local, read-only thumbnail: 40 evenly spaced decoded frames, not a fabricated voice pattern.
 * Work is serial, cancellable and bounded; unavailable/unsupported audio gets a neutral track.
 * The small memory cache is only presentation data and never deletes a recording or transcript.
 */
internal object AndroidAudioWaveform {
    data class FileVersion(val file: File, val bytes: Long = file.length(), val modified: Long = file.lastModified())
    private val lock = Mutex()
    private val cache = LinkedHashMap<FileVersion, List<Float>>(160, .75f, true)
    private val updates = MutableSharedFlow<FileVersion>()
    val decoded = updates.asSharedFlow()

    // Launcher binder threads can read completed peaks without waiting for a decode.
    fun cached(version: FileVersion): List<Float>? = synchronized(cache) { cache[version] }

    suspend fun read(file: File): List<Float>? = withContext(Dispatchers.IO) {
        lock.withLock {
            val key = FileVersion(file)
            cached(key)?.let { return@withLock it }
            val result = try { decode(file) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
            currentCoroutineContext().ensureActive()
            if (result != null) {
                if (key != FileVersion(file)) return@withLock null
                synchronized(cache) {
                    cache[key] = result
                    if (cache.size > 160) cache.remove(cache.keys.first())
                }
                updates.emit(key)
            }
            result
        }
    }

    private suspend fun decode(file: File): List<Float>? {
        if (!file.isFile || file.length() == 0L) return null
        val deadline = SystemClock.elapsedRealtime() + 8_000L
        // Canonical PCM WAV needs no media-service IPC or codec. Sample its real
        // frames directly; other WAV layouts and compressed formats use the SDK.
        canonicalPcm(file, deadline)?.let { return it }
        if (SystemClock.elapsedRealtime() >= deadline) return null
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            val format = extractor.getTrackFormat(track)
            val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            if (duration <= 0L) return null
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            extractor.selectTrack(track)
            val raw = mime == "audio/raw"
            if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) {
                // The extractor describes gapless trimming for the entire original track.
                // Our sampled access units form a different stream; trimming those would
                // discard real windows (e.g. 16 frames on the API 28 Google AAC codec).
                // These wire keys also occur below API 30, which first exposed the constants.
                for (key in listOf("encoder-delay", "encoder-padding")) {
                    if (format.containsKey(key)) format.setInteger(key, 0)
                }
                val frameUs = 1_024_000_000L / format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                if (duration > 80 * frameUs) {
                    decoder = startDecoder(mime, format)
                    val fast = try {
                        sampleAac(extractor, decoder, format, duration, deadline)
                    } catch (e: CancellationException) { throw e }
                    catch (_: IllegalStateException) { null }
                    if (fast != null) return fast
                    decoder.release()
                    decoder = null
                }
                if (SystemClock.elapsedRealtime() >= deadline) return null
                decoder = startDecoder(mime, format)
                return sampleAacTimeline(extractor, decoder, duration, frameUs, deadline)
            }
            if (!raw) decoder = startDecoder(mime, format)
            val pcm = ByteBuffer.allocate(65_536).order(ByteOrder.LITTLE_ENDIAN)
            val peaks = ArrayList<Float>(40)
            val info = MediaCodec.BufferInfo()
            for (index in 0 until 40) {
                currentCoroutineContext().ensureActive()
                if (SystemClock.elapsedRealtime() >= deadline) return null
                val target = duration * index / 40
                extractor.seekTo(target, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val codec = decoder
                if (codec == null) {
                    pcm.clear()
                    val size = extractor.readSampleData(pcm, 0)
                    if (size <= 0) return null
                    pcm.position(0); pcm.limit(size)
                    peaks += peak(pcm, encoding(format))
                    continue
                }
                if (index > 0) codec.flush()
                var inputEnded = false
                var found: Float? = null
                while (found == null) {
                    currentCoroutineContext().ensureActive()
                    if (SystemClock.elapsedRealtime() >= deadline) return null
                    if (!inputEnded) {
                        val input = codec.dequeueInputBuffer(10_000)
                        if (input >= 0) {
                            val buffer = checkNotNull(codec.getInputBuffer(input))
                            val size = extractor.readSampleData(buffer, 0)
                            val time = extractor.sampleTime
                            inputEnded = size < 0
                            codec.queueInputBuffer(input, 0, size.coerceAtLeast(0), time.coerceAtLeast(0),
                                if (inputEnded) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                            if (!inputEnded) extractor.advance()
                        }
                    }
                    val output = codec.dequeueOutputBuffer(info, 10_000)
                    if (output >= 0) {
                        try {
                            // seekTo already chose the preceding audio frame. Its PCM can
                            // straddle target; requiring a later frame rejects valid short
                            // clips when the final target lies inside their last frame.
                            if (info.size > 0) {
                                val buffer = checkNotNull(codec.getOutputBuffer(output)).order(ByteOrder.LITTLE_ENDIAN)
                                found = peak(buffer, encoding(codec.getOutputFormat(output)))
                            }
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 && found == null) return null
                        } finally { codec.releaseOutputBuffer(output, false) }
                    }
                }
                peaks += found
            }
            val maximum = peaks.maxOrNull() ?: return null
            return if (maximum > 0f) peaks.map { (it / maximum).coerceIn(0f, 1f) } else peaks
        } finally {
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun startDecoder(mime: String, format: MediaFormat): MediaCodec {
        val codec = MediaCodec.createDecoderByType(mime)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            return codec
        } catch (e: Exception) {
            codec.release()
            throw e
        }
    }

    // Use original timestamps and measure actual PCM. Short clips cost less to decode
    // in order. On a long clip skip to just before each outstanding target and give
    // the decoder contiguous preroll. Never scan an unbounded file to fill a thumbnail.
    private suspend fun sampleAacTimeline(extractor: MediaExtractor, codec: MediaCodec,
        duration: Long, frameUs: Long, deadline: Long): List<Float>? {
        val peaks = ArrayList<Float>(40)
        val info = MediaCodec.BufferInfo()
        extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        var inputEnded = false
        var packets = 0
        while (peaks.size < 40 && packets <= 480 && SystemClock.elapsedRealtime() < deadline) {
            currentCoroutineContext().ensureActive()
            val input = if (inputEnded) -1 else codec.dequeueInputBuffer(0)
            if (input >= 0) {
                val buffer = checkNotNull(codec.getInputBuffer(input))
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                inputEnded = size < 0
                codec.queueInputBuffer(input, 0, size.coerceAtLeast(0), extractor.sampleTime.coerceAtLeast(0),
                    if (inputEnded) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                if (!inputEnded) { extractor.advance(); packets++ }
            }
            val output = codec.dequeueOutputBuffer(info, 10_000)
            if (output < 0) continue
            var seekUs: Long? = null
            try {
                if (info.size > 0) {
                    val pcm = checkNotNull(codec.getOutputBuffer(output)).order(ByteOrder.LITTLE_ENDIAN)
                    val format = codec.getOutputFormat(output)
                    val encoding = encoding(format)
                    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    val frameBytes = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) *
                        if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                    val frames = info.size / frameBytes
                    val end = info.presentationTimeUs + frames * 1_000_000L / rate
                    while (peaks.size < 40) {
                        val target = duration * peaks.size / 40
                        if (target >= end) {
                            if (target - end > 4 * frameUs) seekUs = target - 2 * frameUs
                            break
                        }
                        // A gap in codec output has no measured amplitude for this target.
                        if (info.presentationTimeUs > target + frameUs) return null
                        val offset = ((target - info.presentationTimeUs).coerceAtLeast(0) * rate / 1_000_000L).toInt()
                        val count = minOf(512, frames - offset, (duration / 40 * rate / 1_000_000L).toInt().coerceAtLeast(1))
                        val start = info.offset + offset * frameBytes
                        pcm.limit(start + count * frameBytes)
                        pcm.position(start)
                        peaks += peak(pcm, encoding)
                    }
                }
            } finally { codec.releaseOutputBuffer(output, false) }
            if (seekUs != null) {
                codec.flush()
                extractor.seekTo(seekUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                inputEnded = false
            } else if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
        if (peaks.size != 40) return null
        val maximum = peaks.max()
        return if (maximum > 0f) peaks.map { it / maximum } else peaks
    }

    private suspend fun sampleAac(extractor: MediaExtractor, codec: MediaCodec,
        format: MediaFormat, duration: Long, deadline: Long): List<Float>? {
        val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        if (rate <= 0) return null
        val frameTime = 1_024_000_000L / rate
        val peaks = FloatArray(40)
        val measured = BooleanArray(40)
        val info = MediaCodec.BufferInfo()
        var slot = 0
        var ended = false
        var outputEncoding = AudioFormat.ENCODING_PCM_16BIT
        var lastProgress = SystemClock.elapsedRealtime()
        while (!ended) {
            currentCoroutineContext().ensureActive()
            val now = SystemClock.elapsedRealtime()
            if (now >= deadline || now - lastProgress > 1_500L) return null
            // Feed the available input buffers before waiting for output. Neither the
            // extractor nor the codec needs to be queried for the same format per bar.
            while (slot <= 80 && SystemClock.elapsedRealtime() < deadline) {
                val input = codec.dequeueInputBuffer(0)
                if (input < 0) break
                if (slot < 80) {
                    if (slot % 2 == 0) {
                        val target = duration * (slot / 2) / 40
                        extractor.seekTo((target - frameTime).coerceAtLeast(0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    }
                    val buffer = checkNotNull(codec.getInputBuffer(input))
                    buffer.clear()
                    val size = extractor.readSampleData(buffer, 0)
                    if (size <= 0) return null
                    codec.queueInputBuffer(input, 0, size, slot * frameTime, 0)
                    // Only the second access unit is contiguous. The next pair seeks
                    // independently. A premature EOF falls back to the original timeline.
                    if (slot % 2 == 0 && !extractor.advance()) return null
                } else {
                    codec.queueInputBuffer(input, 0, 0, slot * frameTime, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                }
                slot++
                lastProgress = SystemClock.elapsedRealtime()
            }
            val output = codec.dequeueOutputBuffer(info, 1_000)
            if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) outputEncoding = encoding(codec.outputFormat)
            if (output >= 0) {
                lastProgress = SystemClock.elapsedRealtime()
                try {
                    if (info.size > 0) {
                        val outputSlot = ((info.presentationTimeUs + frameTime / 2) / frameTime).toInt()
                        if (outputSlot in 0 until 80 && outputSlot % 2 == 1) {
                            val buffer = checkNotNull(codec.getOutputBuffer(output)).order(ByteOrder.LITTLE_ENDIAN)
                            buffer.position(info.offset); buffer.limit(info.offset + info.size)
                            val bucket = outputSlot / 2
                            peaks[bucket] = peak(buffer, outputEncoding)
                            measured[bucket] = true
                        }
                    }
                    ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                } finally { codec.releaseOutputBuffer(output, false) }
            }
        }
        if (!measured.all { it }) return null
        val maximum = peaks.maxOrNull() ?: return null
        return peaks.map { if (maximum > 0f) (it / maximum).coerceIn(0f, 1f) else it }
    }

    private suspend fun canonicalPcm(file: File, deadline: Long): List<Float>? = RandomAccessFile(file, "r").use { input ->
        if (input.length() < 44) return null
        val bytes = ByteArray(44); input.readFully(bytes)
        fun label(offset: Int) = String(bytes, offset, 4, Charsets.US_ASCII)
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (label(0) != "RIFF" || label(8) != "WAVE" || label(12) != "fmt " || label(36) != "data" ||
            header.getInt(16) != 16 || header.getShort(20).toInt() != 1 || header.getShort(34).toInt() != 16) return null
        val channels = header.getShort(22).toInt()
        val rate = header.getInt(24)
        if (channels !in 1..8 || rate !in 8000..192000) return null
        val alignment = channels * 2
        if (header.getShort(32).toInt() != alignment || header.getInt(28) != rate * alignment) return null
        val size = minOf(header.getInt(40).toLong() and 0xffffffffL, input.length() - 44)
        val frames = size / alignment
        if (frames == 0L) return null
        val samples = ByteArray(512 * alignment)
        val peaks = ArrayList<Float>(40)
        for (index in 0 until 40) {
            currentCoroutineContext().ensureActive()
            if (SystemClock.elapsedRealtime() >= deadline) return null
            val frame = frames * index / 40
            val count = minOf(512L, frames - frame).toInt() * alignment
            input.seek(44 + frame * alignment); input.readFully(samples, 0, count)
            peaks += peak(ByteBuffer.wrap(samples, 0, count).order(ByteOrder.LITTLE_ENDIAN), AudioFormat.ENCODING_PCM_16BIT)
        }
        val maximum = peaks.maxOrNull() ?: return null
        if (maximum > 0f) peaks.map { (it / maximum).coerceIn(0f, 1f) } else peaks
    }

    private fun encoding(format: MediaFormat): Int =
        if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT

    private fun peak(buffer: ByteBuffer, encoding: Int): Float {
        var maximum = 0f
        when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> while (buffer.remaining() >= 2) maximum = maxOf(maximum, abs(buffer.short.toInt()) / 32768f)
            AudioFormat.ENCODING_PCM_FLOAT -> while (buffer.remaining() >= 4) {
                val value = abs(buffer.float)
                if (value.isFinite()) maximum = maxOf(maximum, value.coerceAtMost(1f))
            }
            else -> throw IllegalArgumentException("Unsupported PCM encoding")
        }
        return maximum
    }
}

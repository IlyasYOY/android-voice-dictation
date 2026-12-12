package io.github.ilyasyoy.voicedictation.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import androidx.core.graphics.createBitmap
import io.github.ilyasyoy.voicedictation.R
import io.github.ilyasyoy.voicedictation.playback.AndroidAudioWaveform
import io.github.ilyasyoy.voicedictation.playback.AndroidAudioWaveform.FileVersion
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Defer decoding off the launcher binder. Only requested rows are queued; no polling or persistence. */
internal object WidgetWaveforms {
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // A history decode can satisfy a visible widget row even during its retry backoff.
    private val waiting = LinkedHashMap<FileVersion, Long>(128, .75f, true)
    private val pending = linkedSetOf<FileVersion>()
    private var running: FileVersion? = null
    private var draining = false

    fun thumbnail(context: Context, file: File?): Bitmap {
        val peaks = file?.let { audio ->
            val key = FileVersion(audio)
            synchronized(lock) {
                AndroidAudioWaveform.cached(key) ?: run {
                    val retryAt = waiting.getOrPut(key) { 0L }
                    if (waiting.size > 160) waiting.remove(waiting.keys.first())
                    if (running != key && SystemClock.elapsedRealtime() >= retryAt) {
                        pending.remove(key)
                        pending.add(key)
                        if (pending.size > 12) pending.remove(pending.first())
                        if (!draining) {
                            draining = true
                            scope.launch { drain() }
                        }
                    }
                    null
                }
            }
        }
        val bitmap = createBitmap(160, 32)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = context.getColor(R.color.widget_history_accent)
            alpha = 97 // Same resting 38% opacity as the in-app waveform.
        }
        val canvas = Canvas(bitmap)
        val values = peaks ?: List(40) { 0f }
        val step = bitmap.width.toFloat() / values.size
        val radius = minOf(1f, 0.325f * step)
        values.forEachIndexed { index, peak ->
            val height = maxOf(2f, peak * bitmap.height)
            val x = index * step
            val top = (bitmap.height - height) / 2f
            canvas.drawRoundRect(x, top, x + radius * 2f, top + height, radius, radius, paint)
        }
        return bitmap
    }

    @Suppress("DEPRECATION") // Matches the Android 8+ collection service adapter.
    suspend fun observeDecoded(context: Context) {
        AndroidAudioWaveform.decoded.collect { key ->
            if (synchronized(lock) { waiting.remove(key) != null }) {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, RecordingsWidgetProvider::class.java))
                if (ids.isNotEmpty()) runCatching { manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_rows) }
            }
        }
    }

    private suspend fun drain() {
        while (true) {
            val key = synchronized(lock) {
                val next = pending.lastOrNull()
                if (next == null) {
                    draining = false
                    return
                }
                pending.remove(next)
                running = next
                next
            }
            var peaks = AndroidAudioWaveform.read(key.file)
            if (peaks == null && FileVersion(key.file) == key) {
                delay(250)
                peaks = AndroidAudioWaveform.read(key.file)
            }
            synchronized(lock) {
                // One automatic retry. A persistent failure waits for fresh demand.
                if (peaks == null && key in waiting) waiting[key] = SystemClock.elapsedRealtime() + 30_000L
                running = null
            }
        }
    }
}

package io.github.ilyasyoy.voicedictation.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import io.github.ilyasyoy.voicedictation.R
import io.github.ilyasyoy.voicedictation.playback.AndroidAudioWaveform
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Defer decoding off the launcher binder. Only requested rows are queued; no polling or persistence. */
internal object WidgetWaveforms {
    private data class Key(val file: File, val bytes: Long, val modified: Long)
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ready = LinkedHashMap<Key, List<Float>?>(128, .75f, true)
    private val pending = linkedSetOf<Key>()
    private var running: Key? = null
    private var draining = false

    fun thumbnail(context: Context, file: File?): Bitmap {
        val peaks = file?.let { audio ->
            val key = Key(audio, audio.length(), audio.lastModified())
            synchronized(lock) {
                if (ready.containsKey(key)) ready[key]
                else {
                    if (running != key) {
                        pending.remove(key)
                        pending.add(key)
                        if (pending.size > 12) pending.remove(pending.first())
                        if (!draining) {
                            draining = true
                            scope.launch { drain(context.applicationContext) }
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
    private suspend fun drain(context: Context) {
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
            val peaks = AndroidAudioWaveform.read(key.file)
            val matchesFile = key.bytes == key.file.length() && key.modified == key.file.lastModified()
            synchronized(lock) {
                ready[key] = if (matchesFile) peaks else null
                if (ready.size > 160) ready.remove(ready.keys.first())
                running = null
            }
            if (peaks != null && matchesFile) {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, RecordingsWidgetProvider::class.java))
                if (ids.isNotEmpty()) runCatching { manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_rows) }
            }
        }
    }
}

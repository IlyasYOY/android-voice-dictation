package io.github.ilyasyoy.voicedictation

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.ilyasyoy.voicedictation.session.DictationSessions
import io.github.ilyasyoy.voicedictation.ui.RecordingHistorySheet
import io.github.ilyasyoy.voicedictation.ui.theme.VoiceDictationTheme

internal data class HistoryWidgetSelection(val id: String, val play: Boolean, val delivery: Int)

/** Bubble recovery uses the same sheet and actions as the main screen; no editor is retained. */
class SavedRecordingsActivity: ComponentActivity() {
    private var selection by mutableStateOf<HistoryWidgetSelection?>(null)
    private var delivery = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(); DictationSessions.prepare(this)
        delivery = savedInstanceState?.getInt("delivery") ?: 0
        selection = if (savedInstanceState == null) widgetSelectionFrom(intent, delivery) else {
            savedInstanceState.getString("widget_id")?.let {
                HistoryWidgetSelection(it, savedInstanceState.getBoolean(EXTRA_PLAY), delivery)
            }
        }
        setContent { VoiceDictationTheme { Surface(Modifier.fillMaxSize()) {
            RecordingHistorySheet(onDismiss = ::finish, selection = selection)
        } } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("delivery", delivery)
        selection?.let {
            outState.putString("widget_id", it.id)
            outState.putBoolean(EXTRA_PLAY, it.play)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        delivery++
        selection = widgetSelectionFrom(intent, delivery)
    }

    private fun widgetSelectionFrom(intent: Intent, delivery: Int) = intent.data?.takeIf {
        intent.action == WIDGET_HISTORY && it.scheme == WIDGET_SCHEME && it.authority == "recording"
    }?.lastPathSegment?.let { HistoryWidgetSelection(it, intent.getBooleanExtra(EXTRA_PLAY, false), delivery) }

    internal companion object {
        private const val WIDGET_HISTORY = "io.github.ilyasyoy.voicedictation.widget.HISTORY"
        private const val EXTRA_PLAY = "widget_play_recording"
        private const val WIDGET_SCHEME = "voice-dictation-widget"

        fun widgetSelection(recordId: String, play: Boolean = false) = Intent()
            .setData(Uri.Builder().scheme(WIDGET_SCHEME).authority("recording").appendPath(recordId).build())
            .putExtra(EXTRA_PLAY, play)

        fun widgetIntent(context: Context, recordId: String? = null) =
            Intent(context, SavedRecordingsActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                action = WIDGET_HISTORY
                if (recordId != null) data = Uri.Builder().scheme(WIDGET_SCHEME).authority("recording")
                    .appendPath(recordId).build()
            }
    }
}

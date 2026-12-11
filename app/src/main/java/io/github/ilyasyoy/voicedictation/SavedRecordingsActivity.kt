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

/** Bubble recovery uses the same sheet and actions as the main screen; no editor is retained. */
class SavedRecordingsActivity: ComponentActivity() {
    private var selectedRecord by mutableStateOf<String?>(null)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(); DictationSessions.prepare(this)
        selectedRecord = selection(intent)
        setContent { VoiceDictationTheme { Surface(Modifier.fillMaxSize()) {
            RecordingHistorySheet(onDismiss = ::finish, initialRecordId = selectedRecord)
        } } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        selectedRecord = selection(intent)
    }

    private fun selection(intent: Intent) = intent.data?.takeIf {
        it.scheme == WIDGET_SCHEME && it.authority == "recording"
    }?.lastPathSegment
    internal companion object {
        private const val WIDGET_SCHEME = "voice-dictation-widget"

        fun widgetIntent(context: Context, recordId: String? = null) =
            Intent(context, SavedRecordingsActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                action = "io.github.ilyasyoy.voicedictation.widget.HISTORY"
                if (recordId != null) data = Uri.Builder().scheme(WIDGET_SCHEME).authority("recording")
                    .appendPath(recordId).build()
            }
    }
}

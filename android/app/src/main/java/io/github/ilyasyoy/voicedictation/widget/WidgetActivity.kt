package io.github.ilyasyoy.voicedictation.widget

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ilyasyoy.voicedictation.R
import io.github.ilyasyoy.voicedictation.data.VocabularyIssue
import io.github.ilyasyoy.voicedictation.data.dictationStatistics
import io.github.ilyasyoy.voicedictation.session.RecordingRecovery
import io.github.ilyasyoy.voicedictation.ui.DictationStatisticsScreen
import io.github.ilyasyoy.voicedictation.ui.VocabularyPanel
import io.github.ilyasyoy.voicedictation.ui.VocabularyViewModel
import io.github.ilyasyoy.voicedictation.ui.rememberHistoryUiState
import io.github.ilyasyoy.voicedictation.ui.theme.VoiceDictationTheme

/** Non-exported launcher destination; opening it never starts a recording or a network request. */
class WidgetActivity : ComponentActivity() {
    private var request by mutableStateOf(Intent())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (!accept(intent)) return
        setContent {
            VoiceDictationTheme {
                val action = request.action
                val word = request.getStringExtra(EXTRA_WORD)
                key(request) { when (action) {
                    STATS -> {
                        val state by RecordingRecovery.processOwned.state.collectAsStateWithLifecycle()
                        val stats = remember(state.records, state.capacity.readable, state.storageProblem) {
                            if (state.capacity.readable && !state.storageProblem) dictationStatistics(state.records) else null
                        }
                        DictationStatisticsScreen(stats, ::finish)
                    }
                    ADD -> Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.safeDrawingPadding().imePadding().padding(top = 12.dp)) {
                            Text(stringResource(R.string.widget_words_title),
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                                style = MaterialTheme.typography.headlineSmall)
                            VocabularyPanel(rememberHistoryUiState(), Modifier.weight(1f), quickAdd = true)
                        }
                    }
                    DELETE -> DeleteWord(checkNotNull(word), ::finish)
                } }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        accept(intent)
    }

    private fun accept(incoming: Intent): Boolean {
        val action = incoming.action
        if (action !in setOf(STATS, ADD, DELETE) ||
            (action == DELETE && incoming.getStringExtra(EXTRA_WORD).isNullOrBlank())) {
            finish()
            return false
        }
        setIntent(incoming)
        request = incoming
        return true
    }

    internal companion object {
        const val STATS = "io.github.ilyasyoy.voicedictation.widget.STATS"
        const val ADD = "io.github.ilyasyoy.voicedictation.widget.ADD"
        const val DELETE = "io.github.ilyasyoy.voicedictation.widget.DELETE"
        const val EXTRA_WORD = "widget_word"

        fun intent(context: Context, action: String) = Intent(context, WidgetActivity::class.java)
            .setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

@Composable
private fun DeleteWord(word: String, close: () -> Unit) {
    val model: VocabularyViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val issue by model.issue.collectAsStateWithLifecycle()
    val present = state.readable && word in state.words
    Surface(Modifier.fillMaxSize()) {}
    AlertDialog(onDismissRequest = close,
        title = { Text(stringResource(R.string.words_delete)) },
        text = {
            Text(when {
                !busy && (!state.readable || issue == VocabularyIssue.STORAGE) -> stringResource(R.string.words_storage)
                !busy && !present -> stringResource(R.string.words_missing)
                else -> stringResource(R.string.widget_delete_confirm, word)
            })
        },
        confirmButton = {
            TextButton({ model.delete(word, close) }, modifier = Modifier.testTag("widget_word_delete_confirm"),
                enabled = present && !busy && issue != VocabularyIssue.STORAGE) {
                Text(stringResource(R.string.words_delete))
            }
        },
        dismissButton = {
            TextButton(close) { Text(stringResource(android.R.string.cancel)) }
        })
}

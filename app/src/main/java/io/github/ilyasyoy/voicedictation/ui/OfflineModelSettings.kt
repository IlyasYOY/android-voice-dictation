package io.github.ilyasyoy.voicedictation.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ilyasyoy.voicedictation.R
import io.github.ilyasyoy.voicedictation.offline.ModelStatus
import io.github.ilyasyoy.voicedictation.offline.ParakeetModel

@Composable
internal fun OfflineModelSettings(enabled: Boolean, localOnly: Boolean) {
    val model = ParakeetModel.get(LocalContext.current)
    val state by model.state.collectAsStateWithLifecycle()
    SettingsSection(stringResource(R.string.settings_local_model)) {
        SettingsGroup(Modifier.testTag("offline_model_settings")) {
            val name = stringResource(R.string.offline_model_name)
            if (state.status == ModelStatus.READY) {
                DownloadedModelRow(name, localOnly, enabled, onRemove = { model.remove() })
            } else Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(name, style = MaterialTheme.typography.bodyLarge)
                Text(when (state.status) {
                    ModelStatus.MISSING -> stringResource(R.string.offline_model_missing, (ParakeetModel.TOTAL_BYTES + 500_000L) / 1_000_000)
                    ModelStatus.DOWNLOADING -> stringResource(R.string.offline_model_progress, state.percent)
                    ModelStatus.FAILED -> stringResource(R.string.offline_model_failed)
                    ModelStatus.NO_SPACE -> stringResource(R.string.offline_model_no_space)
                    ModelStatus.UNSUPPORTED -> stringResource(R.string.offline_model_unsupported)
                    ModelStatus.READY -> stringResource(R.string.settings_model_downloaded)
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                when (state.status) {
                    ModelStatus.DOWNLOADING -> {
                        LinearProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(model::cancel) { Text(stringResource(android.R.string.cancel)) }
                    }
                    ModelStatus.READY, ModelStatus.UNSUPPORTED -> Unit
                    else -> Button(model::download, enabled = enabled) {
                        Text(stringResource(if (state.status == ModelStatus.MISSING) R.string.offline_model_download else R.string.offline_model_retry))
                    }
                }
            }
        }
    }
}

@Composable
internal fun DownloadedModelRow(name: String, localOnly: Boolean, enabled: Boolean, onRemove: () -> Unit) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    val label = stringResource(R.string.offline_model_remove)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(if (localOnly) R.string.settings_model_downloaded else R.string.settings_model_reserve),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton({ confirm = true }, enabled = enabled,
            modifier = Modifier.size(48.dp).testTag("remove_offline_model").semantics { contentDescription = label }) {
            DeleteGlyph()
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text(label) },
        text = { Text(stringResource(R.string.offline_model_remove_note)) },
        confirmButton = {
            TextButton({ confirm = false; onRemove() }, enabled = enabled, modifier = Modifier.testTag("confirm_remove_offline_model")) {
                Text(stringResource(R.string.offline_model_remove_confirm))
            }
        },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(android.R.string.cancel)) } })
}

package io.github.ilyasyoy.voicedictation.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
internal fun OfflineModelSettings(enabled: Boolean, localOnly: Boolean = false,
    onLocalOnlyChanged: ((Boolean) -> Unit)? = null, saveFailed: Boolean = false) {
    val model = ParakeetModel.get(LocalContext.current)
    val state by model.state.collectAsStateWithLifecycle()
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(20.dp).testTag("offline_model_settings"),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (onLocalOnlyChanged != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    val title = stringResource(R.string.offline_only)
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.offline_only_hint), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = localOnly, onCheckedChange = onLocalOnlyChanged, enabled = enabled,
                        modifier = Modifier.testTag("offline_only").semantics { contentDescription = title })
                }
                if (saveFailed) Text(stringResource(R.string.offline_only_save_failed), color = MaterialTheme.colorScheme.error)
                HorizontalDivider()
            }
            Text(stringResource(R.string.offline_model_name), style = MaterialTheme.typography.titleMedium)
            Text(when (state.status) {
                ModelStatus.MISSING -> stringResource(R.string.offline_model_missing, (ParakeetModel.TOTAL_BYTES + 500_000L) / 1_000_000)
                ModelStatus.DOWNLOADING -> stringResource(R.string.offline_model_progress, state.percent)
                ModelStatus.READY -> stringResource(R.string.offline_model_ready)
                ModelStatus.FAILED -> stringResource(R.string.offline_model_failed)
                ModelStatus.NO_SPACE -> stringResource(R.string.offline_model_no_space)
                ModelStatus.UNSUPPORTED -> stringResource(R.string.offline_model_unsupported)
            }, style = MaterialTheme.typography.bodyMedium)
            when (state.status) {
                ModelStatus.DOWNLOADING -> {
                    LinearProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(model::cancel) { Text(stringResource(android.R.string.cancel)) }
                }
                ModelStatus.READY -> OutlinedButton(model::remove, enabled = enabled) { Text(stringResource(R.string.offline_model_remove)) }
                ModelStatus.UNSUPPORTED -> Unit
                else -> Button(model::download, enabled = enabled) {
                    Text(stringResource(if (state.status == ModelStatus.MISSING) R.string.offline_model_download else R.string.offline_model_retry))
                }
            }
        }
    }
}

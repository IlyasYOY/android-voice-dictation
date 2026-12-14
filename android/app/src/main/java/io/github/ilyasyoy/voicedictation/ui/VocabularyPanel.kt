package io.github.ilyasyoy.voicedictation.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ilyasyoy.voicedictation.R
import io.github.ilyasyoy.voicedictation.data.*

internal data class VocabularyFileActions(
    val importWords: () -> Unit,
    val exportWords: (List<String>) -> Unit,
    val status: String?,
)

/** Registered once at the Activity's root, independently of the adaptive drawer and pane. */
@Composable
internal fun rememberVocabularyFileActions(): VocabularyFileActions {
    val model: VocabularyViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    var imported by remember { mutableStateOf<Int?>(null) }
    var exported by remember { mutableStateOf(false) }
    // Keep the bytes captured at the tap through pane changes and Activity recreation.
    var pendingExport by rememberSaveable { mutableStateOf<ByteArray?>(null) }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { imported = null; exported = false; model.importWords(uri) { imported = it } }
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val data = pendingExport
        pendingExport = null
        if (uri != null && data != null) {
            imported = null; exported = false; model.exportWords(uri, data) { exported = true }
        }
    }
    return VocabularyFileActions(
        importWords = { importPicker.launch(arrayOf("text/plain", "application/octet-stream")) },
        exportWords = { words ->
            pendingExport = VocabularyTransfer.encode(words)
            exportPicker.launch("voice-dictation-words.txt")
        },
        status = imported?.let { stringResource(R.string.words_import_added, it.toString()) }
            ?: if (exported) stringResource(R.string.words_export_done) else null,
    )
}

@Composable
internal fun VocabularyPanel(ui: HistoryUiState, modifier: Modifier = Modifier, quickAdd: Boolean = false,
    fileActions: VocabularyFileActions? = null) {
    val model: VocabularyViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val issue by model.issue.collectAsStateWithLifecycle()
    VocabularyContent(state, busy, issue, ui, model::save, model::delete, model::reload, modifier, model::clearIssue, quickAdd, model::deleteAll,
        onImport = fileActions?.importWords, onExport = fileActions?.exportWords, transferStatus = fileActions?.status)
}

/** Same panel in the persistent pane and modal sheet. Rendering never starts capture or a request. */
@Composable
internal fun VocabularyContent(state: VocabularyState, busy: Boolean, issue: VocabularyIssue?, ui: HistoryUiState,
    onSave: (String?, String, () -> Unit) -> Unit, onDelete: (String) -> Unit, onReload: () -> Unit,
    modifier: Modifier = Modifier, onClearIssue: () -> Unit = {}, quickAdd: Boolean = false,
    onDeleteAll: ((Set<String>, () -> Unit) -> Unit)? = null,
    onImport: (() -> Unit)? = null, onExport: ((List<String>) -> Unit)? = null, transferStatus: String? = null) {
    val focus = LocalFocusManager.current
    var confirming by remember { mutableStateOf<Set<String>?>(null) }
    val selected = ui.chosenWords.intersect(state.words.toSet())
    fun leaveSelection() {
        ui.choosingWords = false
        ui.chosenWords = emptySet()
    }
    confirming?.let { captured ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text(stringResource(R.string.words_delete_selected)) },
            text = { Text(stringResource(R.string.words_delete_selected_confirm, captured.size.toString())) },
            dismissButton = { TextButton({ confirming = null }) { Text(stringResource(android.R.string.cancel)) } },
            confirmButton = { TextButton({
                confirming = null
                onDeleteAll?.invoke(captured, ::leaveSelection)
            }, enabled = !busy, modifier = Modifier.testTag("words_confirm_delete")) { Text(stringResource(R.string.words_delete_selected)) } },
        )
    }
    val submit = {
        val submitted = ui.wordInput.text
        onSave(null, submitted) { if (ui.wordInput.text == submitted) ui.wordInput = TextFieldValue() }
    }
    val entry: @Composable () -> Unit = {
        if (onDeleteAll != null && ui.choosingWords) {
            Text(stringResource(R.string.words_selected_count, selected.size.toString()), Modifier.testTag("words_selected_count"))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton({ ui.chosenWords = state.words.toSet() }, enabled = state.readable && !busy && selected.size < state.words.size,
                    modifier = Modifier.testTag("words_select_all")) { Text(stringResource(R.string.words_select_all)) }
                TextButton(::leaveSelection, enabled = !busy) { Text(stringResource(android.R.string.cancel)) }
            }
            TextButton({ confirming = selected }, enabled = state.readable && !busy && selected.isNotEmpty(),
                modifier = Modifier.testTag("words_delete_selected")) {
                Text(stringResource(R.string.words_delete_selected), color = if (selected.isNotEmpty() && state.readable && !busy) MaterialTheme.colorScheme.error else LocalContentColor.current)
            }
        } else {
            WordEntry(ui.wordInput, { ui.wordInput = it; onClearIssue() }, submit,
                stringResource(R.string.words_new), stringResource(R.string.words_add), "words_add_input", "words_add",
                enabled = state.readable, restoreFocus = ui.wordFocus == "add", onFocus = { ui.wordFocus = "add" },
                canSubmit = !busy, quickAdd = quickAdd)
            if (onDeleteAll != null && state.words.isNotEmpty()) TextButton({
                ui.wordMenu = null
                focus.clearFocus()
                onClearIssue()
                ui.choosingWords = true
            }, enabled = state.readable && !busy, modifier = Modifier.testTag("words_select")) {
                Text(stringResource(R.string.words_select))
            }
        }
        val error = if (!state.readable && !busy) VocabularyIssue.STORAGE else issue
        if (error != null) Text(stringResource(when (error) {
            VocabularyIssue.EMPTY -> R.string.words_empty_error
            VocabularyIssue.INVALID -> R.string.words_invalid
            VocabularyIssue.DUPLICATE -> R.string.words_duplicate
            VocabularyIssue.CAPACITY -> R.string.words_capacity
            VocabularyIssue.MISSING -> R.string.words_missing
            VocabularyIssue.STORAGE -> R.string.words_storage
            VocabularyIssue.FILE -> R.string.words_file_error
        }), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(vertical = 4.dp).testTag("words_error").semantics { liveRegion = LiveRegionMode.Polite })
        if (!state.readable || issue == VocabularyIssue.STORAGE) TextButton(onReload,
            enabled = !busy, modifier = Modifier.testTag("words_reload")) { Text(stringResource(R.string.words_reload)) }
    }
    val rows: @Composable (Modifier) -> Unit = { listModifier ->
        LazyColumn(listModifier.fillMaxWidth().testTag("words_list"), state = ui.wordList,
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.readable && state.words.isEmpty()) item("header:empty") {
                Text(stringResource(R.string.words_empty), Modifier.padding(8.dp), style = MaterialTheme.typography.titleMedium)
            }
            items(state.words, key = { "word:$it" }) { word ->
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
                        val selection = ui.choosingWords && onDeleteAll != null
                        val checked = word in selected
                        val rowModifier = if (selection) Modifier.fillMaxWidth().toggleable(
                            value = checked, enabled = state.readable && !busy, role = Role.Checkbox,
                            onValueChange = { ui.chosenWords = if (it) selected + word else selected - word },
                        ) else Modifier.fillMaxWidth()
                        Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
                            if (selection) Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
                            Text(word, Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyLarge)
                            if (!selection) Box {
                                val label = stringResource(R.string.words_options, word)
                                IconButton({ ui.wordMenu = word }, enabled = !busy,
                                    modifier = Modifier.size(48.dp).testTag("word_menu_$word").semantics { contentDescription = label }) {
                                    val color = MaterialTheme.colorScheme.onSurfaceVariant
                                    Canvas(Modifier.size(20.dp)) { for (i in -1..1) drawCircle(color, 1.5.dp.toPx(), center.copy(y = center.y + i * 6.dp.toPx())) }
                                }
                                DropdownMenu(ui.wordMenu == word, { ui.wordMenu = null }) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.words_edit)) },
                                        onClick = {
                                            ui.wordMenu = null; ui.editingWord = word
                                            ui.wordEdit = TextFieldValue(word, TextRange(word.length)); ui.wordFocus = "edit"
                                            onClearIssue()
                                        }, modifier = Modifier.testTag("word_edit_$word"))
                                    DropdownMenuItem(text = { Text(stringResource(R.string.words_delete), color = MaterialTheme.colorScheme.error) },
                                        onClick = { ui.wordMenu = null; if (ui.editingWord == word) { ui.editingWord = null; ui.wordFocus = null; focus.clearFocus() }; onDelete(word) },
                                        modifier = Modifier.testTag("word_delete_$word"))
                                }
                            }
                        }
                        if (ui.editingWord == word && !selection) {
                            val save = {
                                val submitted = ui.wordEdit.text
                                onSave(word, submitted) {
                                    if (ui.editingWord == word && ui.wordEdit.text == submitted) {
                                        ui.editingWord = null; ui.wordFocus = null; focus.clearFocus()
                                    }
                                }
                            }
                            WordEntry(ui.wordEdit, { ui.wordEdit = it; onClearIssue() }, save,
                                stringResource(R.string.words_edit), stringResource(R.string.words_save), "words_edit_input", "words_save",
                                enabled = !busy && state.readable, restoreFocus = ui.wordFocus == "edit", onFocus = { ui.wordFocus = "edit" })
                            TextButton({ ui.editingWord = null; ui.wordFocus = null; focus.clearFocus(); onClearIssue() }, enabled = !busy) {
                                Text(stringResource(android.R.string.cancel))
                            }
                        }
                    }
                }
            }
        }
    }
    val fileActions: @Composable () -> Unit = {
        if (!quickAdd && (onExport != null || (onImport != null && !ui.choosingWords))) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).padding(end = 8.dp)) {
                    if (transferStatus != null && issue == null) Text(transferStatus,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                if (onImport != null && !ui.choosingWords) {
                    VocabularyTransferButton(true, state.readable && !busy, onClick = onImport)
                }
                if (onExport != null) {
                    VocabularyTransferButton(false, state.readable && !busy && (!ui.choosingWords || selected.isNotEmpty()),
                        selectedOnly = ui.choosingWords) {
                        onExport(if (ui.choosingWords) state.words.filter { it in selected } else state.words)
                    }
                }
            }
        }
    }
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("words_content")) {
        // Measure the fixed footer first; the editor adapts to the space left above it.
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val stackedEditor = LocalDensity.current.fontScale > 1.3f || maxWidth < 240.dp
            val editorHeight = if (ui.choosingWords || stackedEditor) 220.dp else 150.dp
            val listHeight = maxOf(120.dp, maxHeight)
            if (maxHeight < editorHeight) {
                Column(Modifier.fillMaxSize().verticalScroll(ui.wordFormScroll)) {
                    entry(); rows(Modifier.height(listHeight))
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    entry(); rows(Modifier.weight(1f))
                }
            }
        }
        fileActions()
    }
}

@Composable
private fun VocabularyTransferButton(importing: Boolean, enabled: Boolean, selectedOnly: Boolean = false, onClick: () -> Unit) {
    val label = stringResource(when {
        importing -> R.string.words_import
        selectedOnly -> R.string.words_export_selected
        else -> R.string.words_export
    })
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)
        .testTag(if (importing) "words_import_file" else "words_export_file")
        .semantics { contentDescription = label }) {
        val color = LocalContentColor.current
        Canvas(Modifier.size(22.dp)) {
            val unit = size.width / 24f
            fun segment(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
                color, Offset(x1 * unit, y1 * unit), Offset(x2 * unit, y2 * unit), 1.8f * unit, StrokeCap.Round,
            )
            segment(4f, 15f, 4f, 21f); segment(4f, 21f, 20f, 21f); segment(20f, 21f, 20f, 15f)
            segment(12f, 3f, 12f, 16f)
            val tip = if (importing) 16f else 3f
            val shoulder = if (importing) 11f else 8f
            segment(7f, shoulder, 12f, tip); segment(12f, tip, 17f, shoulder)
        }
    }
}

@Composable
private fun WordEntry(value: TextFieldValue, onValue: (TextFieldValue) -> Unit, onSubmit: () -> Unit,
    label: String, action: String, inputTag: String, actionTag: String, enabled: Boolean,
    restoreFocus: Boolean, onFocus: () -> Unit, canSubmit: Boolean = true, quickAdd: Boolean = false) {
    val requester = remember { FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(enabled, quickAdd) {
        if (enabled && (restoreFocus || quickAdd)) {
            requester.requestFocus()
            if (quickAdd) keyboard?.show()
        }
    }
    val field: @Composable (Modifier) -> Unit = { modifier ->
        OutlinedTextField(value, onValue, enabled = enabled, singleLine = true, label = { Text(label) },
            shape = RoundedCornerShape(14.dp), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (enabled && canSubmit) onSubmit() }),
            modifier = modifier.testTag(inputTag).focusRequester(requester).onFocusChanged { if (it.isFocused) onFocus() })
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (LocalDensity.current.fontScale > 1.3f || maxWidth < 240.dp) Column {
            field(Modifier.fillMaxWidth())
            Button(onSubmit, enabled = enabled && canSubmit && value.text.isNotBlank(), modifier = Modifier.align(Alignment.End).testTag(actionTag)) { Text(action) }
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            field(Modifier.weight(1f))
            Button(onSubmit, enabled = enabled && canSubmit && value.text.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp).testTag(actionTag)) { Text(action) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryPanel(ui: HistoryUiState, onWordsSelected: () -> Unit, modifier: Modifier = Modifier,
    words: @Composable (Modifier) -> Unit, history: @Composable (Modifier) -> Unit) {
    val focus = LocalFocusManager.current
    Column(modifier.fillMaxWidth()) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).testTag("history_tabs")) {
            listOf(R.string.history_title, R.string.words_title).forEachIndexed { index, label ->
                SegmentedButton(selected = ui.wordsSelected == (index == 1), onClick = {
                    ui.wordFocus = null; focus.clearFocus(); ui.wordsSelected = index == 1
                    if (index == 1) onWordsSelected()
                }, shape = SegmentedButtonDefaults.itemShape(index, 2), icon = {},
                    colors = SegmentedButtonDefaults.colors(activeContainerColor = MaterialTheme.colorScheme.primary,
                        activeContentColor = MaterialTheme.colorScheme.onPrimary,
                        inactiveContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                    modifier = Modifier.heightIn(min = 48.dp).testTag(if (index == 0) "history_tab" else "words_tab")) { Text(stringResource(label)) }
            }
        }
        if (ui.wordsSelected) words(Modifier.weight(1f)) else history(Modifier.weight(1f))
    }
}

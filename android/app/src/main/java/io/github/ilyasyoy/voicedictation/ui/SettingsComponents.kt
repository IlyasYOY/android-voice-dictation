package io.github.ilyasyoy.voicedictation.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import io.github.ilyasyoy.voicedictation.R

@Composable
internal fun RecognitionModePicker(localOnly: Boolean, enabled: Boolean, saveFailed: Boolean,
    onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val shape = RoundedCornerShape(24.dp)
    SettingsSection(stringResource(R.string.settings_recognition)) {
        Surface(shape = shape, color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.selectableGroup().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                for (offline in listOf(true, false)) {
                    val selected = offline == localOnly
                    val fill = when {
                        !selected -> Color.Transparent
                        !offline -> colors.primaryContainer
                        dark -> Color(0xFF31564D)
                        else -> Color(0xFFD2EFE5)
                    }
                    val ink = when {
                        !selected -> colors.onSurfaceVariant
                        !offline -> colors.onPrimaryContainer
                        dark -> Color(0xFFA8E6CF)
                        else -> Color(0xFF153932)
                    }
                    Box(Modifier.weight(1f).clip(shape).background(fill)
                        .testTag(if (offline) "offline_only" else "online_mode")
                        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton) { if (!selected) onChange(offline) }
                        .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center) {
                        Text(stringResource(if (offline) R.string.settings_offline else R.string.settings_online),
                            color = ink, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        Text(stringResource(if (localOnly) R.string.offline_only_hint else R.string.settings_online_hint),
            Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (saveFailed) Text(stringResource(R.string.offline_only_save_failed),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error)
    }
}

@Composable
internal fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, Modifier.padding(horizontal = 4.dp).semantics { heading() },
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

@Composable
internal fun SettingsGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer) { Column(content = content) }
}

@Composable
internal fun SettingsRow(title: String, tag: String, detail: String? = null, value: String? = null,
    expanded: Boolean? = null, external: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val stateLabel = when {
        external -> stringResource(R.string.openai_billing_browser)
        expanded != null -> stringResource(if (expanded) R.string.history_drawer_expanded else R.string.history_drawer_collapsed)
        else -> null
    }
    Row(Modifier.fillMaxWidth().testTag(tag).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { if (stateLabel != null) stateDescription = stateLabel }
        .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.5f))
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (value != null) Text(value, style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        val tint = MaterialTheme.colorScheme.onSurfaceVariant
        if (external) Text("↗", Modifier.clearAndSetSemantics {}, color = tint)
        else DisclosureChevron(expanded ?: false,
            if (expanded == null) Modifier.rotate(-90f) else Modifier, tint)
    }
}

@Composable
internal fun SettingsDivider() = HorizontalDivider(Modifier.padding(horizontal = 16.dp),
    color = MaterialTheme.colorScheme.outlineVariant)

/** The same chevron as the transcript toggle in History, not a font glyph. */
@Composable
internal fun DisclosureChevron(expanded: Boolean, modifier: Modifier = Modifier, color: Color = LocalContentColor.current) {
    Canvas(modifier.size(20.dp)) {
        val path = Path().apply {
            moveTo(size.width * .2f, size.height * if (expanded) .65f else .35f)
            lineTo(center.x, size.height * if (expanded) .35f else .65f)
            lineTo(size.width * .8f, size.height * if (expanded) .65f else .35f)
        }
        drawPath(path, color, style = Stroke(2.dp.toPx()))
    }
}

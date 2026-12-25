package com.istvanmakary.homatic.ui.moreinfo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.clickable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.ui.common.SectionCard
import com.istvanmakary.homatic.ui.common.SectionHeader
import com.istvanmakary.homatic.ui.icons.MdiIcon

/** Colours of the more-info sheet and statistics screen, taken from the Material colour scheme. */
internal data class GroupedColors(val page: Color, val row: Color, val tint: Color, val track: Color, val fill: Color)

@Composable
internal fun groupedColors(): GroupedColors {
    val c = MaterialTheme.colorScheme
    return GroupedColors(c.surfaceContainerLow, c.surfaceContainer, c.primary, c.surfaceVariant, c.surfaceContainerHighest)
}

/** Material type styles used by the more-info rows. */
internal object ListText {
    val body: TextStyle @Composable get() = MaterialTheme.typography.bodyLarge
    val bodyValue: TextStyle @Composable get() = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum")
    val header: TextStyle @Composable get() = MaterialTheme.typography.titleSmall
    val footer: TextStyle @Composable get() = MaterialTheme.typography.bodySmall
    val caption: TextStyle @Composable get() = MaterialTheme.typography.bodySmall
    val callout: TextStyle @Composable get() = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
    val title2: TextStyle @Composable get() = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum")
    val nav: TextStyle @Composable get() = MaterialTheme.typography.titleLarge
}

internal val ListMargin = 16.dp
internal val RowInset = 16.dp

/** The rows of one [ListSection]. [row] is custom content (padded); [item] is a `ListItem`-based row that pads itself. */
internal class SectionScope {
    class Row(val dividerInset: Dp, val padded: Boolean, val content: @Composable () -> Unit)

    val rows = mutableListOf<Row>()
    fun row(dividerInset: Dp = RowInset, content: @Composable () -> Unit) { rows += Row(dividerInset, true, content) }
    fun item(dividerInset: Dp = RowInset, content: @Composable () -> Unit) { rows += Row(dividerInset, false, content) }
}

/** One section: optional header above, a Material card of rows with dividers, optional footer. Nothing when it has no rows. */
@Composable
internal fun ListSection(header: String? = null, footer: String? = null, content: @Composable SectionScope.() -> Unit) {
    val scope = SectionScope().also { it.content() }
    if (scope.rows.isEmpty()) return
    if (header != null) SectionHeader(header) else androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 16.dp))
    SectionCard(footer = footer) {
        scope.rows.forEachIndexed { i, r ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = r.dividerInset))
            if (r.padded) Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = RowInset), contentAlignment = Alignment.CenterStart) { r.content() }
            else r.content()
        }
    }
}

@Composable
private fun rowColors() = ListItemDefaults.colors(containerColor = Color.Transparent)

/** Title left, a Material switch right (the whole row toggles). */
@Composable
internal fun ToggleRow(title: String, checked: Boolean, enabled: Boolean = true, onToggle: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        trailingContent = { Switch(checked, null, enabled = enabled) },
        colors = rowColors(),
        modifier = Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onToggle),
    )
}

/** A text button row. */
@Composable
internal fun ButtonRow(title: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(
        onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = enabled, shape = androidx.compose.ui.graphics.RectangleShape,
        contentPadding = PaddingValues(horizontal = RowInset),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) { PendingText(title, if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)) }
    }
}

/** Text that turns into a spinner while the entity's action is slow (`.pendingIndicator()`). */
@Composable
internal fun PendingText(title: String, color: Color) {
    com.istvanmakary.homatic.ui.cards.PendingIndicator {
        Text(title, style = ListText.body, color = color)
    }
}

/** Label left, value right. */
@Composable
internal fun ValueRow(label: String, value: String) {
    ListItem(
        headlineContent = { Text(label) },
        trailingContent = { Text(value, style = ListText.body, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 220.dp)) },
        colors = rowColors(),
    )
}

/** A menu picker: title left, the current choice right; tapping opens the options in a Material dropdown. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PickerRow(title: String, current: String?, options: List<Pair<String, String>>, enabled: Boolean = true, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ListItem(
            headlineContent = { Text(title) },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(options.firstOrNull { it.first == current }?.second ?: "", style = ListText.body, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
                    PickerChevron(open)
                }
            },
            colors = rowColors(),
            modifier = Modifier.clickable(enabled = enabled, role = Role.DropdownList) { open = true },
        )
        DropdownMenu(open, { open = false }) {
            for ((value, label) in options) DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onPick(value) })
        }
    }
}

@Composable
private fun PickerChevron(expanded: Boolean) =
    MdiIcon(if (expanded) "mdi:menu-up" else "mdi:menu-down", MaterialTheme.colorScheme.onSurfaceVariant, 24.dp)

/**
 * A Material 3 slider. [onChange] fires with every move, [onEnd] once on release (or tap); values snap to [step]
 * (the same contract as the iOS slider, so callers decide between live and send-on-release).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomaticSlider(
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    modifier: Modifier = Modifier,
    step: Double = 0.0,
    enabled: Boolean = true,
    onChange: (Double) -> Unit = {},
    onEnd: (Double) -> Unit = {},
) {
    // An entity reporting min > max (or a NaN bound) would make every coerceIn below throw: collapse it instead.
    val range = if (range.start.isNaN() || range.endInclusive.isNaN() || range.endInclusive < range.start) range.start.takeUnless { it.isNaN() }.let { (it ?: 0.0)..((it ?: 0.0) + 1.0) } else range
    var last by remember { mutableStateOf(value) }
    // The thumb follows the finger even when the caller does not feed the value back while dragging.
    var drag by remember { mutableStateOf<Double?>(null) }
    // No Material tick marks (a 1-100 % slider would be a comb); snapping to [step] is done here.
    fun snap(v: Double): Double =
        if (step > 0) (range.start + Math.round((v - range.start) / step) * step).coerceIn(range.start, range.endInclusive) else v
    Slider(
        value = (drag ?: value).coerceIn(range.start, range.endInclusive).toFloat(),
        onValueChange = { last = snap(it.toDouble()); drag = last; onChange(last) },
        modifier = modifier,
        enabled = enabled,
        valueRange = range.start.toFloat()..range.endInclusive.toFloat(),
        onValueChangeFinished = { drag = null; onEnd(last) },
    )
}

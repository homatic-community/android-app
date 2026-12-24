package com.istvanmakary.homatic.ui.moreinfo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import kotlin.math.roundToInt

/** Colours of an iOS inset-grouped list (the more-info sheet is one): page, row fill, tint, switch green, slider track. */
internal data class GroupedColors(val page: Color, val row: Color, val tint: Color, val green: Color, val track: Color, val fill: Color)

@Composable
internal fun groupedColors(): GroupedColors =
    if (LocalPalette.current.dark) GroupedColors(
        Color.Black, Color(0xFF1C1C1E), Color(0xFF0A84FF), Color(0xFF30D158), Color(0xFF3A3A3C), Color(0xFF2C2C2E),
    ) else GroupedColors(
        Color(0xFFF2F2F7), Color.White, Color(0xFF007AFF), Color(0xFF34C759), Color(0xFFE5E5EA), Color(0xFFEEEEF0),
    )

/** SwiftUI body / title / caption sizes. */
internal object ListText {
    val body = TextStyle(fontSize = 17.sp)
    val bodyValue = TextStyle(fontSize = 17.sp, fontFeatureSettings = "tnum")
    val header = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    val footer = TextStyle(fontSize = 13.sp)
    val caption = TextStyle(fontSize = 12.sp)
    val callout = TextStyle(fontSize = 16.sp, fontFeatureSettings = "tnum")
    val title2 = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    val nav = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
}

internal val ListMargin = 20.dp
internal val RowInset = 16.dp
private val SectionShape = RoundedCornerShape(26.dp)

/** The rows of one [ListSection]. A row may add its own left divider inset (rows with a leading icon). */
internal class SectionScope {
    class Row(val dividerInset: Dp, val content: @Composable () -> Unit)

    val rows = mutableListOf<Row>()
    fun row(dividerInset: Dp = RowInset, content: @Composable () -> Unit) { rows += Row(dividerInset, content) }
}

/** One grouped section: optional header above, rounded card of rows with inset dividers, optional footer. Nothing when it has no rows. */
@Composable
internal fun ListSection(header: String? = null, footer: String? = null, content: @Composable SectionScope.() -> Unit) {
    val colors = groupedColors()
    val palette = LocalPalette.current
    val scope = SectionScope().also { it.content() }
    if (scope.rows.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = ListMargin).padding(top = if (header != null) 28.dp else 35.dp)) {
        if (header != null) Text(
            header, style = ListText.header, color = palette.secondary,
            modifier = Modifier.padding(start = RowInset, bottom = 9.dp),
        )
        Column(Modifier.fillMaxWidth().clip(SectionShape).background(colors.row)) {
            scope.rows.forEachIndexed { i, r ->
                if (i > 0) Box(Modifier.padding(start = r.dividerInset, end = RowInset).fillMaxWidth().height(0.5.dp).background(palette.separator))
                Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = RowInset), contentAlignment = Alignment.CenterStart) { r.content() }
            }
        }
        if (footer != null) Text(
            footer, style = ListText.footer, color = palette.secondary,
            modifier = Modifier.padding(start = RowInset, end = RowInset, top = 8.dp),
        )
    }
}

/** Title left, a switch right (SwiftUI `Toggle`). */
@Composable
internal fun ToggleRow(title: String, checked: Boolean, enabled: Boolean = true, onToggle: (Boolean) -> Unit) {
    val colors = groupedColors()
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = ListText.body, color = palette.primary, modifier = Modifier.weight(1f))
        Switch(
            checked, onToggle, enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = colors.green, checkedThumbColor = Color.White, checkedBorderColor = Color.Transparent,
                uncheckedTrackColor = colors.track, uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

/** A tinted text button row (SwiftUI `Button` in a list). */
@Composable
internal fun ButtonRow(title: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = groupedColors()
    Box(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled, interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        PendingText(title, colors.tint.copy(alpha = if (enabled) 1f else 0.4f))
    }
}

/** Text that turns into a spinner while the entity's action is slow (`.pendingIndicator()`). */
@Composable
internal fun PendingText(title: String, color: Color) {
    com.istvanmakary.homatic.ui.cards.PendingIndicator {
        Text(title, style = ListText.body, color = color)
    }
}

/** Label left, value right (SwiftUI `LabeledContent`). */
@Composable
internal fun ValueRow(label: String, value: String) {
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = ListText.body, color = palette.primary, modifier = Modifier.padding(end = 16.dp))
        Text(value, style = ListText.body, color = palette.secondary, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

/** A menu picker: title left, the current choice and an up-down chevron right; tapping opens the options. */
@Composable
internal fun PickerRow(title: String, current: String?, options: List<Pair<String, String>>, enabled: Boolean = true, onPick: (String) -> Unit) {
    val palette = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .clickable(enabled = enabled, interactionSource = remember { MutableInteractionSource() }, indication = null) { open = true },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = ListText.body, color = palette.primary, modifier = Modifier.weight(1f))
            Text(options.firstOrNull { it.first == current }?.second ?: "", style = ListText.body, color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(4.dp))
            MdiIcon("mdi:unfold-more-horizontal", palette.secondary, 18.dp)
        }
        DropdownMenu(open, { open = false }) {
            for ((value, label) in options) DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onPick(value) })
        }
    }
}

/**
 * The iOS slider: a thin track, the filled part tinted, a white pill for the thumb. [onChange] fires with every move,
 * [onEnd] once on release (or tap); values snap to [step].
 */
@Composable
internal fun IosSlider(
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    modifier: Modifier = Modifier,
    step: Double = 0.0,
    enabled: Boolean = true,
    onChange: (Double) -> Unit = {},
    onEnd: (Double) -> Unit = {},
) {
    val colors = groupedColors()
    val density = LocalDensity.current
    var width by remember { mutableIntStateOf(1) }
    val thumbW = with(density) { 37.dp.toPx() }
    val travel = (width - thumbW).coerceAtLeast(1f)
    val frac = if (range.endInclusive > range.start) ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0.0, 1.0).toFloat() else 0f
    fun at(x: Float): Double {
        val f = ((x - thumbW / 2) / travel).coerceIn(0f, 1f)
        val raw = range.start + f * (range.endInclusive - range.start)
        return if (step > 0) (range.start + Math.round((raw - range.start) / step) * step).coerceIn(range.start, range.endInclusive) else raw
    }
    Box(
        modifier.height(32.dp).onSizeChanged { width = maxOf(it.width, 1) }.alpha(if (enabled) 1f else 0.4f)
            .pointerInput(range, step, enabled, travel) {
                if (!enabled) return@pointerInput
                var last = 0.0
                detectHorizontalDragGestures(
                    onDragStart = { last = at(it.x); onChange(last) },
                    onHorizontalDrag = { c, _ -> last = at(c.position.x); onChange(last) },
                    onDragEnd = { onEnd(last) },
                    onDragCancel = { onEnd(last) },
                )
            }
            .pointerInput(range, step, enabled, travel) {
                if (!enabled) return@pointerInput
                detectTapGestures { val v = at(it.x); onChange(v); onEnd(v) }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(Modifier.fillMaxWidth().height(32.dp)) {
            val h = 6.dp.toPx()
            val y = (size.height - h) / 2
            drawRoundRect(colors.track, Offset(0f, y), Size(size.width, h), CornerRadius(h / 2))
            drawRoundRect(colors.tint, Offset(0f, y), Size(thumbW / 2 + travel * frac, h), CornerRadius(h / 2))
        }
        Box(
            Modifier.offset { androidx.compose.ui.unit.IntOffset((travel * frac).roundToInt(), 0) }
                .size(37.dp, 24.dp).shadow(3.dp, RoundedCornerShape(12.dp)).background(Color.White, RoundedCornerShape(12.dp)),
        )
    }
}

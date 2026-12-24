package com.istvanmakary.homatic.ui.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.DashboardInfo
import com.istvanmakary.homatic.core.DashboardOrder
import com.istvanmakary.homatic.core.lovelace.DashboardCompatibility
import com.istvanmakary.homatic.core.onboarding.Onboarding
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.glass
import kotlin.math.roundToInt

/**
 * Dashboard order and compatibility on one page: a drawn tab bar that follows the order live, and the draggable list
 * (`DashboardOrder`, the same setting as Profile → Dashboard order). "Done" opens the app.
 * `reports`: null while the configs load. `order`: the saved order (one id per line), changed through `onOrder`.
 */
@Composable
fun OnboardingDashboardsStep(
    nav: OnboardingNav,
    dashboards: List<DashboardInfo>,
    reports: Map<String, DashboardCompatibility.Report>?,
    order: String,
    onOrder: (String) -> Unit,
) {
    val ordered = DashboardOrder.apply(dashboards, order)
    val tabs = DashboardOrder.tabs(ordered)
    val tabIDs = tabs.map { it.id }.toSet()
    OnboardingPage(nav, primary = tr("Done"), action = nav.next, later = nav.next, scrolls = false) {
        Column(Modifier.padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            OnboardingTitle(tr("Your dashboards"), tr("Drag to reorder. The first 4 go to the tab bar."))
            TabBarPreview(tabs)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
            .glass(LocalPalette.current, RoundedCornerShape(22.dp))) {
            ReorderColumn(ordered, { it.id }, { from, to -> onOrder(Onboarding.moved(ordered, from, to)) }) { d, handle ->
                DashboardOrderRow(d, d.id in tabIDs, reports, handle)
            }
        }
    }
}

/**
 * A column whose rows can be dragged by their `handle` (long list items have different heights, so the neighbour's
 * measured height decides when two rows swap). `onMove(from, to)` is called per swapped position.
 */
@Composable
private fun <T> ReorderColumn(items: List<T>, key: (T) -> String, onMove: (Int, Int) -> Unit, row: @Composable (T, Modifier) -> Unit) {
    val heights = remember { mutableStateMapOf<String, Int>() }
    var dragging by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val currentItems by rememberUpdatedStateOf(items)
    val currentMove by rememberUpdatedStateOf(onMove)
    Column {
        items.forEach { item ->
            val id = key(item)
            androidx.compose.runtime.key(id) {
                val handle = Modifier.pointerInput(id) {
                    detectDragGestures(
                        onDragStart = { dragging = id; offset = 0f },
                        onDragEnd = { dragging = null; offset = 0f },
                        onDragCancel = { dragging = null; offset = 0f },
                    ) { change, amount ->
                        change.consume()
                        offset += amount.y
                        val list = currentItems
                        val i = list.indexOfFirst { key(it) == id }
                        val mine = heights[id] ?: return@detectDragGestures
                        val down = list.getOrNull(i + 1)?.let { heights[key(it)] }
                        val up = list.getOrNull(i - 1)?.let { heights[key(it)] }
                        if (down != null && offset > (mine + down) / 2f) { currentMove(i, i + 1); offset -= down }
                        else if (up != null && offset < -(mine + up) / 2f) { currentMove(i, i - 1); offset += up }
                    }
                }
                val lifted = dragging == id
                Box(
                    Modifier.fillMaxWidth().onSizeChanged { heights[id] = it.height }
                        .zIndex(if (lifted) 1f else 0f)
                        .offset { IntOffset(0, if (lifted) offset.roundToInt() else 0) }
                        .then(if (lifted) Modifier.shadow(8.dp, RoundedCornerShape(12.dp)).background(LocalPalette.current.cardFill, RoundedCornerShape(12.dp)) else Modifier),
                ) { row(item, handle) }
            }
        }
    }
}

@Composable
private fun <T> rememberUpdatedStateOf(v: T) = androidx.compose.runtime.rememberUpdatedState(v)

/** The bottom bar as it will look: the tab dashboards + Profile, with brackets for "Tab bar" and "Under Profile". */
@Composable
fun TabBarPreview(tabs: List<DashboardInfo>) {
    val palette = LocalPalette.current
    Column(Modifier.fillMaxWidth().semantics { contentDescription = tabs.joinToString(", ") { it.title } }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().glass(palette, CircleShape).padding(vertical = 8.dp, horizontal = 6.dp)) {
            tabs.forEachIndexed { i, d -> TabItem(d.icon ?: "mdi:view-dashboard", d.title, i == 0, Modifier.weight(1f)) }
            TabItem("account-circle-outline", tr("Profile"), false, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 6.dp)) {
            Bracket(tr("Tab bar (%lld dashboards)", tabs.size), Modifier.weight(tabs.size.coerceAtLeast(1).toFloat()))
            Bracket(tr("Under Profile"), Modifier.weight(1f))
        }
    }
}

@Composable
private fun TabItem(icon: String, title: String, selected: Boolean, modifier: Modifier) {
    val c = if (selected) Theme.accent else LocalPalette.current.secondary
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        MdiIcon(icon, c, 22.dp)
        Text(title, style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Medium), color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Bracket(label: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Canvas(Modifier.fillMaxWidth().height(9.dp).padding(horizontal = 6.dp)) {
            val r = size
            val mid = r.height / 2
            val p = Path().apply {
                moveTo(0f, 0f); quadraticTo(0f, mid, 6.dp.toPx(), mid)
                lineTo(r.width / 2 - 5.dp.toPx(), mid); lineTo(r.width / 2, r.height); lineTo(r.width / 2 + 5.dp.toPx(), mid)
                lineTo(r.width - 6.dp.toPx(), mid); quadraticTo(r.width, mid, r.width, 0f)
            }
            drawPath(p, Brush.horizontalGradient(listOf(Theme.cyan, Theme.violet)), alpha = 0.7f,
                style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        Text(label, style = Typo.badgeLabel, color = LocalPalette.current.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** One dashboard in the order list: icon, title, where it goes (tab bar / under Profile) and how much of it is native. */
@Composable
fun DashboardOrderRow(dashboard: DashboardInfo, inTabs: Boolean, reports: Map<String, DashboardCompatibility.Report>?, handle: Modifier = Modifier) {
    val palette = LocalPalette.current
    val place = if (inTabs) tr("Tab bar") else if (dashboard.showInSidebar) tr("Under Profile") else tr("Under Profile · hidden")
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.width(28.dp).height(22.dp), contentAlignment = Alignment.Center) { GradientGlyph(dashboard.icon ?: "mdi:view-dashboard", 22.dp) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(dashboard.title, style = Typo.cardTitle, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                val c = if (inTabs) Theme.accent else palette.secondary
                Text(place, style = Typo.badgeLabel, color = c, maxLines = 1,
                    modifier = Modifier.background(c.copy(alpha = 0.14f), CircleShape).padding(horizontal = 8.dp, vertical = 3.dp))
            }
            Compatibility(dashboard, reports)
        }
        Box(handle.size(32.dp, 22.dp), contentAlignment = Alignment.Center) { MdiIcon("drag-horizontal-variant", palette.tertiary, 22.dp) }
    }
}

@Composable
private fun Compatibility(d: DashboardInfo, reports: Map<String, DashboardCompatibility.Report>?) {
    val palette = LocalPalette.current
    val r = reports?.get(d.id)
    if (d.kind == DashboardInfo.Kind.music) {
        Text(tr("Native screen"), style = Typo.caption, color = palette.secondary)
    } else if (r != null) {
        if (r.total == 0) Text(tr("No cards"), style = Typo.caption, color = palette.secondary)
        else Text(tr("Compatibility: %lld / %lld cards (%lld%%)", r.supported, r.total, r.percent), style = Typo.caption, color = palette.secondary)
        if (r.viaPlugin.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Top) {
            MdiIcon("puzzle-outline", palette.secondary, 13.dp, Modifier.padding(top = 1.dp))
            Text(tr("With plugin: %@", r.viaPluginText), style = Typo.caption, color = palette.secondary)
        }
        if (r.unsupported.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Top) {
            MdiIcon("alert", Orange, 13.dp, Modifier.padding(top = 1.dp))
            Text(tr("Not supported: %@", r.unsupportedText), style = Typo.caption, color = Orange)
        }
    } else if (reports == null) {
        Text(tr("Checking…"), style = Typo.caption, color = palette.tertiary)
    }
}

private val Orange = Color(0xFFFF9F0A)

package com.istvanmakary.homatic.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.lovelace.Grid
import com.istvanmakary.homatic.core.lovelace.Visibility
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.LocalScreenWidth
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.cards.CardView
import kotlin.math.roundToInt

/** Whether a tile config has inline features (iOS `TileFeatures.list(c)` not empty). */
var hasInlineFeatures: (JSON) -> Boolean = { com.istvanmakary.homatic.core.cards.TileFeatures.list(it).isNotEmpty() }

/** One Lovelace view: header, badges, then sections or masonry cards (iOS `ViewRenderer`). */
@Composable
fun ViewRenderer(view: JSON, modifier: Modifier = Modifier) {
    val width = LocalScreenWidth.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        view["header"]["card"]?.let { CardView(it, Modifier.padding(top = 4.dp)) }
        Badges(view["badges"].array.orEmpty())
        if (view["type"].string == "sections") Sections(view, width) else Masonry(view["cards"].array.orEmpty(), width)
    }
}

@Composable
private fun Sections(view: JSON, width: Double) {
    val store = LocalStore.current
    val lookup = { id: String -> store.entity(id).value }
    val visible = view["sections"].array.orEmpty().filter { Visibility.isVisible(it["visibility"], width, lookup) && Grid.hasContent(it) }
    val n = Grid.sectionColumns(view, width)
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        visible.chunked(n).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                row.forEach { SectionView(it, Modifier.weight(1f)) }
                repeat(n - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Masonry(cards: List<JSON>, width: Double) {
    val n = Grid.masonryColumns(width)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        for (col in 0 until n) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                cards.filterIndexed { i, _ -> i % n == col }.forEach { CardView(it) }
            }
        }
    }
}

/** Section: cards in a 12-column grid (grid_options.columns). */
@Composable
fun SectionView(section: JSON, modifier: Modifier = Modifier) {
    val store = LocalStore.current
    val width = LocalScreenWidth.current
    val cards = section["cards"].array.orEmpty().filter {
        !Grid.isPopup(it) && Visibility.isShown(it, width) { id -> store.entity(id).value }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Grid.rows(cards, hasInlineFeatures).forEach { row ->
            GridRow(row.map { it.cols }) { row.forEach { CardView(it.card) } }
        }
    }
}

/** One row of a 12-column grid: each child gets `spans` columns; the row is as tall as its tallest card. */
@Composable
fun GridRow(spans: List<Int>, spacing: androidx.compose.ui.unit.Dp = 8.dp, equalCells: Boolean = false, content: @Composable () -> Unit) {
    Layout(content) { measurables, constraints ->
        val gap = spacing.toPx().toDouble()
        val widths = (if (equalCells) List(spans.size) { (constraints.maxWidth - gap * (spans.size - 1)) / spans.size } else Grid.cellWidths(constraints.maxWidth.toDouble(), spans, gap)).map { it.roundToInt().coerceAtLeast(0) }
        // A lone card is measured at its natural height (intrinsics can overshoot); neighbours stretch to the tallest.
        if (measurables.size == 1) {
            val p = measurables[0].measure(Constraints(widths[0], widths[0], 0, Constraints.Infinity))
            return@Layout layout(constraints.maxWidth, p.height) { p.place(0, 0) }
        }
        val heights = measurables.zip(widths).map { (m, w) -> m.maxIntrinsicHeight(w) }
        val h = heights.maxOrNull() ?: 0
        // Every cell as tall as the row (like SwiftUI's layout proposing the row height), never shorter than its content.
        val placeables = measurables.zip(widths).map { (m, w) -> m.measure(Constraints(w, w, h, h)) }
        layout(constraints.maxWidth, h) {
            var x = 0.0
            placeables.zip(widths).forEach { (p, w) -> p.place(x.roundToInt(), 0); x += w + gap }
        }
    }
}

package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.LocalScreenWidth
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.dashboard.GridRow
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.visibleWhen

/** Containers: conditional, stacks, grid (iOS CardView.swift). */
object LayoutCards {
    val renderers: Map<String, CardRenderer> = mapOf(
        "conditional" to { c -> if (visibleWhen(c["conditions"])) c["card"]?.let { CardView(it) } },
        "vertical-stack" to { c -> VerticalStack(c) },
        "masonry" to { c -> VerticalStack(c) },
        "horizontal-stack" to { c -> HorizontalStack(c) },
        "grid" to { c -> GridCard(c) },
    )
}

@Composable
private fun VerticalStack(c: JSON) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { c["cards"].array.orEmpty().forEach { CardView(it) } }
}

@Composable
private fun HorizontalStack(c: JSON) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        c["cards"].array.orEmpty().forEach { CardView(it, Modifier.weight(1f)) }
    }
}

/** HA grid card: `columns` (3), `square` (true: every cell at least as tall as it is wide). */
@Composable
private fun GridCard(c: JSON) {
    val store = LocalStore.current
    val width = LocalScreenWidth.current
    val columns = maxOf(1, c["columns"].int ?: 3)
    val cards = c["cards"].array.orEmpty().filter {
        com.istvanmakary.homatic.core.lovelace.Visibility.isShown(it, width) { id -> store.entity(id).value }
    }
    val square = c["square"].bool != false
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        c["title"].string?.let { Text(it, style = Typo.cardTitle, color = LocalPalette.current.primary, modifier = Modifier.padding(start = 4.dp)) }
        cards.chunked(columns).forEach { row ->
            // Cells of one row share the row height (iOS stretches neighbours), so a short tile next to a tall one fills it.
            GridRow(List(columns) { 1 }, equalCells = true) {
                for (i in 0 until columns) {
                    val card = row.getOrNull(i)
                    Box(propagateMinConstraints = true) {
                        if (card != null) {
                            // At least square; a card that needs more height grows the row instead of overlapping the next.
                            if (square) AtLeastSquare { CardView(card, Modifier.fillMaxWidth()) } else CardView(card, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

/** As tall as wide, or taller if the content needs it. */
@Composable
fun AtLeastSquare(content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content) { measurables, constraints ->
        val w = constraints.maxWidth
        val natural = measurables.maxOfOrNull { it.maxIntrinsicHeight(w) } ?: 0
        val h = maxOf(w, natural)
        val placeables = measurables.map { it.measure(androidx.compose.ui.unit.Constraints.fixed(w, h)) }
        layout(w, h) { placeables.forEach { it.place(0, 0) } }
    }
}

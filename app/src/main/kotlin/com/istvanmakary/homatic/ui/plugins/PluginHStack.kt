package com.istvanmakary.homatic.ui.plugins

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp

/** How an `HStack` child takes part in sharing the row's width (the child's outermost `layoutId`). */
sealed interface HStackRole {
    /** Text and nested stacks: they share what the fixed children leave, and wrap / truncate inside it. */
    data object Flexible : HStackRole
    /** `fillWidth`: takes all the room left after the flexible children (split between several). */
    data object Fill : HStackRole
    /** `Spacer`: what is left at the end, at least `min` px. */
    data class Spacer(val minPx: Int) : HStackRole
}

fun Modifier.hstackRole(role: HStackRole): Modifier = layoutId(role)

/**
 * `HStack` like SwiftUI's: fixed-size children (icons, buttons, toggles…) get their size first, flexible ones (text,
 * stacks) share the rest so a long text wraps instead of squeezing a button, `fillWidth` children take what remains,
 * and Spacers get the leftovers. A plain Compose `Row` measures in order, so the first long text took all the width.
 */
@Composable
fun PluginHStack(spacing: Dp, align: Alignment.Vertical, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, c ->
        val gap = spacing.roundToPx()
        val n = measurables.size
        val bounded = c.hasBoundedWidth
        val roles = measurables.map { it.layoutId as? HStackRole }
        val spacerMin = roles.sumOf { (it as? HStackRole.Spacer)?.minPx ?: 0 }
        var remaining = if (bounded) (c.maxWidth - gap * (n - 1).coerceAtLeast(0) - spacerMin).coerceAtLeast(0) else Constraints.Infinity
        val placeables = arrayOfNulls<Placeable>(n)
        val loose = { w: Int -> Constraints(maxWidth = w.coerceAtLeast(0), maxHeight = c.maxHeight) }
        fun take(w: Int) { if (remaining != Constraints.Infinity) remaining = (remaining - w).coerceAtLeast(0) }

        // 1. Fixed children, in order.
        for (i in 0 until n) if (roles[i] == null) {
            val p = measurables[i].measure(loose(remaining)); placeables[i] = p; take(p.width)
        }
        // 2. Flexible children: the narrowest first, each at most an even share, so a short one keeps its natural width.
        val flexible = (0 until n).filter { roles[it] == HStackRole.Flexible }
        if (bounded) {
            val order = flexible.sortedBy { measurables[it].maxIntrinsicWidth(c.maxHeight) }
            order.forEachIndexed { k, i ->
                val share = remaining / (order.size - k)
                val p = measurables[i].measure(loose(share)); placeables[i] = p; take(p.width)
            }
        } else flexible.forEach { i -> placeables[i] = measurables[i].measure(loose(Constraints.Infinity)) }
        // 3. Fill children split what is left (their natural width where the row is unbounded).
        val fills = (0 until n).filter { roles[it] == HStackRole.Fill }
        fills.forEachIndexed { k, i ->
            val p = if (bounded) {
                val share = remaining / (fills.size - k)
                measurables[i].measure(Constraints(minWidth = share, maxWidth = share, maxHeight = c.maxHeight))
            } else measurables[i].measure(loose(Constraints.Infinity))
            placeables[i] = p; take(p.width)
        }
        // 4. Spacers: their minimum plus an even share of the leftovers.
        val spacers = (0 until n).filter { roles[it] is HStackRole.Spacer }
        spacers.forEachIndexed { k, i ->
            val extra = if (bounded) remaining / (spacers.size - k) else 0
            val w = (roles[i] as HStackRole.Spacer).minPx + extra
            placeables[i] = measurables[i].measure(Constraints.fixed(w, 0)); take(extra)
        }

        val ps = placeables.map { it!! }
        val content = ps.sumOf { it.width } + gap * (n - 1).coerceAtLeast(0)
        val width = (if (bounded && (spacers.isNotEmpty() || fills.isNotEmpty())) c.maxWidth else content).coerceIn(c.minWidth, c.maxWidth)
        val height = (ps.maxOfOrNull { it.height } ?: 0).coerceIn(c.minHeight, c.maxHeight)
        layout(width, height) {
            var x = 0
            ps.forEach { p -> p.place(x, align.align(p.height, height)); x += p.width + gap }
        }
    }
}


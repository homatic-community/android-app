package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.charts.ChartColors
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string

/** Pure logic of the custom cards (iOS `CustomButtonCard`, `MiniGraphCard`, `LayoutCard` in `InfoCards.swift`). */
object CustomCardsLogic {
    // MARK: custom:button-card

    /** A string field unless it is a button-card JS template (`[[[ … ]]]`), which is skipped. */
    fun text(j: JSON?): String? = j.string?.takeIf { !it.startsWith("[[[") }

    /** The first `state:` entry matching the entity (`value` with `operator`, default ==; `operator: default` always). */
    fun stateOverride(config: JSON, e: Entity): JSON? = config["state"].array.orEmpty().firstOrNull { s ->
        s["operator"].string == "default" || EntityFilter.legacy(s, e)
    }

    /** `color_type: card | label-card` tints the card surface instead of the icon. */
    fun tintsCardSurface(config: JSON): Boolean = config["color_type"].string.let { it == "card" || it == "label-card" }

    // MARK: custom:layout-card

    enum class Layout { Horizontal, Grid, Vertical }

    /** `layout_type` contains "horizontal" → side by side; "grid" with more than one column → grid; else stacked. */
    fun layout(config: JSON): Layout {
        val type = config["layout_type"].string ?: "masonry"
        return when {
            type.contains("horizontal") -> Layout.Horizontal
            type.contains("grid") && (gridColumns(config) ?: 0) > 1 -> Layout.Grid
            else -> Layout.Vertical
        }
    }

    private val REPEAT = Regex("repeat\\(\\s*(\\d+)")

    /** `grid-template-columns: 1fr 1fr` / `repeat(3, 1fr)` → column count. */
    fun gridColumns(config: JSON): Int? {
        val t = config["layout"]["grid-template-columns"].string ?: return null
        REPEAT.find(t)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return t.split(' ').filter { it.isNotEmpty() }.size
    }

    // MARK: custom:mini-graph-card

    /** Line colours: the entity's `color`, else `line_color`, else the chart palette (ARGB). */
    fun miniGraphColors(config: JSON, count: Int): List<Int> {
        val raw = config["entities"].array.orEmpty()
        val line = config["line_color"].string?.let(ChartColors::cssColor)
        return List(count) { i -> raw.getOrNull(i)?.get("color").string?.let(ChartColors::cssColor) ?: line ?: ChartColors.paletteColor(i) }
    }

    /** `show: { graph: false | "false" }` hides the chart. */
    fun showsGraph(config: JSON): Boolean = config["show"]["graph"].let { it.string != "false" && it.bool != false }

    /** Every `show` flag (icon, name, state, fill, legend) is on unless `false`. */
    fun shows(config: JSON, key: String): Boolean = config["show"][key].bool != false
}

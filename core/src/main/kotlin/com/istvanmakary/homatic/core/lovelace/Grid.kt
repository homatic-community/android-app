package com.istvanmakary.homatic.core.lovelace

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.string

/** Sections view layout: 12-column card rows, section columns per width, masonry columns (iOS DashboardScreen). */
object Grid {
    /** A section's card in a row: `cols` of 12. */
    data class Item(val card: JSON, val cols: Int)

    /** Section columns: `max_columns` (default 4), one per 340 pt. */
    fun sectionColumns(view: JSON, width: Double): Int = maxOf(1, minOf(view["max_columns"].int ?: 4, (width / 340).toInt()))

    /** Masonry (classic view) columns: one per 360 pt. */
    fun masonryColumns(width: Double): Int = maxOf(1, (width / 360).toInt())

    /** A Bubble Card pop-up: never rendered in place (opens as a sheet). */
    fun isPopup(card: JSON): Boolean = card["type"].string == "custom:bubble-card" && card["card_type"].string == "pop-up"

    /** The map card of a panel view (one card, shown full size), if that card is a map (iOS `DashboardScreen.fullScreenMap`). */
    fun fullScreenMap(view: JSON): JSON? {
        if (view["type"].string != "panel") return null
        val card = view["cards"].array?.firstOrNull() ?: return null
        return card.takeIf { it["type"].string == "map" }
    }

    /** A section holding only a Bubble pop-up renders nothing. */
    fun hasContent(section: JSON): Boolean = section["cards"].array.orEmpty().any { !isPopup(it) }

    /** Cards packed into rows of 12 columns, in order. */
    fun rows(cards: List<JSON>, hasInlineFeatures: (JSON) -> Boolean): List<List<Item>> {
        val rows = mutableListOf<List<Item>>()
        var current = mutableListOf<Item>()
        var used = 0
        for (c in cards) {
            val cols = columns(c, hasInlineFeatures)
            if (used + cols > 12 && current.isNotEmpty()) { rows += current; current = mutableListOf(); used = 0 }
            current += Item(c, cols); used += cols
        }
        if (current.isNotEmpty()) rows += current
        return rows
    }

    /** `grid_options.columns`, legacy `layout_options.grid_columns`, else HA's default width per card type. */
    fun columns(c: JSON, hasInlineFeatures: (JSON) -> Boolean): Int {
        // HA: a tile with inline features is at least 12 columns wide.
        if (c["features_position"].string == "inline" && hasInlineFeatures(c)) return 12
        c["grid_options"]["columns"]?.let { g ->
            if (g.string == "full") return 12
            g.int?.let { return it.coerceIn(1, 12) }
        }
        c["layout_options"]["grid_columns"].int?.let { return minOf(12, it * 3) }
        return when (c["type"].string) {
            "tile", "button", "entity", "sensor", "gauge", "custom:mushroom-light-card", "custom:mushroom-entity-card",
            "custom:mushroom-template-card", "custom:mushroom-legacy-template-card", "custom:mushroom-climate-card" -> 6
            else -> 12
        }
    }

    /** Widths of a 12-column row's cells: `spans` columns each, `spacing` between columns. */
    fun cellWidths(total: Double, spans: List<Int>, spacing: Double = 8.0): List<Double> {
        val col = (total - spacing * 11) / 12
        return spans.map { col * it + spacing * (it - 1) }
    }
}

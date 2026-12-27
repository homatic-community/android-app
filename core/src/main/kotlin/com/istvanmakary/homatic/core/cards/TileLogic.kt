package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.format.roundedInt
import kotlin.math.min

/** Pure parts of the tile / entity / button / media / picture-entity cards (iOS `EntityCards.swift`). */
object TileLogic {
    /** `vertical: true` or `layout: vertical`. */
    fun vertical(config: JSON): Boolean = config["vertical"].bool == true || config["layout"].string == "vertical"

    /** Features sit next to the header (HA `features_position: inline`), never on a vertical tile. */
    fun inline(config: JSON): Boolean = !vertical(config) && config["features_position"].string == "inline"

    /** The tile's secondary line: `state_content` attributes (joined with " · "), else the default. */
    fun secondary(config: JSON, e: Entity): String {
        val sc = config["state_content"]
        val keys: List<String> = sc.array?.mapNotNull { it.string } ?: sc.string?.let { listOf(it) } ?: emptyList()
        if (keys.isEmpty()) return Format.tileSecondary(e)
        if (e.isUnavailable) return Format.stateText(e)
        return keys.mapNotNull { Format.attributeText(e, it) }.joinToString(" · ")
    }

    /** Whether the secondary line is shown. */
    fun showsSecondary(config: JSON): Boolean = config["hide_state"].bool != true && config["secondary_info"].string != "none"

    /** Whether the icon is shown. */
    fun showsIcon(config: JSON): Boolean = config["icon_type"].string != "none" && config["show_icon"].bool != false

    /** "62 %" while a slider is adjusted. */
    fun percentText(v: Double): String = "${roundedInt(v * 100)} %"

    /** Button card `icon_height` ("40px"), scaled down a bit – SF Symbols fill their box more than MDI icons. Default 26. */
    fun buttonIconSize(config: JSON): Double {
        val s = config["icon_height"].string ?: return 26.0
        val px = s.filter { it.isDigit() || it == '.' }.toDoubleOrNull()
        if (px == null || px <= 0) return 26.0
        return min(px * 0.7, 60.0)
    }

    /** picture-entity `aspect_ratio`: "1:1", "16x9", "16:9", "50%" (height / width) or a plain ratio ("1", "1.78") → width / height. Default 16:9. */
    fun aspectRatio(s: String?): Double {
        if (s == null) return 16.0 / 9
        if (s.endsWith("%")) s.dropLast(1).toDoubleOrNull()?.takeIf { it > 0 }?.let { return 100 / it }
        s.toDoubleOrNull()?.takeIf { it > 0 }?.let { return it }
        val n = s.split(':', 'x').filter { it.isNotEmpty() }.mapNotNull { it.toDoubleOrNull() }
        if (n.size == 2 && n[0] > 0 && n[1] > 0) return n[0] / n[1]
        return 16.0 / 9
    }

    /** Media card subtitle: title · artist · source, else the state. */
    fun mediaSubtitle(e: Entity): String {
        val parts = listOf("media_title", "media_artist", "source").mapNotNull { e.attributes[it].string }
        return if (parts.isEmpty()) Format.stateText(e) else parts.joinToString(" · ")
    }

    /** Media player is "on" (shows play/pause). */
    fun mediaOn(e: Entity): Boolean = e.state !in setOf("off", "unavailable", "unknown", "standby")

    /** Gauge fill 0…1 for `v` in [minV, maxV]. */
    fun gaugeFraction(v: Double, minV: Double, maxV: Double): Double =
        if (maxV <= minV) 0.0 else ((v.coerceIn(minV, maxV) - minV) / (maxV - minV))

    /** Rows of an entities card that show a toggle instead of the state. */
    val rowToggleDomains: Set<String> = setOf("light", "switch", "input_boolean", "fan", "automation")
}

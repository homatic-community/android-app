package com.istvanmakary.homatic.core.format

import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import java.io.InputStream

/**
 * The MDI webfont's name → codepoint table (`mdi-codepoints.json` in the plugin resources, `@mdi/font` codepoints).
 * The app feeds it from its assets via [parse]; the font itself is `materialdesignicons-webfont.ttf`.
 */
class MdiCodepoints(private val codepoints: Map<String, Int>) {
    /** `mdi:name` → its codepoint. Other sets (`hass:`, `phu:`, `hue:`...) by their MDI namesake; unknown names get `help-circle-outline`, like the web. */
    fun codepoint(name: String?): Int {
        val key = name?.let { n -> n.substringAfter(':', n) } ?: ""
        return codepoints[key] ?: codepoints["help-circle-outline"] ?: HELP_CIRCLE_OUTLINE
    }

    /** The glyph text of [codepoint] (a surrogate pair: the MDI range is above the BMP). */
    fun glyph(name: String?): String = String(Character.toChars(codepoint(name)))

    /** Whether the font has an icon of exactly this name (any prefix allowed). */
    fun contains(name: String): Boolean = codepoints.containsKey(name.substringAfter(':', name))

    companion object {
        const val FONT_NAME = "MaterialDesignIcons"
        const val HELP_CIRCLE_OUTLINE = 0xF02D7

        fun parse(codepointsJson: String): MdiCodepoints =
            MdiCodepoints(parseJson(codepointsJson).obj.orEmpty().mapNotNull { (k, v) -> v.int?.let { k to it } }.toMap())

        fun parse(stream: InputStream): MdiCodepoints = parse(stream.bufferedReader().use { it.readText() })
    }
}

package com.istvanmakary.homatic.core.format

import kotlin.math.roundToInt

/** A colour as sRGB components 0…1 (the iOS `Color(red:green:blue:)`); the UI converts it to its own colour type. */
data class Rgba(val r: Double, val g: Double, val b: Double) {
    /** 0xAARRGGBB with full alpha, components rounded like an 8-bit colour. */
    val argb: Int
        get() = (0xFF shl 24) or ((r * 255).roundToInt().coerceIn(0, 255) shl 16) or
            ((g * 255).roundToInt().coerceIn(0, 255) shl 8) or (b * 255).roundToInt().coerceIn(0, 255)

    /** "#RRGGBB". */
    val hex: String get() = "#%06X".format(argb and 0xFFFFFF)

    companion object {
        /** `HAColor.hex`: 0xRRGGBB. */
        fun hex(v: Long) = Rgba(((v shr 16) and 0xFF) / 255.0, ((v shr 8) and 0xFF) / 255.0, (v and 0xFF) / 255.0)
        val BLACK = Rgba(0.0, 0.0, 0.0)
        val WHITE = Rgba(1.0, 1.0, 1.0)
    }
}

/** Home Assistant's palette. */
object HAColor {
    fun hex(v: Long): Rgba = Rgba.hex(v)
    val red = hex(0xF44336); val pink = hex(0xE91E63); val purple = hex(0x926BC7); val blue = hex(0x2196F3)
    val lightBlue = hex(0x03A9F4); val cyan = hex(0x00BCD4); val teal = hex(0x009688); val green = hex(0x4CAF50)
    val amber = hex(0xFFC107); val orange = hex(0xFF9800); val deepOrange = hex(0xFF6F22)
}

/** App look, taken from the icon: deep navy with a cyan → violet glow (constants only; the gradient runs `cyan` → `violet`, leading → trailing). */
object Theme {
    val cyan = Rgba(0.37, 0.85, 1.0)
    val violet = Rgba(0.58, 0.45, 1.0)
    val accent = Rgba(0.45, 0.62, 1.0)

    /** In dp. */
    const val badgeHeight = 40
}

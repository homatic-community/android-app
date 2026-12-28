package com.istvanmakary.homatic.core.moreinfo

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** Colour temperature / colour controls of a light (iOS `LightColorControls`). */
object LightColor {
    val colorModes = setOf("hs", "xy", "rgb", "rgbw", "rgbww")

    private fun modes(e: Entity): Set<String> = e.attributes["supported_color_modes"].array?.mapNotNull { it.string }?.toSet().orEmpty()

    fun supportsTemperature(e: Entity): Boolean = "color_temp" in modes(e)
    fun supportsColor(e: Entity): Boolean = modes(e).any { it in colorModes }

    fun kelvinRange(e: Entity): ClosedFloatingPointRange<Double> {
        val lo = e.attributes["min_color_temp_kelvin"].double ?: 2000.0
        val hi = e.attributes["max_color_temp_kelvin"].double ?: 6500.0
        return if (lo < hi) lo..hi else 2000.0..6500.0
    }

    /** null in colour mode (HA reports no temperature then). */
    fun kelvin(e: Entity): Double? = e.attributes["color_temp_kelvin"].double

    /** `hs_color` = hue 0…360, saturation 0…100; also reported in colour-temperature mode. */
    fun hs(e: Entity): Pair<Double, Double> {
        val a = e.attributes["hs_color"].array?.mapNotNull { it.double }.orEmpty()
        return if (a.size == 2) a[0] to a[1] else 30.0 to 0.0
    }

    /** Dragging the hue of a (near) white light: full saturation, else nothing would visibly change. */
    fun saturationForHue(saturation: Double): Double = if (saturation < 5) 100.0 else saturation

    /** Black-body colour of a temperature (Tanner Helland's fit), 0…255 channels. */
    fun kelvinRgb(kelvin: Double): Triple<Int, Int, Int> {
        val t = kelvin / 100
        val r = if (t <= 66) 255.0 else 329.698727446 * (t - 60).pow(-0.1332047592)
        val g = if (t <= 66) 99.4708025861 * ln(t) - 161.1195681661 else 288.1221695283 * (t - 60).pow(-0.0755148492)
        val b = if (t >= 66) 255.0 else if (t <= 19) 0.0 else 138.5177312231 * ln(t - 10) - 305.0447927307
        fun c(v: Double) = v.coerceIn(0.0, 255.0).roundToInt()
        return Triple(c(r), c(g), c(b))
    }

    /** Hue / saturation at full value → 0…255 channels (the mock's `rgb_color`). */
    fun hsRgb(hue: Double, saturation: Double): Triple<Int, Int, Int> {
        val h = ((hue % 360) + 360) % 360 / 60
        val s = (saturation / 100).coerceIn(0.0, 1.0)
        val i = h.toInt()
        val f = h - i
        val p = 1 - s; val q = 1 - s * f; val u = 1 - s * (1 - f)
        val (r, g, b) = when (i) { 0 -> Triple(1.0, u, p); 1 -> Triple(q, 1.0, p); 2 -> Triple(p, 1.0, u); 3 -> Triple(p, q, 1.0); 4 -> Triple(u, p, 1.0); else -> Triple(1.0, p, q) }
        return Triple((r * 255).roundToInt(), (g * 255).roundToInt(), (b * 255).roundToInt())
    }
}

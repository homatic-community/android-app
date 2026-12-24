package com.istvanmakary.homatic.core.charts

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Where `v` sits in the range, 0...1 (0 for an empty range). */
fun ClosedFloatingPointRange<Double>.fraction(v: Double): Double =
    if (endInclusive > start) min(max((v - start) / (endInclusive - start), 0.0), 1.0) else 0.0

/**
 * 270 degree ring (open at the bottom) for a 0...1 value; drag along it to change. The geometry is in screen
 * coordinates: 0 degrees = right, clockwise, so the ring starts at 135 (bottom left) and ends at 45 (bottom right).
 */
object DialRing {
    const val START = 135.0
    const val SWEEP = 270.0

    /** The ring's line width for a dial of `size`; the ring's radius is `size / 2 - line / 2`. */
    fun lineWidth(size: Double): Double = size * 0.09
    fun radius(size: Double): Double = size / 2 - lineWidth(size) / 2

    /** The sweep of the coloured arc for a value (degrees, from [START]). */
    fun arcSweep(value: Double): Double = SWEEP * min(max(value, 0.0), 1.0)

    /** A drag that starts on the ring (not in the middle / outside, e.g. while scrolling past) grabs it. */
    fun grabbed(startX: Double, startY: Double, cx: Double, cy: Double, size: Double): Boolean =
        abs(hypot(startX - cx, startY - cy) - radius(size)) < lineWidth(size) * 1.6

    /**
     * Touch to 0...1 along the arc. In the gap at the bottom it sticks to the end the finger came from (from near 1 it
     * stays 1, from near 0 it stays 0): never jumps across. Too close to the centre: no value.
     */
    fun value(x: Double, y: Double, cx: Double, cy: Double, previous: Double): Double? {
        if (!(hypot(x - cx, y - cy) > 12)) return null
        var a = Math.toDegrees(atan2(y - cy, x - cx))
        if (a < 0) a += 360
        val rel = (a - START + 360) % 360
        if (rel > SWEEP) return if (previous > 0.5) 1.0 else 0.0
        val v = rel / SWEEP
        // A jump of more than half the ring in one step is the finger crossing the gap: hold the end.
        if (abs(v - previous) > 0.5) return if (previous > 0.5) 1.0 else 0.0
        return v
    }
}

/** light card: brightness ring, tap the middle to toggle. */
object LightDial {
    /** Dimmable: reports a brightness or supports any colour mode besides on/off. */
    fun dimmable(e: Entity): Boolean =
        e.attributes["brightness"] != null ||
            !(e.attributes["supported_color_modes"].array?.mapNotNull { it.string }?.all { it == "onoff" } ?: true)

    /** The ring value 0...1: the local drag value, else the brightness while on (on without brightness = full), else 0. */
    fun brightness(e: Entity, local: Double? = null): Double =
        local ?: if (e.state == "on") (e.attributes["brightness"].double ?: 255.0) / 255 else 0.0

    /** The value held while dragging (never fully off). */
    fun held(v: Double): Double = max(0.01, v)

    /** `brightness_pct` for `light.turn_on`. */
    fun brightnessPct(v: Double): Double = max(1.0, Math.round(v * 100).toDouble())

    /** "43 %" in the middle while on and dimmable. */
    fun percentText(brightness: Double): String = "${Math.round(brightness * 100)} %"
}

/** thermostat / humidifier card: target on the ring (measured value as a dot), minus / plus below. */
class TargetDial(val kind: Kind) {
    enum class Kind { CLIMATE, HUMIDIFIER }

    data class Range(val min: Double, val max: Double, val step: Double) {
        val closed: ClosedFloatingPointRange<Double> get() = min..max
    }

    val unit: String get() = if (kind == Kind.CLIMATE) " °C" else " %"

    fun range(e: Entity): Range = when (kind) {
        Kind.CLIMATE -> Range(
            e.attributes["min_temp"].double ?: 7.0, e.attributes["max_temp"].double ?: 35.0,
            e.attributes["target_temp_step"].double ?: if (e.attributes["temperature_unit"].string == "°F") 1.0 else 0.5,
        )
        Kind.HUMIDIFIER -> Range(e.attributes["min_humidity"].double ?: 0.0, e.attributes["max_humidity"].double ?: 100.0, 1.0)
    }

    fun targetValue(e: Entity): Double? = e.attributes[if (kind == Kind.CLIMATE) "temperature" else "humidity"].double
    fun currentValue(e: Entity): Double? = e.attributes[if (kind == Kind.CLIMATE) "current_temperature" else "current_humidity"].double

    /** Off or unavailable: the ring is empty and not draggable. */
    fun isOff(e: Entity): Boolean = e.state == "off" || e.isUnavailable

    /** The ring value for the shown target (0 while off). */
    fun ringValue(e: Entity, target: Double?): Double {
        if (isOff(e)) return 0.0
        val set = target ?: targetValue(e)
        return set?.let { range(e).closed.fraction(it) } ?: 0.0
    }

    /** The ring's colour: humidifier light blue; climate by action / mode (cooling blue, idle amber, else deep orange). */
    fun accent(e: Entity): Int {
        if (kind == Kind.HUMIDIFIER) return ChartColors.LIGHT_BLUE
        return when (e.attributes["hvac_action"].string ?: e.state) {
            "cooling", "cool" -> ChartColors.BLUE
            "idle" -> ChartColors.AMBER
            else -> ChartColors.DEEP_ORANGE
        }
    }

    /**
     * The small line above the value: the HVAC action / humidifier action / state as text. `stateWord` is the state
     * formatting (`Format.stateWord`) for words not covered here.
     */
    fun actionText(e: Entity, stateWord: (String) -> String): String {
        if (kind == Kind.CLIMATE) e.attributes["hvac_action"].string?.let { return stateWord(it) }
        if (kind == Kind.HUMIDIFIER) e.attributes["action"].string?.let { a ->
            return when (a) {
                "humidifying" -> tr("Humidifying")
                "drying" -> tr("Drying")
                "idle" -> tr("Idle")
                else -> stateWord(a)
            }
        }
        return stateWord(e.state)
    }

    /** Ring value to a snapped target. */
    fun valueAt(ring: Double, r: Range): Double = snap(r.min + ring * (r.max - r.min), r)

    /** Rounded to the step, kept inside the range. */
    fun snap(v: Double, r: Range): Double = min(r.max, max(r.min, roundAway(v / r.step) * r.step))

    /** The new target one step down / up (kept in the range). */
    fun stepDown(set: Double, r: Range): Double = max(r.min, set - r.step)
    fun stepUp(set: Double, r: Range): Double = min(r.max, set + r.step)

    /** One decimal for steps under 1, else whole numbers (locale formatted, no unit). */
    fun format(v: Double, step: Double): String = ApexSpec.fractionText(v, if (step < 1) 1 else 0)

    /** The service call that sets the target. */
    fun service(): Pair<String, String> = if (kind == Kind.CLIMATE) "climate" to "set_temperature" else "humidifier" to "set_humidity"
    fun serviceKey(): String = if (kind == Kind.CLIMATE) "temperature" else "humidity"

    companion object {
        /** The debounce before a target change is sent, and how long the local value is held afterwards (seconds). */
        const val SEND_DELAY = 0.7
        const val HOLD_AFTER_SEND = 3.0
        private fun roundAway(x: Double): Double = if (x < 0) -Math.floor(-x + 0.5) else Math.floor(x + 0.5)
    }
}

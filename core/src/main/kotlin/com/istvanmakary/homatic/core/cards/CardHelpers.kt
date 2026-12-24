package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.displayString
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.swiftDouble
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.core.charts.ChartColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import kotlin.math.max
import kotlin.math.min

/** Tile `features` that can be rendered natively (others are skipped). */
object TileFeatures {
    val supported = setOf("light-brightness", "media-player-volume-slider", "cover-position")

    /**
     * Features of a tile config; mushroom light cards' `show_brightness_control` maps to light-brightness. With an
     * entity: the volume slider is left out while the player is off. `pluginFeature`: whether an installed community
     * plugin renders a `custom:` feature type (SDK 0.2 `featureTypes`).
     */
    fun list(config: JSON, entity: Entity? = null, pluginFeature: (String) -> Boolean = { false }): List<JSON> {
        val list = config["features"].array.orEmpty().filter { f ->
            val t = f["type"].string ?: ""
            t in supported || (t.startsWith("custom:") && pluginFeature(t))
        }.toMutableList()
        if (config["show_brightness_control"].bool == true && config["entity"].string?.startsWith("light.") == true) {
            list.add(jsonOf("type" to "light-brightness"))
        }
        if (config["show_volume_control"].bool == true) list.add(jsonOf("type" to "media-player-volume-slider"))
        if (entity != null && entity.domain == "media_player" && entity.state in setOf("off", "standby", "unavailable", "unknown")) {
            list.removeAll { it["type"].string == "media-player-volume-slider" }
        }
        return list
    }
}

/** A service call a card asks the store to make. */
data class ServiceCall(val domain: String, val service: String, val entityID: String, val data: Map<String, JSON> = emptyMap()) {
    /** "light.turn_on light.l brightness_pct=43" (the mock backend's log line). */
    fun line(): String = listOf("$domain.$service", entityID).plus(data.entries.sortedBy { it.key }.map { "${it.key}=${it.value.displayString}" }).joinToString(" ")
}

/** How a slider feature reads / writes its entity (value 0...1). */
class SliderSpec private constructor(
    private val type: String,
    /** +/- step. */
    val step: Double,
    /** Also sends while dragging (throttled); off for covers so the motor doesn't stop-start. */
    val live: Boolean,
) {
    /** The slider value 0...1 of the entity's state. */
    fun read(e: Entity): Double = when (type) {
        "light-brightness" -> if (e.state == "on") (e.attributes["brightness"].double ?: 255.0) / 255 else 0.0
        "media-player-volume-slider" -> e.attributes["volume_level"].double ?: 0.0
        else -> (e.attributes["current_position"].double ?: 0.0) / 100
    }

    /** The call that sets the entity to `v` (0...1). */
    fun write(e: Entity, v: Double): ServiceCall = when (type) {
        "light-brightness" ->
            if (v < 0.01) ServiceCall("light", "turn_off", e.id)
            else ServiceCall("light", "turn_on", e.id, mapOf("brightness_pct" to json(max(1.0, Math.round(v * 100).toDouble()))))
        "media-player-volume-slider" ->
            ServiceCall("media_player", "volume_set", e.id, mapOf("volume_level" to json(Math.round(v * 100) / 100.0)))
        else -> ServiceCall("cover", "set_cover_position", e.id, mapOf("position" to json(Math.round(v * 100).toDouble())))
    }

    companion object {
        /** Null for an unknown feature type. */
        fun of(feature: JSON): SliderSpec? = when (feature["type"].string) {
            "light-brightness" -> SliderSpec("light-brightness", 0.05, true)
            "media-player-volume-slider" -> SliderSpec("media-player-volume-slider", 0.02, true)
            "cover-position" -> SliderSpec("cover-position", 0.1, false)
            else -> null
        }
    }
}

/**
 * The user's value while adjusting: shown instead of the entity's until HA confirms it (max 4 s after sending).
 * Not thread safe: use from one scope (the UI's).
 */
class SliderModel(private val scope: CoroutineScope) {
    var local: Double? = null
        private set
    var adjusting = false
    var steppers = false
        private set
    private var unsent = false
    private var commitJob: Job? = null
    private var hideJob: Job? = null
    private var liveJob: Job? = null
    private var liveSent: Double? = null

    fun value(current: Double): Double = local ?: current

    fun set(v: Double) {
        local = min(max(v, 0.0), 1.0)
        unsent = true
    }

    /** While dragging: sends the latest value at most every `every` seconds. */
    fun sendLive(every: Double = 0.3, send: (Double) -> Unit) {
        if (liveJob != null) return
        liveJob = scope.launch {
            delay((every * 1000).toLong())
            liveJob = null
            val v = local
            if (!adjusting || v == null || v == liveSent) return@launch
            liveSent = v
            send(v)
        }
    }

    /** Sends after `after` seconds (debounces +/- taps). */
    fun commit(after: Double = 0.0, send: (Double) -> Unit) {
        liveJob?.cancel()
        liveJob = null
        liveSent = null
        commitJob?.cancel()
        commitJob = scope.launch {
            if (after > 0) delay((after * 1000).toLong())
            val v = local ?: return@launch
            unsent = false
            send(v)
            delay(4000)
            if (adjusting || unsent) return@launch
            local = null
        }
    }

    /** HA reported a new value. */
    fun entityChanged() {
        if (!adjusting && !unsent) local = null
    }

    fun showSteppers() {
        steppers = true
        hideJob?.cancel()
        hideJob = scope.launch { delay(3000); steppers = false }
    }

    fun hideSteppers() {
        hideJob?.cancel()
        steppers = false
    }
}

/** calendar card dates. */
object CalendarDates {
    /** "2026-12-08T07:00:00+01:00" (a time, all-day false) or an all-day "2026-12-08" (midnight in `zone`, all-day true). */
    fun parse(s: String, zone: ZoneId = ZoneId.systemDefault()): Pair<Instant, Boolean>? {
        try { return OffsetDateTime.parse(s).toInstant() to false } catch (_: DateTimeParseException) {}
        return try { LocalDate.parse(s).atStartOfDay(zone).toInstant() to true } catch (_: DateTimeParseException) { null }
    }
}

/** A to-do item's due value: unparseable text is shown as is, a date as a day, a timestamp with its time. */
sealed interface TodoDue {
    data class Raw(val text: String) : TodoDue
    data class Day(val start: Instant) : TodoDue
    data class DateTime(val at: Instant) : TodoDue

    companion object {
        fun parse(s: String, zone: ZoneId = ZoneId.systemDefault()): TodoDue {
            val (t, allDay) = CalendarDates.parse(s, zone) ?: return Raw(s)
            return if (allDay) Day(t) else DateTime(t)
        }
    }
}

/** entity-filter: `conditions` (state / numeric_state, all must hold) or legacy `state_filter` (any may match). */
object EntityFilter {
    fun condition(c: JSON, e: Entity): Boolean {
        when (c["condition"].string) {
            "numeric_state" -> {
                val v = e.numericState ?: return false
                c["above"].double?.let { if (v <= it) return false }
                c["below"].double?.let { if (v >= it) return false }
                return true
            }
            else -> {
                fun list(j: JSON?): List<String>? = j?.let { x -> x.array?.map { it.displayString } ?: listOf(x.displayString) }
                list(c["state"])?.let { if (e.state !in it) return false }
                list(c["state_not"])?.let { if (e.state in it) return false }
                return true
            }
        }
    }

    /** `"on"` or `{value, operator, attribute}`. */
    fun legacy(f: JSON, e: Entity): Boolean {
        if (f.obj == null) return e.state == f.displayString
        val actual = f["attribute"].string?.let { a -> e.attributes[a]?.displayString } ?: e.state
        val want = f["value"]?.displayString ?: ""
        val op = f["operator"].string ?: "=="
        val a = swiftDouble(actual)
        val w = swiftDouble(want)
        if (a != null && w != null) {
            return when (op) {
                "<" -> a < w
                "<=" -> a <= w
                ">" -> a > w
                ">=" -> a >= w
                "!=" -> a != w
                else -> a == w
            }
        }
        return when (op) {
            "!=" -> actual != want
            "regex" -> try { Regex(want).containsMatchIn(actual) } catch (_: IllegalArgumentException) { false }
            "in" -> f["value"].array?.map { it.displayString }?.contains(actual) ?: false
            "not in" -> !(f["value"].array?.map { it.displayString }?.contains(actual) ?: false)
            else -> actual == want
        }
    }
}

/** alarm-panel card: labels, colours and icons per mode / state. */
object AlarmPanel {
    fun label(mode: String): String = when (mode) {
        "arm_home" -> tr("Arm home")
        "arm_away" -> tr("Arm away")
        "arm_night" -> tr("Arm night")
        "arm_vacation" -> tr("Arm vacation")
        "arm_custom_bypass" -> tr("Custom bypass")
        else -> humanize(mode)
    }

    /** ARGB; null: the secondary (neutral) colour. */
    fun color(state: String): Int? = when (state) {
        "disarmed" -> ChartColors.GREEN
        "triggered" -> ChartColors.RED
        "arming", "pending", "disarming" -> ChartColors.ORANGE
        "unavailable", "unknown" -> null
        else -> ChartColors.RED
    }

    /** The iOS SF Symbol name (the renderer maps it to its own icon). */
    fun symbol(state: String): String = when (state) {
        "disarmed" -> "lock.open.fill"
        "triggered" -> "light.beacon.max.fill"
        "arming", "pending" -> "clock.fill"
        "armed_home" -> "house.fill"
        "armed_night" -> "moon.fill"
        "armed_vacation" -> "airplane"
        else -> "lock.shield.fill"
    }

    /** "arm_something" to "Arm something" (iOS `Format.humanize`; temporary copy, dedup with `format`). */
    private fun humanize(s: String): String = if (s.isEmpty()) s else s.replace("_", " ").let { it.take(1).uppercase() + it.drop(1) }
}

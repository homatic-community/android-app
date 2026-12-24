package com.istvanmakary.homatic.core.moreinfo

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.displayString
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import kotlin.math.max
import kotlin.math.min

/** The pure decisions of the more-info sheet (iOS `MoreInfoSheet`): what a domain shows and the values its controls send. */
object MoreInfo {
    /** Stateless / momentary entities: nothing to chart. */
    val noStatistics: Set<String> = setOf(
        "button", "input_button", "scene", "script", "event", "image", "camera", "notify", "tts", "stt", "conversation",
    )

    /** Domains with a plain history chart under their controls. */
    val historyDomains: Set<String> = setOf("sensor", "binary_sensor", "input_number", "number")

    /** Attributes the list leaves out (they have controls of their own or say nothing). */
    val hiddenAttributes: Set<String> = setOf(
        "friendly_name", "icon", "entity_picture", "supported_features", "access_token",
        "hvac_modes", "options", "editable", "id", "min", "max", "step", "mode",
    )

    /** What goes under the controls: a thermostat chart, a history chart, only the statistics link, or nothing. */
    enum class HistorySection { CLIMATE, LINE, STATISTICS_ONLY, NONE }

    fun historySection(e: Entity): HistorySection = when {
        e.domain == "climate" || e.domain == "water_heater" || e.domain == "humidifier" -> HistorySection.CLIMATE
        e.domain in historyDomains -> HistorySection.LINE
        e.domain !in noStatistics -> HistorySection.STATISTICS_ONLY
        else -> HistorySection.NONE
    }

    /** Everything but numeric sensors: those have the chart, and HA's logbook skips continuous sensors anyway. */
    fun showsLogbook(e: Entity): Boolean = !(e.domain == "sensor" && (e.numericState != null || e.unit != null))

    /** The attribute list: humanized name and text, sorted by key, hidden ones left out. */
    fun attributeRows(e: Entity): List<Pair<String, String>> =
        e.attributes.keys.sorted().filter { it !in hiddenAttributes }.map { k ->
            Format.humanize(k) to (Format.attributeText(e, k) ?: e.attributes[k]?.displayString.orEmpty())
        }

    /** What reloads the logbook: the state's last change and the connection epoch (iOS `.task(id:)`). */
    fun logbookKey(e: Entity, epoch: Int): String = "${e.lastChanged.epochSecond}|$epoch"

    fun supportedFeatures(e: Entity, default: Int = 0): Int = e.attributes["supported_features"].double?.toInt() ?: default

    /** Cover / valve position, when the entity reports one and can be set (supported_features bit 4). */
    fun positionSupported(e: Entity): Boolean = e.attributes["current_position"].double != null && supportedFeatures(e) and 4 != 0

    /** `update`: install is offered when an update is available and the entity can install (bit 1). */
    fun canInstall(e: Entity): Boolean = e.state == "on" && supportedFeatures(e) and 1 != 0

    /** A string list attribute (`options`, `preset_modes`, ...). */
    fun options(e: Entity, key: String = "options"): List<String> = e.attributes[key].array.orEmpty().mapNotNull { it.string }

    /** A service button: title, MDI icon, service of the entity's domain. */
    data class ServiceItem(val title: String, val icon: String, val service: String)

    private fun start(service: String) = ServiceItem(tr("action.start"), "mdi:play", service)
    private fun pause() = ServiceItem(tr("Pause"), "mdi:pause", "pause")

    /** The button row of a domain; null: the domain has none. */
    fun serviceItems(e: Entity): List<ServiceItem>? = when (e.domain) {
        "valve" -> listOf(
            ServiceItem(tr("cover.open"), "mdi:chevron-up", "open_valve"), ServiceItem(tr("Stop"), "mdi:stop", "stop_valve"),
            ServiceItem(tr("Close"), "mdi:chevron-down", "close_valve"),
        )
        "cover" -> listOf(
            ServiceItem(tr("cover.open"), "mdi:chevron-up", "open_cover"), ServiceItem(tr("Stop"), "mdi:stop", "stop_cover"),
            ServiceItem(tr("Close"), "mdi:chevron-down", "close_cover"),
        )
        "vacuum" -> listOf(start("start"), pause(), ServiceItem(tr("Dock"), "mdi:home", "return_to_base"))
        "lawn_mower" -> listOf(start("start_mowing"), pause(), ServiceItem(tr("Dock"), "mdi:home", "dock"))
        "timer" -> {
            val cancel = ServiceItem(tr("Cancel"), "mdi:close", "cancel")
            when (e.state) {
                "active" -> listOf(pause(), cancel, ServiceItem(tr("Finish"), "mdi:check", "finish"))
                "paused" -> listOf(start("start"), cancel)
                else -> listOf(start("start"))
            }
        }
        "counter" -> listOf(
            ServiceItem(tr("Decrease"), "mdi:minus", "decrement"), ServiceItem(tr("Reset"), "mdi:restart", "reset"),
            ServiceItem(tr("Increase"), "mdi:plus", "increment"),
        )
        else -> null
    }
}

/** Target temperature (or a humidifier's humidity): range, step and the text shown (iOS `TargetStepper`). */
data class TargetSpec(val current: Double, val min: Double, val max: Double, val step: Double, val humidity: Boolean) {
    fun decreased(): Double = max(min, current - step)
    fun increased(): Double = min(max, current + step)

    /** "24,0 °C" / "55 %": one decimal for steps under 1. */
    fun text(value: Double = current, locale: java.util.Locale = java.util.Locale.getDefault()): String =
        String.format(locale, "%.${if (step < 1) 1 else 0}f", value) + if (humidity) " %" else " °C"

    companion object {
        /** `field` is the target attribute and the service field: "temperature" or "humidity". `local`: a value not yet confirmed. */
        fun of(e: Entity, field: String = "temperature", local: Double? = null): TargetSpec? {
            val humidity = field == "humidity"
            val step = if (humidity) 1.0 else e.attributes["target_temp_step"].double ?: 0.5
            val lo = e.attributes[if (humidity) "min_humidity" else "min_temp"].double ?: if (humidity) 0.0 else 5.0
            val hi = e.attributes[if (humidity) "max_humidity" else "max_temp"].double ?: if (humidity) 100.0 else 35.0
            val cur = local ?: e.attributes[field].double ?: return null
            return TargetSpec(cur, lo, hi, step, humidity)
        }
    }
}

/** alarm_control_panel: modes by supported_features, only disarm when armed (iOS `AlarmControls`). */
object AlarmModes {
    private val modes = listOf("arm_home" to 1, "arm_away" to 2, "arm_night" to 4, "arm_vacation" to 32, "arm_custom_bypass" to 16)

    fun armed(state: String): Boolean = state.startsWith("armed") || state in setOf("triggered", "arming", "pending")

    /** The arm modes to offer (none when armed: only disarm). */
    fun available(e: Entity): List<String> {
        if (armed(e.state)) return emptyList()
        val features = MoreInfo.supportedFeatures(e, default = 3)
        return modes.filter { features and it.second != 0 }.map { it.first }
    }

    /** `code_format` of the panel: null (no code), "number" or "text". */
    fun codeFormat(e: Entity): String? = e.attributes["code_format"].string
}

/** input_text / text: the editable value (iOS `TextValueControl`). */
object TextValue {
    fun isPassword(e: Entity): Boolean = e.attributes["mode"].string == "password"
    fun maxLength(e: Entity): Int = e.attributes["max"].double?.toInt() ?: 255

    /** Password mode starts empty and never shows the value. */
    fun initial(e: Entity): String = if (isPassword(e) || e.isUnavailable || e.state == "unknown") "" else e.state
    fun clamp(text: String, e: Entity): String = if (text.length > maxLength(e)) text.take(maxLength(e)) else text
}

/** input_number / number stepper (iOS `NumberControl`). */
data class NumberSpec(val value: Double, val min: Double, val max: Double, val step: Double) {
    fun clamp(v: Double): Double = min(max, max(min, v))

    companion object {
        fun of(e: Entity): NumberSpec {
            val lo = e.attributes["min"].double ?: 0.0
            return NumberSpec(e.numericState ?: lo, lo, e.attributes["max"].double ?: 100.0, e.attributes["step"].double ?: 1.0)
        }
    }
}

/** Fan / cover / valve percentage slider (iOS `PercentSlider`). */
object PercentSlider {
    fun step(raw: Double?): Double = max(raw ?: 1.0, 1.0)
    fun text(v: Double): String = "${v.toInt()} %"
}

/** Light brightness slider 1...100 from the 0...255 attribute (iOS `BrightnessSlider`). */
object Brightness {
    fun percent(e: Entity): Double = Math.round((e.attributes["brightness"].double ?: 0.0) / 255 * 100).toDouble()
}

package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.displayString
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.format.Iso8601
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import kotlinx.serialization.json.JsonObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure logic of the info cards (iOS `InfoCards.swift`): sparkline smoothing, entity-filter conditions, alarm panel
 * labels / tones / icons, statistic periods, iframe aspect, clock text, plant readings, distribution segments.
 */
object InfoCardsLogic {
    // MARK: entity-filter (conditions / legacy filters: [EntityFilter])

    /** Whether one `entities` item passes the card's (or its own) `conditions` / `state_filter`. */
    fun filterPasses(item: JSON, config: JSON, entity: (String) -> Entity): Boolean {
        val id = item.string ?: item["entity"].string ?: return false
        val e = entity(id)
        (item["conditions"] ?: config["conditions"])?.array?.let { conds -> return conds.all { EntityFilter.condition(it, e) } }
        (item["state_filter"] ?: config["state_filter"])?.array?.let { filters -> return filters.any { EntityFilter.legacy(it, e) } }
        return true
    }

    /** The inner card of an entity-filter: `card` (entities by default) over the entities that passed. */
    fun filterWrapped(config: JSON, entities: List<JSON>): JSON {
        val card = LinkedHashMap(config["card"].obj ?: emptyMap())
        if (card["type"] == null) card["type"] = json("entities")
        card["entities"] = json(entities)
        return JsonObject(card)
    }

    // MARK: alarm panel

    // MARK: alarm panel (labels / tones: [AlarmPanel])

    /** MDI icon for an alarm state (iOS uses SF Symbols; HA's own icons are these). */
    fun alarmIcon(state: String): String = when (state) {
        "disarmed" -> "mdi:lock-open"
        "triggered" -> "mdi:bell-ring"
        "arming", "pending" -> "mdi:clock"
        "armed_home" -> "mdi:home"
        "armed_night" -> "mdi:moon-waning-crescent"
        "armed_vacation" -> "mdi:airplane"
        else -> "mdi:shield-lock"
    }

    /** Keypad press on the code field: ⌫ drops the last digit, C clears, digits append (up to 8). */
    fun alarmKey(code: String, key: String): String = when (key) {
        "⌫" -> code.dropLast(1)
        "C" -> ""
        else -> if (code.length < 8) code + key else code
    }

    /** `●●○○`: typed digits filled, at least 4 slots. */
    fun alarmCodeDots(code: String): String = "●".repeat(code.length) + "○".repeat(max(0, 4 - code.length))

    // MARK: statistic

    /** `period.calendar.period`, "day" when there is no period at all, null for fixed / rolling periods. */
    fun calendarPeriod(config: JSON): String? = config["period"]["calendar"]["period"].string ?: if (config["period"] == null) "day" else null

    /** "Average · today": what, then when (calendar periods only). */
    fun statisticPeriodText(config: JSON): String {
        val what = when (config["stat_type"].string ?: "change") {
            "mean" -> tr("Average")
            "min" -> tr("Minimum")
            "max" -> tr("Maximum")
            else -> tr("Change")
        }
        val whenText = when (calendarPeriod(config)) {
            "day" -> tr("today")
            "week" -> tr("this week")
            "month" -> tr("this month")
            "year" -> tr("this year")
            else -> ""
        }
        return if (whenText.isEmpty()) what else "$what · $whenText"
    }

    /** Start / end of the statistic window: fixed period, rolling window (at least 1 h) or calendar period (+ offset), capped at now. */
    fun statisticRange(config: JSON, now: Instant, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): Pair<Instant, Instant> {
        val startOfDay = now.atZone(zone).truncatedTo(ChronoUnit.DAYS).toInstant()
        config["period"]["fixed_period"]?.let { fixed ->
            return (fixed["start"].string?.let(Iso8601::parse) ?: startOfDay) to (fixed["end"].string?.let(Iso8601::parse) ?: now)
        }
        config["period"]["rolling_window"]["duration"]?.let { d ->
            val secs = (d["days"].double ?: 0.0) * 86400 + (d["hours"].double ?: 0.0) * 3600 + (d["minutes"].double ?: 0.0) * 60
            return now.minusMillis((max(secs, 3600.0) * 1000).toLong()) to now
        }
        val offset = (config["period"]["calendar"]["offset"].int ?: 0).toLong()
        val base = now.atZone(zone)
        val (s, e) = when (calendarPeriod(config)) {
            "week" -> {
                val first = WeekFields.of(locale).firstDayOfWeek
                val b = base.plusWeeks(offset).truncatedTo(ChronoUnit.DAYS)
                val s = b.minusDays(((b.dayOfWeek.value - first.value + 7) % 7).toLong())
                s to s.plusWeeks(1)
            }
            "month" -> base.plusMonths(offset).withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS).let { it to it.plusMonths(1) }
            "year" -> base.plusYears(offset).withDayOfYear(1).truncatedTo(ChronoUnit.DAYS).let { it to it.plusYears(1) }
            else -> base.plusDays(offset).truncatedTo(ChronoUnit.DAYS).let { it to it.plusDays(1) }
        }
        return s.toInstant() to minOf(e.toInstant(), now)
    }

    /** Statistics bucket size for a window. */
    fun statisticBucket(start: Instant, end: Instant): String {
        val secs = (end.toEpochMilli() - start.toEpochMilli()) / 1000.0
        return if (secs > 40 * 86400) "month" else if (secs > 2 * 86400) "day" else "hour"
    }

    /** Folds the per-bucket values of one `stat_type`: change sums, mean averages the buckets, min / max pick. */
    fun statisticValue(type: String, vals: List<Double>): Double? = when (type) {
        "mean" -> if (vals.isEmpty()) null else vals.sum() / vals.size
        "min" -> vals.minOrNull()
        "max" -> vals.maxOrNull()
        else -> if (vals.isEmpty()) null else vals.sum()
    }

    /** The statistic shown: one decimal below 100, none above. */
    fun statisticPrecision(value: Double): Int = if (abs(value) < 100) 1 else 0

    // MARK: iframe

    /** `aspect_ratio`: "50%" (height / width), "16:9" / "16x9"; default 2 (width / height). */
    fun iframeRatio(config: JSON): Double {
        val s = config["aspect_ratio"].string ?: return 2.0
        if (s.endsWith("%")) s.dropLast(1).toDoubleOrNull()?.takeIf { it > 0 }?.let { return 100 / it }
        val n = s.split(':', 'x').mapNotNull { it.toDoubleOrNull() }
        return if (n.size == 2 && n[1] > 0) n[0] / n[1] else 2.0
    }

    /** Only http(s) addresses load. */
    fun iframeURL(config: JSON): String? = config["url"].string?.takeIf { it.startsWith("http://") || it.startsWith("https://") }

    /** Only http(s) pages load in the iframe, also after a redirect or a link. */
    fun iframeAllowsScheme(scheme: String?): Boolean = scheme == "http" || scheme == "https"

    /** mTLS: the client certificate goes to HA's own host, no other site (case-insensitive host compare). */
    fun iframeAnswersCertificate(requestHost: String?, haHost: String?): Boolean =
        requestHost != null && haHost != null && requestHost.equals(haHost, ignoreCase = true)

    // MARK: clock

    /** Digit size by `clock_size`. */
    fun clockFontSize(size: String): Int = when (size) { "large" -> 64; "medium" -> 46; else -> 32 }

    fun clockShowsDate(config: JSON): Boolean = config["show_date"].bool == true || (config["clock_size"].string ?: "small") == "large"

    /** The time: 12 h (`time_format: "12"`, am/pm) or 24 h with two-digit hour, minutes, optional seconds; `time_zone` if valid. */
    fun clockText(config: JSON, now: Instant, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        val z = config["time_zone"].string?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: zone
        val seconds = config["show_seconds"].bool == true
        val twelve = config["time_format"].string == "12"
        val pattern = (if (twelve) "h:mm" else "HH:mm") + (if (seconds) ":ss" else "") + (if (twelve) " a" else "")
        return DateTimeFormatter.ofPattern(pattern, locale).format(now.atZone(z))
    }

    /** Weekday, month and day in full ("Tuesday, December 1" / "december 1., kedd"). */
    fun clockDate(config: JSON, now: Instant, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        val z = config["time_zone"].string?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: zone
        val pattern = if (locale.language == "hu") "MMMM d., EEEE" else "EEEE, MMMM d"
        return DateTimeFormatter.ofPattern(pattern, locale).format(now.atZone(z))
    }

    // MARK: plant status

    data class PlantReading(val key: String, val icon: String, val unit: String)

    val plantReadings = listOf(
        PlantReading("moisture", "mdi:water", "%"), PlantReading("temperature", "mdi:thermometer", "°C"),
        PlantReading("conductivity", "mdi:leaf", "µS/cm"), PlantReading("brightness", "mdi:white-balance-sunny", "lx"),
        PlantReading("battery", "mdi:battery-70", "%"),
    )

    /** "42 %": the attribute and its unit (`unit_of_measurement_dict` first). */
    fun plantReadingText(e: Entity, r: PlantReading): String =
        "${e.attributes[r.key]?.displayString ?: "–"} ${e.attributes["unit_of_measurement_dict"][r.key].string ?: r.unit}"

    fun plantHasProblem(e: Entity): Boolean = (e.attributes["problem"].string ?: "").let { it.isNotEmpty() && it != "none" }

    // MARK: distribution

    /** Fractions of the bar's usable width for the given (non-negative) values; zeros and nulls get none. */
    fun distributionFractions(values: List<Double?>): List<Double> {
        val sum = values.sumOf { it ?: 0.0 }
        return values.map { if (sum > 0) (it ?: 0.0) / sum else 0.0 }
    }

    /** Legend items shown: the first 4 while collapsed. */
    fun distributionCollapsible(config: JSON, count: Int): Boolean = config["expand_legend"].bool != true && count > 4

    // MARK: map

    /** Centre and spans (degrees) that frame all pins with 50 % margin, at least a `default_zoom` / 0.02° span. */
    data class MapRegion(val lat: Double, val lon: Double, val latSpan: Double, val lonSpan: Double)

    fun mapRegion(config: JSON, coords: List<Pair<Double, Double>>): MapRegion {
        val lats = coords.map { it.first }
        val lons = coords.map { it.second }
        val minSpan = config["default_zoom"].double?.let { 360 / Math.pow(2.0, it) } ?: 0.02
        return MapRegion((lats.min() + lats.max()) / 2, (lons.min() + lons.max()) / 2,
            max((lats.max() - lats.min()) * 1.5, minSpan), max((lons.max() - lons.min()) * 1.5, minSpan))
    }
}

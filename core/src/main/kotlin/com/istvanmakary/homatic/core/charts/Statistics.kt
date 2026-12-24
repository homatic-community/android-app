package com.istvanmakary.homatic.core.charts

import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.StatPoint
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.CancellationException
import java.time.Instant
import kotlin.math.abs
import kotlin.math.max

/** One bar / point of a statistics series: bucket start and value. */
data class StatsGraphPoint(val series: String, val start: Instant, val value: Double)

/** statistics-graph card: long-term statistics (mean per hour / day) as lines or bars. */
data class StatisticsGraphSpec(
    val title: String?,
    val entities: List<EntityRef>,
    val bars: Boolean,
    val days: Double,
    val period: String,
    val statType: String,
) {
    /** The bar width unit (hour for 5minute / hour, week, month, else day). */
    val barUnit: CalUnit
        get() = when (period) {
            "5minute", "hour" -> CalUnit.HOUR
            "week" -> CalUnit.WEEK_OF_YEAR
            "month" -> CalUnit.MONTH
            else -> CalUnit.DAY
        }

    /** The window the statistics screen opens with. */
    val hours: Double get() = days * 24

    fun start(now: Instant = Clock.now()): Instant = now.plusSec(-days * 86400)

    /** (name, bucket start, value) for every entity row that has the stat type. */
    fun points(r: Map<String, List<StatPoint>>, nameOf: (String) -> String): List<StatsGraphPoint> =
        entities.flatMap { ref ->
            r[ref.id].orEmpty().mapNotNull { p -> p[statType]?.let { StatsGraphPoint(ref.name ?: nameOf(ref.id), p.start, it) } }
        }

    companion object {
        fun parse(config: JSON): StatisticsGraphSpec = StatisticsGraphSpec(
            title = config["title"].string,
            entities = entityList(config["entities"]),
            bars = config["chart_type"].string == "bar",
            days = config["days_to_show"].double ?: 30.0,
            period = config["period"].string ?: "day",
            statType = config["stat_types"].array?.firstOrNull().string ?: "mean",
        )
    }
}

/** The statistics screen's ranges. */
enum class StatsRange(val seconds: Double, val titleKey: String, val maxZoom: Double) {
    DAY(86400.0, "24 hours", 24.0),
    WEEK(7 * 86400.0, "7 days", 28.0),
    MONTH(30 * 86400.0, "30 days", 30.0),
    YEAR(365 * 86400.0, "1 year", 52.0);

    val title: String get() = tr(titleKey)

    /** Long-term statistics period for measurements (day uses raw history instead). */
    val meanPeriod: String get() = when (this) { DAY, WEEK -> "hour"; MONTH -> "day"; YEAR -> "week" }

    /** Bar period for counters (energy etc.): statistics period name, bar unit, section title. */
    data class ChangePeriod(val name: String, val unit: CalUnit, val titleKey: String)

    val changePeriod: ChangePeriod
        get() = when (this) {
            DAY -> ChangePeriod("hour", CalUnit.HOUR, "Hourly change")
            WEEK, MONTH -> ChangePeriod("day", CalUnit.DAY, "Daily change")
            YEAR -> ChangePeriod("month", CalUnit.MONTH, "Monthly change")
        }

    companion object {
        /** The closest range to a card's `hours_to_show` / `days_to_show`. */
        fun ofHours(hours: Double): StatsRange = when {
            hours <= 30 -> DAY
            hours <= 24 * 8 -> WEEK
            hours <= 24 * 40 -> MONTH
            else -> YEAR
        }
    }
}

/** What chart an entity gets on the statistics screen. */
enum class StatsKind {
    MEASUREMENT, COUNTER, CLIMATE, TIMELINE;

    companion object {
        fun of(e: Entity): StatsKind {
            if (e.domain == "climate" || e.domain == "water_heater" || e.domain == "humidifier") return CLIMATE
            when (e.attributes["state_class"].string) {
                "measurement" -> return MEASUREMENT
                "total", "total_increasing" -> return COUNTER
            }
            if (e.domain in setOf("sensor", "number", "input_number") && (e.numericState != null || e.unit != null)) return MEASUREMENT
            return TIMELINE
        }

        /** Sensors with a state_class have long-term statistics in the recorder. */
        fun hasStatistics(e: Entity): Boolean = e.domain == "sensor" && e.attributes["state_class"] != null
    }
}

/** A measurement point; `min` / `max` only come with long-term statistics (the band). */
data class MeasPoint(val date: Instant, val mean: Double, val min: Double?, val max: Double?)

/** Everything one statistics screen period draws (iOS `StatsData`). */
data class StatisticsData(
    val start: Instant,
    val end: Instant,
    /** Raw state history (timelines; measurements on short ranges). */
    val raw: Map<String, List<HistoryRow>> = emptyMap(),
    val meas: Map<String, List<MeasPoint>> = emptyMap(),
    /** Time-weighted (raw) or per-period (statistics) average. */
    val average: Map<String, Double> = emptyMap(),
    val change: Map<String, List<TimedValue>> = emptyMap(),
    val climate: Map<String, ClimateSeries> = emptyMap(),
)

/** The pure parts of the statistics screen: windows, what to fetch, how to shape and summarize it. */
object StatisticsScreen {
    /** The period `offset` whole ranges back from `now`: (start, end). */
    fun window(range: StatsRange, offset: Int, now: Instant = Clock.now()): Pair<Instant, Instant> {
        val end = now.plusSec(-offset * range.seconds)
        return end.plusSec(-range.seconds) to end
    }

    /** Which ids need which request. */
    data class Plan(val ltsMeasurements: List<String>, val rawIDs: List<String>, val counters: List<String>, val climates: List<String>)

    /**
     * Measurements with long-term statistics use them beyond 24 h; everything else needs raw history. Climate history
     * (with attributes) only covers day and week.
     */
    fun plan(range: StatsRange, kinds: Map<String, StatsKind>, hasStats: Map<String, Boolean>, ids: List<String>): Plan {
        fun kind(id: String) = kinds[id] ?: StatsKind.TIMELINE
        val lts = ids.filter { kind(it) == StatsKind.MEASUREMENT && hasStats[it] == true && range != StatsRange.DAY }
        val raw = ids.filter { (kind(it) == StatsKind.MEASUREMENT && it !in lts) || kind(it) == StatsKind.TIMELINE }
        return Plan(lts, raw, ids.filter { kind(it) == StatsKind.COUNTER },
            if (range == StatsRange.DAY || range == StatsRange.WEEK) ids.filter { kind(it) == StatsKind.CLIMATE } else emptyList())
    }

    /** A raw measurement history: smoothed points (no band) and the time-weighted average. */
    fun measurementFromRaw(rows: List<HistoryRow>, start: Instant, end: Instant): Pair<List<MeasPoint>, Double?> {
        val pts = HistoryChart.numericPoints(rows)
        val smooth = HistoryChart.smooth(pts, start, end).map { MeasPoint(it.time, it.value, null, null) }
        return smooth to HistoryChart.timeWeightedMean(pts, start, end)
    }

    /** Long-term statistics: mean points with their min-max band, and the mean of the means. */
    fun measurementFromStats(rows: List<StatPoint>): Pair<List<MeasPoint>, Double?> {
        val pts = rows.mapNotNull { p -> p.mean?.let { MeasPoint(p.start, it, p.min, p.max) } }
        return pts to if (pts.isEmpty()) null else pts.sumOf { it.mean } / pts.size
    }

    /** Counter bars: the `change` of each bucket. */
    fun counterBars(rows: List<StatPoint>): List<TimedValue> = rows.mapNotNull { p -> p.change?.let { TimedValue(p.start, it) } }

    /** A thermostat: its series and the time-weighted average of the measured temperature (without the closing point). */
    fun climate(rows: List<Triple<Instant, String, Map<String, JSON>>>, start: Instant, end: Instant, humidity: Boolean): Pair<ClimateSeries, Double?> {
        val s = ClimateSeries.parse(rows, start, end, humidity)
        return s to HistoryChart.timeWeightedMean(s.measured.dropLast(1), start, end)
    }

    /** Fetches and shapes one period (what `StatisticsScreen.load()` does on iOS). Failed requests leave their part empty. */
    suspend fun load(store: HAStore, ids: List<String>, range: StatsRange, offset: Int, now: Instant = Clock.now()): StatisticsData {
        val (start, end) = window(range, offset, now)
        val entities = ids.associateWith { store.entity(it).value }
        val plan = plan(range, entities.mapValues { StatsKind.of(it.value) }, entities.mapValues { StatsKind.hasStatistics(it.value) }, ids)
        val raw = mutableMapOf<String, List<HistoryRow>>()
        val meas = mutableMapOf<String, List<MeasPoint>>()
        val average = mutableMapOf<String, Double>()
        val change = mutableMapOf<String, List<TimedValue>>()
        val climate = mutableMapOf<String, ClimateSeries>()
        if (plan.rawIDs.isNotEmpty()) attempt { store.history(plan.rawIDs, start, end) }?.let { r ->
            raw.putAll(r)
            for (id in plan.rawIDs) if (StatsKind.of(entities.getValue(id)) == StatsKind.MEASUREMENT) {
                val (pts, avg) = measurementFromRaw(r[id].orEmpty(), start, end)
                meas[id] = pts
                avg?.let { average[id] = it }
            }
        }
        if (plan.ltsMeasurements.isNotEmpty()) attempt {
            store.statistics(plan.ltsMeasurements, start, end, range.meanPeriod, listOf("mean", "min", "max"))
        }?.let { r ->
            for (id in plan.ltsMeasurements) {
                val (pts, avg) = measurementFromStats(r[id].orEmpty())
                meas[id] = pts
                if (pts.isNotEmpty() && avg != null) average[id] = avg
            }
        }
        if (plan.counters.isNotEmpty()) attempt {
            store.statistics(plan.counters, start, end, range.changePeriod.name, listOf("change"))
        }?.let { r -> for (id in plan.counters) change[id] = counterBars(r[id].orEmpty()) }
        for (id in plan.climates) {
            val rows = attempt { store.historyWithAttributes(id, start, end) } ?: continue
            val (s, avg) = climate(rows, start, end, entities.getValue(id).domain == "humidifier")
            climate[id] = s
            avg?.let { average[id] = it }
        }
        return StatisticsData(start, end, raw, meas, average, change, climate)
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? =
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }

    /** Calendar days overlapping the window, clipped to it (the "per day" bars). */
    fun days(start: Instant, end: Instant, cal: ChartCalendar = ChartCalendar()): List<Pair<Instant, Instant>> {
        val out = ArrayList<Pair<Instant, Instant>>()
        var day = cal.startOfDay(start)
        while (day < end) {
            val next = cal.add(CalUnit.DAY, 1, day)
            out.add(maxOf(day, start) to minOf(next, end))
            day = next
        }
        return out
    }

    /** Seconds within a...b the entity's raw history was in an active state (the last state lasts until `dataEnd`). */
    fun activeSeconds(e: Entity, pts: List<HistoryRow>, from: Instant, to: Instant, dataEnd: Instant, style: StateStyle = StateStyle.Basic): Double {
        var total = 0.0
        for ((i, p) in pts.withIndex()) {
            if (!style.isActive(e.snapshot(p.second))) continue
            val s = maxOf(p.first, from)
            val en = minOf(if (i + 1 < pts.size) pts[i + 1].first else dataEnd, to)
            if (en > s) total += secondsBetween(s, en)
        }
        return total
    }

    /** How often the entity switched from inactive to active. */
    fun turnOns(e: Entity, pts: List<HistoryRow>, style: StateStyle = StateStyle.Basic): Int {
        val active = pts.map { style.isActive(e.snapshot(it.second)) }
        return active.zipWithNext().count { (a, b) -> !a && b }
    }

    /** The point closest in time to `d` (first on ties). */
    fun nearest(pts: List<MeasPoint>, d: Instant): MeasPoint? = pts.minWithOrNull(compareBy { abs(secondsBetween(it.date, d)) })

    /** The bar whose bucket contains `d`. */
    fun bucket(bars: List<TimedValue>, d: Instant, unit: CalUnit, cal: ChartCalendar = ChartCalendar()): Double? =
        bars.firstOrNull { cal.isSame(unit, it.time, d) }?.value

    /** The summary tiles' numbers of a measurement: min / max over the band (or means). */
    fun measurementRange(pts: List<MeasPoint>): Pair<Double, Double>? {
        val lo = pts.mapNotNull { it.min ?: it.mean }.minOrNull() ?: return null
        val hi = pts.mapNotNull { it.max ?: it.mean }.maxOrNull() ?: return null
        return lo to hi
    }

    /** Counter summary: total, daily average (null on the day range) and the biggest bar. */
    data class CounterSummary(val total: Double, val dailyAverage: Double?, val peak: TimedValue?)

    fun counterSummary(bars: List<TimedValue>, range: StatsRange): CounterSummary? {
        if (bars.isEmpty()) return null
        val total = bars.sumOf { it.value }
        // `max(by:)` keeps the first of equal maxima.
        val peak = bars.fold(null as TimedValue?) { best, b -> if (best == null || best.value < b.value) b else best }
        return CounterSummary(total, if (range != StatsRange.DAY) total / max(1.0, range.seconds / 86400) else null, peak)
    }

    /** x axis for bars: one label every `count` bars in `format`, centred under the bar when it is every one. */
    data class BucketAxis(val unit: CalUnit, val count: Int, val format: TimeFormat) { val centered: Boolean get() = count == 1 }

    fun bucketAxis(unit: CalUnit, range: StatsRange): BucketAxis = when {
        unit == CalUnit.HOUR -> BucketAxis(unit, 6, TimeFormat.HOUR)
        unit == CalUnit.DAY && range == StatsRange.WEEK -> BucketAxis(unit, 1, TimeFormat.WEEKDAY)
        unit == CalUnit.DAY -> BucketAxis(unit, 7, TimeFormat.MONTH_DAY)
        else -> BucketAxis(unit, 2, TimeFormat.MONTH)
    }

    /** Period title format of a past period (`offset > 0`). */
    fun periodFormat(range: StatsRange): TimeFormat = when (range) {
        StatsRange.DAY -> TimeFormat.MONTH_DAY_HOUR_MINUTE
        StatsRange.WEEK, StatsRange.MONTH -> TimeFormat.MONTH_DAY
        StatsRange.YEAR -> TimeFormat.MONTH
    }

    /** Whether a raw history starts noticeably after the window start (the "History from:" note). */
    fun historyStartsLate(firstPoint: Instant, start: Instant, range: StatsRange): Boolean =
        firstPoint > start.plusSec(range.seconds * 0.05)
}

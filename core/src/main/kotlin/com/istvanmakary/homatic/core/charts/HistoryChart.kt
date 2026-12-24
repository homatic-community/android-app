package com.istvanmakary.homatic.core.charts

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.swiftDouble
import com.istvanmakary.homatic.core.tr
import java.time.Instant
import kotlin.math.max
import kotlin.math.min

/** One raw history row: the state from this time on (what `HAStore.history` returns). */
typealias HistoryRow = Pair<Instant, String>

/** A point in time/value space. */
data class TimedValue(val time: Instant, val value: Double)

/** A point of a named line series (the iOS `HistoryChart.Point`). */
data class SeriesPoint(val series: String, val time: Instant, val value: Double)

/** An `entities:` entry: id plus an optional display name. */
data class EntityRef(val id: String, val name: String?)

/** `entities:` lists come as strings or {entity, name} objects; anything else is skipped. */
fun entityList(j: JSON?): List<EntityRef> = j.array.orEmpty().mapNotNull { e ->
    e.string?.let { return@mapNotNull EntityRef(it, null) }
    e["entity"].string?.let { EntityRef(it, e["name"].string) }
}

/**
 * history-graph data shaping (iOS `HistoryChart`): numeric entities become smoothed lines, the others timeline bars.
 */
object HistoryChart {
    const val LINE_BUCKETS = 150
    const val SPARK_BUCKETS = 60

    /** Entities whose history is mostly numbers (lines rather than a timeline). */
    fun numericIDs(ids: List<String>, data: Map<String, List<HistoryRow>>): List<String> = ids.filter { id ->
        val pts = data[id].orEmpty()
        val numeric = pts.count { swiftDouble(it.second) != null }
        numeric > 0 && numeric * 2 >= pts.size
    }

    /** The ids that get a timeline: not numeric, but with history. */
    fun timelineIDs(ids: List<String>, data: Map<String, List<HistoryRow>>): List<String> {
        val numeric = numericIDs(ids, data)
        return ids.filter { it !in numeric && data[it] != null }
    }

    /** The numeric part of a history: rows whose state parses as a number. */
    fun numericPoints(rows: List<HistoryRow>): List<TimedValue> = rows.mapNotNull { (t, s) -> swiftDouble(s)?.let { TimedValue(t, it) } }

    /**
     * Time-weighted mean per bucket (~150 per chart): sensor noise and 0.1-step quantisation stop looking like stairs.
     * With two or fewer points the raw points are kept and extended to `end`.
     */
    fun smooth(pts: List<TimedValue>, start: Instant, end: Instant, buckets: Int = LINE_BUCKETS): List<TimedValue> {
        if (pts.size <= 2) return pts + (pts.lastOrNull()?.let { listOf(TimedValue(end, it.value)) } ?: emptyList())
        val t0 = max(start.sec, pts[0].time.sec)
        val t1 = end.sec
        if (t1 <= t0) return pts
        val size = (t1 - t0) / buckets
        val out = ArrayList<TimedValue>(buckets + 2)
        var i = 0
        for (b in 0 until buckets) {
            val bs = t0 + b * size
            val be = bs + size
            // Value in force at the bucket start = last point at or before bs.
            while (i + 1 < pts.size && pts[i + 1].time.sec <= bs) i++
            var j = i
            var acc = 0.0
            var covered = 0.0
            while (j < pts.size) {
                val ps = max(pts[j].time.sec, bs)
                val pe = min(if (j + 1 < pts.size) pts[j + 1].time.sec else t1, be)
                if (ps >= be) break
                if (pe > ps) { acc += pts[j].value * (pe - ps); covered += pe - ps }
                j++
            }
            if (covered > 0) out.add(TimedValue(instantOfSec(bs + size / 2), acc / covered))
        }
        val firstRaw = pts.first()
        if (out.isNotEmpty() && firstRaw.time.sec >= t0) out.add(0, TimedValue(firstRaw.time, out.first().value))
        out.add(TimedValue(end, pts.last().value))
        return out
    }

    /** All numeric series of a chart as smoothed line points; `label` names a series. */
    fun linePoints(
        ids: List<String>, data: Map<String, List<HistoryRow>>, start: Instant, end: Instant,
        label: (String) -> String, buckets: Int = LINE_BUCKETS,
    ): List<SeriesPoint> = numericIDs(ids, data).flatMap { id ->
        val name = label(id)
        smooth(numericPoints(data[id].orEmpty()), start, end, buckets).map { SeriesPoint(name, it.time, it.value) }
    }

    /** The window of a "last N hours" chart ending at `now`. */
    fun window(now: Instant, hours: Double): Pair<Instant, Instant> = now.plusSec(-hours * 3600) to now

    /** Time-weighted mean of a stepped series within start…end (null when nothing is covered). */
    fun timeWeightedMean(pts: List<TimedValue>, start: Instant, end: Instant): Double? {
        var acc = 0.0
        var covered = 0.0
        for ((i, p) in pts.withIndex()) {
            val s = maxOf(p.time, start)
            val e = minOf(if (i + 1 < pts.size) pts[i + 1].time else end, end)
            if (e > s) { val d = secondsBetween(s, e); acc += p.value * d; covered += d }
        }
        return if (covered > 0) acc / covered else null
    }
}

/** A coloured stretch of one timeline row. */
data class TimelineSpan(val row: String, val start: Instant, val end: Instant, val color: Int, val state: String)

/** State timeline: one row of coloured spans per entity (iOS `TimelineChart`'s data side). */
object TimelineChart {
    const val ROW_HEIGHT = 28

    /** History points to spans clipped to start…end, coloured by state. */
    fun spans(e: Entity, pts: List<HistoryRow>, start: Instant, end: Instant, style: StateStyle = StateStyle.Basic): List<TimelineSpan> =
        pts.mapIndexedNotNull { i, p ->
            val s = maxOf(p.first, start)
            val en = minOf(if (i + 1 < pts.size) pts[i + 1].first else end, end)
            if (en > s) TimelineSpan(e.id, s, en, color(e, p.second, style), style.stateText(e, p.second)) else null
        }

    /** Active states in the entity's colour, inactive grey; multi-state entities (select, sensor...) get one colour per state. */
    fun color(e: Entity, state: String, style: StateStyle = StateStyle.Basic): Int {
        if (state == "unavailable" || state == "unknown") return ChartColors.withOpacity(ChartColors.GRAY, 0.15)
        if (style.isAlwaysActive(e.domain)) {
            val i = state.codePoints().asLongStream().sum()
            return ChartColors.withOpacity(ChartColors.paletteColor((i % ChartColors.palette.size).toInt()), 0.75)
        }
        val snap = e.snapshot(state)
        return if (style.isActive(snap)) style.domainColor(snap) ?: ChartColors.AMBER else ChartColors.withOpacity(ChartColors.GRAY, 0.45)
    }

    /** The span of `row` containing `d` (the selection detail line). */
    fun spanAt(spans: List<TimelineSpan>, row: String, d: Instant): TimelineSpan? =
        spans.firstOrNull { it.row == row && it.start <= d && d < it.end }
}

/** A thermostat target point; a new `segment` starts after each off / unavailable gap. */
data class TargetPoint(val time: Instant, val value: Double, val segment: Int)

/** A heating / cooling (humidifying / drying) run. */
data class ActiveSpan(val start: Instant, val end: Instant, val cooling: Boolean)

/** Values in force at one time (the selection bubble). */
data class ClimateValues(val measured: Double?, val target: Double?, val active: Boolean)

/**
 * A thermostat's history: measured temperature, target (with gaps while off) and heating / cooling spans.
 * A humidifier is the same with humidity and humidifying / drying.
 */
data class ClimateSeries(
    val measured: List<TimedValue> = emptyList(),
    val target: List<TargetPoint> = emptyList(),
    val active: List<ActiveSpan> = emptyList(),
    val end: Instant = Instant.EPOCH,
    val humidity: Boolean = false,
) {
    val isEmpty: Boolean get() = measured.isEmpty() && target.isEmpty()
    val isCooling: Boolean get() = active.isNotEmpty() && active.all { it.cooling }

    /** The target line and the shading of running spans. */
    val accent: Int get() = if (humidity) ChartColors.LIGHT_BLUE else ChartColors.DEEP_ORANGE

    fun activeColor(cooling: Boolean = isCooling): Int =
        if (humidity) (if (cooling) ChartColors.AMBER else ChartColors.LIGHT_BLUE) else (if (cooling) ChartColors.BLUE else ChartColors.DEEP_ORANGE)

    /** "Heating", "Cooling", "Humidifying", "Drying". */
    val activeWord: String
        get() = if (humidity) (if (isCooling) tr("Drying") else tr("Humidifying")) else (if (isCooling) tr("Cooling") else tr("Heating"))

    /** "Heating 5h 20m" under the chart. */
    fun legendText(duration: String): String = when {
        !humidity && !isCooling -> tr("Heating %@", duration)
        !humidity -> tr("Cooling %@", duration)
        !isCooling -> tr("Humidifying %@", duration)
        else -> tr("Drying %@", duration)
    }

    /** Seconds spent heating / cooling within a...b. */
    fun activeSeconds(from: Instant, to: Instant): Double =
        active.fold(0.0) { acc, x -> acc + max(0.0, secondsBetween(maxOf(x.start, from), minOf(x.end, to))) }

    /** Values in force at `d` (for the selection bubble). */
    fun valuesAt(d: Instant): ClimateValues {
        val m = measured.lastOrNull { it.time <= d }?.value
        var t: Double? = null
        val i = target.indexOfLast { it.time <= d }
        if (i >= 0) {
            // The last point of a segment before the end closes it: off from there on.
            val closing = (i + 1 == target.size || target[i + 1].segment != target[i].segment) && target[i].time < end
            t = if (closing) null else target[i].value
        }
        return ClimateValues(m, t, active.any { it.start <= d && d < it.end })
    }

    companion object {
        private val RUNNING = setOf("heating", "preheating", "cooling", "humidifying", "drying")

        /** `rows`: (time, state, attributes) from `historyWithAttributes`. */
        fun parse(rows: List<Triple<Instant, String, Map<String, JSON>>>, start: Instant, end: Instant, humidity: Boolean = false): ClimateSeries {
            val measured = ArrayList<TimedValue>()
            val target = ArrayList<TargetPoint>()
            val active = ArrayList<ActiveSpan>()
            val (measuredKey, targetKey, actionKey) =
                if (humidity) Triple("current_humidity", "humidity", "action") else Triple("current_temperature", "temperature", "hvac_action")
            var runStart: Instant? = null
            var runCooling = false
            var segment = 0
            var inGap = true
            for ((date, state, attrs) in rows) {
                val d = maxOf(date, start)
                // Only keep changes: thermostats report every few seconds, mostly with the same values.
                attrs[measuredKey].double?.let { v -> if (measured.lastOrNull()?.value != v) measured.add(TimedValue(d, v)) }
                // No target while off (or unavailable): break the stepped line instead of drawing a stale value.
                val tv = if (state == "off" || state == "unavailable") null else attrs[targetKey].double
                if (tv != null) {
                    if (inGap) { segment++; inGap = false; target.add(TargetPoint(d, tv, segment)) }
                    else if (target.lastOrNull()?.value != tv) target.add(TargetPoint(d, tv, segment))
                } else if (!inGap && target.isNotEmpty()) {
                    target.add(TargetPoint(d, target.last().value, segment)); inGap = true
                }
                val action = attrs[actionKey].string ?: ""
                val running = action in RUNNING
                val cooling = action == "cooling" || action == "drying"
                val s = runStart
                if (s != null && (!running || cooling != runCooling)) {
                    active.add(ActiveSpan(s, d, runCooling)); runStart = null
                }
                if (running && runStart == null) { runStart = d; runCooling = cooling }
            }
            runStart?.let { active.add(ActiveSpan(it, end, runCooling)) }
            // Extend both lines to the end so the last value reaches the right edge.
            measured.lastOrNull()?.let { measured.add(TimedValue(end, it.value)) }
            if (!inGap) target.lastOrNull()?.let { target.add(TargetPoint(end, it.value, it.segment)) }
            return ClimateSeries(measured, target, active, end, humidity)
        }
    }
}

/** Zoom on a time axis: `scale` times magnified, the visible window starting at `origin`. Shared by the charts of a screen. */
data class ChartZoom(val scale: Double = 1.0, val origin: Instant? = null) {
    val isZoomed: Boolean get() = scale > 1.01

    /** The visible part of start...end. */
    fun window(start: Instant, end: Instant): Pair<Instant, Instant> {
        val length = secondsBetween(start, end) / scale
        val latest = end.plusSec(-length)
        val s = minOf(maxOf(origin ?: start, start), latest)
        return s to s.plusSec(length)
    }

    /** New scale around the centre of the current window (pinch), limited to 1...`maxScale`. */
    fun rescaled(to: Double, start: Instant, end: Instant, maxScale: Double): ChartZoom {
        val s = min(max(to, 1.0), maxScale)
        val (a, b) = window(start, end)
        val centre = a.plusSec(secondsBetween(a, b) / 2)
        val length = secondsBetween(start, end) / s
        return ChartZoom(s, centre.plusSec(-length / 2))
    }
}

/** One part of a "last N hours" mini chart's value scale (iOS `SparkChart`): the values padded by 12% (at least 0.1). */
data class SparkScale(val lower: Double, val upper: Double) {
    companion object {
        fun of(values: List<Double>): SparkScale {
            val lo = values.minOrNull()
            val hi = values.maxOrNull()
            val pad = max(((hi ?: 1.0) - (lo ?: 0.0)) * 0.12, 0.1)
            return SparkScale((lo ?: 0.0) - pad, (hi ?: 1.0) + pad)
        }
    }
}

/** Mini-graph-card / sensor card sparkline data: `series` = (entity id, ARGB colour). */
object SparkChart {
    fun points(series: List<Pair<String, Int>>, data: Map<String, List<HistoryRow>>, start: Instant, end: Instant): List<SeriesPoint> =
        series.flatMap { (id, _) ->
            HistoryChart.smooth(HistoryChart.numericPoints(data[id].orEmpty()), start, end, HistoryChart.SPARK_BUCKETS)
                .map { SeriesPoint(id, it.time, it.value) }
        }
}

/** custom:mini-graph-card config (colours, what is shown). */
data class MiniGraphSpec(
    val items: List<EntityRef>,
    val colors: List<Int>,
    val hours: Double,
    val showIcon: Boolean,
    val showName: Boolean,
    val showState: Boolean,
    val showGraph: Boolean,
    val fill: Boolean,
    val showLegend: Boolean,
    /** `height` x 0.6 when configured. */
    val graphHeight: Double?,
) {
    /** The colour of item `i`: its own, else the card's `line_color`, else the palette. */
    fun color(i: Int): Int = colors.getOrNull(i) ?: ChartColors.paletteColor(i)

    companion object {
        fun parse(config: JSON): MiniGraphSpec {
            val items = entityList(config["entities"] ?: config["entity"]?.let { com.istvanmakary.homatic.core.json(listOf(it)) })
            val line = config["line_color"].string?.let(ChartColors::cssColor)
            val colors = config["entities"].array.orEmpty().mapIndexed { i, j ->
                j["color"].string?.let(ChartColors::cssColor) ?: line ?: ChartColors.paletteColor(i)
            }
            val show = config["show"]
            return MiniGraphSpec(
                items, colors, config["hours_to_show"].double ?: 24.0,
                show["icon"].bool != false, show["name"].bool != false, show["state"].bool != false,
                show["graph"].string != "false" && show["graph"].bool != false, show["fill"].bool != false, show["legend"].bool != false,
                config["height"].double?.let { it * 0.6 },
            )
        }
    }
}

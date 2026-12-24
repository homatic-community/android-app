package com.istvanmakary.homatic.core.charts

import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import kotlinx.coroutines.CancellationException
import java.text.NumberFormat
import java.time.Instant
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** A calendar-aligned step (`1y`, `1month`, `1w`, `1d`) or a fixed one (`4h`, `30min`). */
data class ApexDuration(val value: Int, val unit: CalUnit) {
    fun add(to: Instant, times: Int = 1, cal: ChartCalendar = ChartCalendar()): Instant = cal.add(unit, value * times, to)

    companion object {
        private val UNITS: List<Pair<String, CalUnit?>> = listOf(
            "months" to CalUnit.MONTH, "month" to CalUnit.MONTH, "min" to CalUnit.MINUTE, "ms" to null,
            "years" to CalUnit.YEAR, "year" to CalUnit.YEAR, "y" to CalUnit.YEAR,
            "weeks" to CalUnit.WEEK_OF_YEAR, "week" to CalUnit.WEEK_OF_YEAR, "w" to CalUnit.WEEK_OF_YEAR,
            "days" to CalUnit.DAY, "day" to CalUnit.DAY, "d" to CalUnit.DAY,
            "hours" to CalUnit.HOUR, "hour" to CalUnit.HOUR, "h" to CalUnit.HOUR,
            "m" to CalUnit.MINUTE, "s" to CalUnit.SECOND,
        )

        /** "1y", "12month", "30min", "day" (= 1d); null for anything else (also 0 and milliseconds). */
        fun parse(s: String?): ApexDuration? {
            val t = s?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            val digits = t.takeWhile { it.isDigit() }
            val n = if (digits.isEmpty()) 1 else digits.toIntOrNull() ?: 1
            val rest = t.drop(digits.length).trim()
            val u = UNITS.firstOrNull { it.first == rest }?.second ?: return null
            return if (n > 0) ApexDuration(n, u) else null
        }
    }
}

/** A series' y ticks: values and how many decimals to print. */
data class AxisTicks(val values: List<Double>, val decimals: Int)

/** A y axis domain with its ticks. */
data class AxisScale(val domain: ClosedFloatingPointRange<Double>, val ticks: AxisTicks)

/** One drawable mark of a panel (iOS `ApexChartsCard.Mark`). */
data class ApexMark(val series: Int, val seriesName: String, val time: Instant, val value: Double, val kind: String, val label: String?)

/** A y axis panel: its axis (null: none configured) and the series (by index) drawn on it. */
data class ApexPanel(val axis: ApexAxis?, val series: List<Int>)

data class ApexSeries(
    val entity: String,
    val name: String?,
    /** ARGB, from a CSS colour (`#ff9800`, `red`); null: palette. */
    val color: Int?,
    /** line / column / area */
    val kind: String,
    val axis: String?,
    val unit: String?,
    val precision: Int?,
    /** mean / min / max / sum / state / change */
    val statType: String,
    /** 5minute / hour / day / week / month */
    val period: String,
    /** avg / min / max / sum / first / last / median / delta / diff */
    val groupFunc: String?,
    val groupBy: ApexDuration?,
    val inLegend: Boolean,
    val inChart: Boolean,
    val dataLabels: Boolean,
    /** Shown among the header states (`show.in_header`, default on). */
    val inHeader: Boolean,
    /** The series has a `statistics:` block. */
    val statSource: Boolean,
)

data class ApexAxis(val id: String?, val min: Double?, val max: Double?, val decimals: Int?, val log: Boolean)

/** A header state: a series' last value, big and in its colour, its name under it. */
data class ApexHeaderState(val series: Int, val value: String, val unit: String?, val name: String, val color: Int)

/**
 * apexcharts-card config, the declarative part: series with `statistics` / `group_by`, `graph_span` + `span`,
 * `type` line / column / area, `yaxis` (+ `yaxis_id`), colors, `stacked`. JS (`data_generator`, `transform`) is ignored.
 * Cards without any `statistics` series keep the history fallback.
 */
class ApexSpec(c: JSON) {
    val title: String? = if (c["header"]["show"].bool == false) null else c["header"]["title"].string

    /** The header's big per-series values (`header.show_states`; on whenever the header is, like the web card here). */
    val showStates: Boolean = c["header"]["show"].bool != false && c["header"]["show_states"].bool != false && c["header"] != null
    val span: ApexDuration = ApexDuration.parse(c["graph_span"].string) ?: ApexDuration(1, CalUnit.DAY)
    val spanEnd: String? = c["span"]["end"].string
    val stacked: Boolean = c["stacked"].bool ?: false

    val axes: List<ApexAxis> = c["yaxis"].array.orEmpty().map {
        ApexAxis(it["id"].string, it["min"].double, it["max"].double, it["decimals"].double?.toInt(),
            it["logarithmic"].bool ?: it["apex_config"]["logarithmic"].bool ?: false)
    }

    val series: List<ApexSeries> = c["series"].array.orEmpty().mapNotNull { s ->
        val e = s["entity"].string ?: return@mapNotNull null
        val st = s["statistics"]
        ApexSeries(
            entity = e, name = s["name"].string, color = s["color"].string?.let(ChartColors::cssColor),
            kind = s["type"].string ?: "line", axis = s["yaxis_id"].string, unit = s["unit"].string,
            precision = s["float_precision"].double?.toInt(),
            statType = st["type"].string ?: "mean", period = st["period"].string ?: "hour",
            groupFunc = s["group_by"]["func"].string, groupBy = ApexDuration.parse(s["group_by"]["duration"].string),
            inLegend = s["show"]["in_legend"].bool ?: true, inChart = s["show"]["in_chart"].bool ?: true,
            dataLabels = s["show"]["datalabels"].bool ?: false, inHeader = s["show"]["in_header"].bool ?: true,
            statSource = st != null,
        )
    }

    val usesStatistics: Boolean get() = series.any { it.groupBy != null || it.statSource }

    /** Series `i`'s colour: its own, else the palette. */
    fun color(i: Int): Int = series[i].color ?: ChartColors.paletteColor(i)

    /** The visible window: `graph_span` back from now, or from the end of the current `span.end` unit (`year`: Dec 31). */
    fun window(now: Instant = Clock.now(), cal: ChartCalendar = ChartCalendar()): Pair<Instant, Instant> {
        var end = now
        val u = when (spanEnd) {
            "minute" -> CalUnit.MINUTE; "hour" -> CalUnit.HOUR; "day" -> CalUnit.DAY; "week", "isoWeek" -> CalUnit.WEEK_OF_YEAR
            "month" -> CalUnit.MONTH; "year" -> CalUnit.YEAR; else -> null
        }
        if (u != null) end = cal.interval(u, now).end
        return span.add(end, -1, cal) to end
    }

    /** Series grouped by y axis, in `yaxis:` order; series without `yaxis_id` go on the first axis. */
    fun panels(): List<ApexPanel> {
        val ids: List<String?> = if (axes.isEmpty()) listOf(null) else axes.map { it.id }
        val out = ids.map { id -> axes.firstOrNull { it.id == id } to ArrayList<Int>() }
        for ((i, s) in series.withIndex()) if (s.inChart) {
            val k = ids.indexOfFirst { it == s.axis }.let { if (it < 0) 0 else it }
            out[k].second.add(i)
        }
        return out.filter { it.second.isNotEmpty() }.map { ApexPanel(it.first, it.second) }
    }

    /** The x unit columns occupy: the group_by step, else the statistics period. */
    fun barUnit(seriesIdx: List<Int>): CalUnit {
        val g = seriesIdx.mapNotNull { series[it].groupBy }.firstOrNull()
        if (g != null && g.value == 1) return g.unit
        return periodUnit(seriesIdx.firstOrNull()?.let { series[it].period })
    }

    /** Header states in order (series that are in the header and the chart), with the entity's name / unit as fallbacks. */
    fun headerStates(data: Map<Int, List<TimedValue>>, nameOf: (String) -> String, unitOf: (String) -> String?): List<ApexHeaderState> =
        series.withIndex().filter { it.value.inHeader && it.value.inChart }.map { (i, s) ->
            ApexHeaderState(i, data[i]?.lastOrNull()?.let { valueText(it.value, s.precision) } ?: "–", s.unit ?: unitOf(s.entity),
                s.name ?: nameOf(s.entity), color(i))
        }

    /** The legend's series (in legend and chart). */
    fun legendSeries(): List<Int> = series.indices.filter { series[it].inLegend && series[it].inChart }

    /** The tapped bucket's values for the shown series: (colour, "Name: 2.4 kWh"). */
    fun bubbleLines(
        shown: List<Int>, data: Map<Int, List<TimedValue>>, at: Instant, unit: CalUnit,
        nameOf: (String) -> String, unitOf: (String) -> String?, cal: ChartCalendar = ChartCalendar(),
    ): List<Pair<Int, String>> = shown.mapNotNull { i ->
        val s = series[i]
        val v = data[i]?.firstOrNull { floor(it.time, unit, cal) == at }?.value ?: return@mapNotNull null
        val u = s.unit ?: unitOf(s.entity)
        color(i) to "${s.name ?: nameOf(s.entity)}: ${valueText(v, s.precision)}${u?.let { " $it" } ?: ""}"
    }

    /** The marks of a panel's shown series (log axes drop values that are not positive). */
    fun marks(shown: List<Int>, data: Map<Int, List<TimedValue>>, log: Boolean, nameOf: (String) -> String): List<ApexMark> =
        shown.flatMap { i ->
            val s = series[i]
            data[i].orEmpty().filter { !log || it.value > 0 }.map {
                ApexMark(i, s.name ?: nameOf(s.entity), it.time, it.value, s.kind,
                    if (s.dataLabels) fractionText(it.value, s.precision ?: if (it.value >= 100) 0 else 1) else null)
            }
        }

    /** The y domain of a linear panel: bars start at 0, free top gets 8% headroom, stacked columns count their sum. */
    fun yDomain(axis: ApexAxis?, marks: List<ApexMark>): ClosedFloatingPointRange<Double> {
        val vals = marks.map { it.value }
        val hasBars = marks.any { it.kind == "column" }
        var lo = axis?.min ?: min(vals.minOrNull() ?: 0.0, if (hasBars) 0.0 else Double.POSITIVE_INFINITY)
        var hi = axis?.max ?: (vals.maxOrNull() ?: 1.0)
        if (stacked && hasBars && axis?.max == null) {
            val sums = marks.filter { it.kind == "column" }.groupBy { it.time }.values.map { g -> g.sumOf { it.value } }
            hi = max(hi, sums.maxOrNull() ?: hi)
        }
        if (axis?.max == null) hi += (hi - lo) * 0.08
        if (lo == hi) { lo -= 1; hi += 1 }
        return lo..hi
    }

    /** A panel's axis scale: log, or a nice linear one (`first` panels get more ticks). */
    fun scale(axis: ApexAxis?, marks: List<ApexMark>, first: Boolean): AxisScale =
        if (axis?.log == true) logAxis(marks.map { it.value }, axis.min, axis.max)
        else niceAxis(yDomain(axis, marks), if (first) 4 else 3, axis?.decimals, axis?.min != null, axis?.max != null)

    companion object {
        /** Group `pts` (time-sorted) into `d`-long buckets; calendar units align to their own start (a year bucket is Jan 1...). */
        fun group(pts: List<TimedValue>, by: ApexDuration, func: String, from: Instant, cal: ChartCalendar = ChartCalendar()): List<TimedValue> {
            if (pts.isEmpty()) return emptyList()
            val aligned = by.unit in setOf(CalUnit.YEAR, CalUnit.MONTH, CalUnit.WEEK_OF_YEAR, CalUnit.DAY, CalUnit.HOUR) && by.value == 1
            var bucketStart = if (aligned) cal.start(by.unit, from) else from
            val out = ArrayList<TimedValue>()
            val cur = ArrayList<Double>()
            var i = 0
            while (i < pts.size && pts[i].time < bucketStart) i++
            while (i < pts.size) {
                val next = by.add(bucketStart, 1, cal)
                cur.clear()
                while (i < pts.size && pts[i].time < next) { cur.add(pts[i].value); i++ }
                reduce(cur, func)?.let { out.add(TimedValue(bucketStart, it)) }
                bucketStart = next
            }
            return out
        }

        /** The x range: from the start of the first unit to the end of the last, so edge columns are whole. */
        fun xDomain(start: Instant, end: Instant, unit: CalUnit, cal: ChartCalendar = ChartCalendar()): ClosedRange<Instant> {
            val lo = cal.start(unit, start)
            val last = cal.interval(unit, end.minusSeconds(1))
            return lo..maxOf(lo, last.end)
        }

        /** A round tick step (1, 2, 2.5, 5 x 10^n) giving about `count` intervals, at least one unit of the last decimal. */
        fun step(span: Double, count: Int, decimals: Int?): Double {
            val raw = span / max(count, 1)
            val mag = 10.0.pow(floor(log10(raw)))
            val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).map { it * mag }.firstOrNull { it >= raw } ?: (10 * mag)
            return decimals?.let { max(step, 10.0.pow(-it.toDouble())) } ?: step
        }

        /** Round y ticks over `d`, never finer than `decimals` allow (no "15 15 15" with decimals: 0). */
        fun ticks(d: ClosedFloatingPointRange<Double>, count: Int, decimals: Int?): AxisTicks {
            val span = d.endInclusive - d.start
            if (!(span > 0) || count <= 0) return AxisTicks(listOf(d.start), decimals ?: 0)
            val step = step(span, count, decimals)
            val first = ceil(d.start / step) * step
            val limit = d.endInclusive + step * 1e-9
            val values = ArrayList<Double>()
            var n = 0
            while (true) {
                val v = first + n * step
                if (v > limit) break
                values.add(roundAway(v / step) * step)
                n++
            }
            var shown = 0
            while (decimals == null && shown < 4 && abs(step * 10.0.pow(shown) - Math.rint(step * 10.0.pow(shown))) > 1e-6) shown++
            return AxisTicks(values, decimals ?: shown)
        }

        /** Swift `rounded()` is half away from zero. */
        private fun roundAway(x: Double): Double = if (x < 0) -Math.floor(-x + 0.5) else Math.floor(x + 0.5)

        /** Log axis: from the decade below the smallest positive value to the decade above the largest; ticks at 10^n. */
        fun logAxis(values: List<Double>, lo: Double?, hi: Double?): AxisScale {
            val pos = values.filter { it > 0 }
            val a = lo?.takeIf { it > 0 } ?: 10.0.pow(floor(log10(pos.minOrNull() ?: 1.0)))
            val b = hi ?: 10.0.pow(ceil(log10(pos.maxOrNull() ?: 10.0) - 1e-9))
            val top = max(b, a * 10)
            val ticks = ArrayList<Double>()
            val e = floor(log10(a))
            val limit = log10(top) + 1e-9
            var n = 0
            while (e + n <= limit) { ticks.add(10.0.pow(e + n)); n++ }
            val shown = ticks.filter { it >= a && it <= top }
            return AxisScale(a..top, AxisTicks(shown, shown.firstOrNull()?.let { if (it < 1) (-roundAway(log10(it))).toInt() else 0 } ?: 0))
        }

        /** Widen a free bound to the next round tick so every panel gets at least two labelled lines. */
        fun niceAxis(d: ClosedFloatingPointRange<Double>, count: Int, decimals: Int?, fixedMin: Boolean, fixedMax: Boolean): AxisScale {
            val t = ticks(d, count, decimals)
            if ((fixedMin && fixedMax) || !(d.endInclusive > d.start)) return AxisScale(d, t)
            val step = step(d.endInclusive - d.start, count, decimals)
            val lo = if (fixedMin) d.start else floor(d.start / step) * step
            val hi = if (fixedMax) d.endInclusive else ceil(d.endInclusive / step) * step
            val nd = lo..max(hi, lo + step)
            return AxisScale(nd, ticks(nd, count, decimals))
        }

        fun reduce(v: List<Double>, f: String): Double? {
            val first = v.firstOrNull() ?: return null
            val last = v.last()
            return when (f) {
                "min" -> v.min()
                "max" -> v.max()
                "sum" -> v.sum()
                "first" -> first
                "last" -> last
                "delta" -> v.max() - v.min()
                "diff" -> last - first
                "median" -> {
                    val s = v.sorted()
                    val m = s.size / 2
                    if (s.size % 2 == 0) (s[m - 1] + s[m]) / 2 else s[m]
                }
                else -> v.sum() / v.size
            }
        }

        /** Header / bubble value: `precision` decimals, else 0 from 100 up and 2 below. */
        fun valueText(v: Double, precision: Int?): String = fractionText(v, precision ?: if (abs(v) >= 100) 0 else 2)

        /** The statistics unit columns are bucketed by for a `period`. */
        fun periodUnit(period: String?): CalUnit = when (period ?: "hour") {
            "day" -> CalUnit.DAY
            "week" -> CalUnit.WEEK_OF_YEAR
            "month" -> CalUnit.MONTH
            else -> CalUnit.HOUR
        }

        /** The start of the `unit` bucket containing `d`. */
        fun floor(d: Instant, unit: CalUnit, cal: ChartCalendar = ChartCalendar()): Instant = cal.start(unit, d)

        /** Whether a column's label sits inside the bar (long label, bar over 40% of the axis). */
        fun labelInside(label: String?, frac: Double): Boolean = (label?.length ?: 0) > 3 && frac > 0.4

        /** Where `v` falls on an axis, 0...1 (log axes by decade). */
        fun fraction(v: Double, domain: ClosedFloatingPointRange<Double>, log: Boolean): Double =
            if (log) ln(v / domain.start) / ln(domain.endInclusive / domain.start)
            else (v - domain.start) / (domain.endInclusive - domain.start)

        /** The x label format of a bucket unit. */
        fun xFormat(u: CalUnit): TimeFormat = when (u) {
            CalUnit.YEAR -> TimeFormat.YEAR
            CalUnit.MONTH -> TimeFormat.MONTH
            CalUnit.WEEK_OF_YEAR, CalUnit.DAY -> TimeFormat.MONTH_DAY
            else -> TimeFormat.HOUR
        }

        /** A locale-formatted number with exactly `digits` fraction digits (Swift `.number.precision(.fractionLength(n))`). */
        fun fractionText(v: Double, digits: Int, locale: Locale = Locale.getDefault()): String {
            val f = NumberFormat.getNumberInstance(locale)
            f.minimumFractionDigits = digits
            f.maximumFractionDigits = digits
            // CLDR "minimum grouping digits 2" (Hungarian, Spanish, Polish...): 1000 stays "1000", 10000 is "10 000".
            if (locale.language in MIN2_GROUPING && abs(v) < 10_000) f.isGroupingUsed = false
            return f.format(v)
        }

        private val MIN2_GROUPING = setOf("hu", "es", "pl", "pt", "bg", "hr", "lv", "sk", "et", "ru", "uk")

        /**
         * Fetches the statistics of every series (one request per period / type pair) and shapes them: sorted by time,
         * then grouped when the series has a `group_by`. Series whose request fails are left out.
         */
        suspend fun load(store: HAStore, spec: ApexSpec, now: Instant = Clock.now(), cal: ChartCalendar = ChartCalendar()): Map<Int, List<TimedValue>> {
            val (start, end) = spec.window(now, cal)
            val fetchStart = cal.start(spec.series.firstOrNull()?.groupBy?.unit ?: periodUnit(spec.series.firstOrNull()?.period), start)
            val groups = spec.series.indices.groupBy { "${spec.series[it].period}|${spec.series[it].statType}" }
            val out = mutableMapOf<Int, List<TimedValue>>()
            for ((_, idx) in groups) {
                val s0 = spec.series[idx[0]]
                val type = s0.statType
                val r = try {
                    store.statistics(idx.map { spec.series[it].entity }.distinct(), fetchStart, end, s0.period, listOf(type))
                } catch (e: CancellationException) { throw e } catch (e: Exception) { continue }
                for (i in idx) {
                    val s = spec.series[i]
                    val pts = r[s.entity].orEmpty().mapNotNull { p -> p[type]?.let { TimedValue(p.start, it) } }.sortedBy { it.time }
                    out[i] = s.groupBy?.let { group(pts, it, s.groupFunc ?: "avg", fetchStart, cal) } ?: pts
                }
            }
            return out
        }
    }
}

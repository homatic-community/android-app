package com.istvanmakary.homatic.core.charts

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.support.ParityVectors
import com.istvanmakary.homatic.core.support.ParityVectors.Case
import kotlinx.serialization.json.JsonNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import java.time.Instant

/**
 * Runs `fixtures/parity/{charts,apexcharts,energy,thermostat}.json` (the shared iOS / Android vectors; each file's
 * `$comment` documents its `fn`s). The Swift twin is `HANativeTests/ParityChartsTests.swift`.
 */
class ParityChartsTest {
    @TestFactory fun charts(): List<DynamicTest> = area("charts", ::chartsFn)
    @TestFactory fun apexcharts(): List<DynamicTest> = area("apexcharts", ::apexFn)
    @TestFactory fun energy(): List<DynamicTest> = area("energy", ::energyFn)
    @TestFactory fun thermostat(): List<DynamicTest> = area("thermostat", ::thermostatFn)

    private fun area(name: String, f: (Case) -> JSON): List<DynamicTest> {
        val cases = ParityVectors.load(name).cases
        assertTrue(cases.isNotEmpty(), "no cases in $name.json")
        return cases.map { c ->
            dynamicTest("$name: ${c.name}") {
                val actual = c.run { f(c) }
                assertTrue(ParityVectors.equal(actual, c.expected, c.tolerance), "${c.fn} [${c.name}]\n expected ${c.expected}\n   actual $actual")
            }
        }
    }

    // ------------------------------------------------------------------------------------------ charts

    private fun t0(c: Case): Instant = Instant.parse(c.context["t0"].string ?: "2026-12-01T00:00:00Z")
    private fun at(c: Case, h: JSON?): Instant = t0(c).plusSec((h.double ?: 0.0) * 3600)
    private fun hours(c: Case, t: Instant): Double = secondsBetween(t0(c), t) / 3600
    private fun rowsOf(c: Case, j: JSON?): List<HistoryRow> = j.array.orEmpty().map { at(c, it[0]) to (it[1].string ?: "") }
    private fun pointsOf(c: Case, j: JSON?): List<TimedValue> = j.array.orEmpty().map { TimedValue(at(c, it[0]), it[1].double ?: 0.0) }

    private fun chartsFn(c: Case): JSON {
        val i = c.input
        return when (c.fn) {
            "numericIDs" -> {
                val data = i["data"].obj.orEmpty().mapValues { rowsOf(c, it.value) }
                json(HistoryChart.numericIDs(i["ids"].array.orEmpty().mapNotNull { it.string }, data))
            }
            "smooth" -> json(HistoryChart.smooth(pointsOf(c, i["points"]), at(c, i["start"]), at(c, i["end"]), i["buckets"].int ?: HistoryChart.LINE_BUCKETS)
                .map { listOf(hours(c, it.time), it.value) })
            "chartTimeFormat" -> json(when (ChartTime.axisFormat((i["spanHours"].double ?: 0.0) * 3600)) {
                TimeFormat.HOUR_MINUTE -> "hourMinute"; TimeFormat.WEEKDAY -> "weekday"; TimeFormat.MONTH_DAY -> "monthDay"; else -> "month"
            })
            "timelineSpans" -> {
                val e = c.entities.getValue(i["entity"].string!!)
                json(TimelineChart.spans(e, rowsOf(c, i["points"]), at(c, i["start"]), at(c, i["end"]))
                    .map { listOf(it.row, hours(c, it.start), hours(c, it.end), it.state) })
            }
            "timelineColor" -> {
                val color = TimelineChart.color(c.entities.getValue(i["entity"].string!!), i["state"].string!!)
                json(when {
                    color == ChartColors.withOpacity(ChartColors.GRAY, 0.15) -> "unavailable"
                    color == ChartColors.withOpacity(ChartColors.GRAY, 0.45) -> "inactive"
                    color == ChartColors.AMBER -> "active"
                    else -> "palette:" + ChartColors.palette.indexOfFirst { ChartColors.withOpacity(it, 0.75) == color }
                })
            }
            "climate" -> climate(c)
            "chartZoom" -> {
                val z = ChartZoom(i["scale"].double ?: 1.0, i["origin"]?.let { at(c, it) })
                val (a, b) = z.window(at(c, i["start"]), at(c, i["end"]))
                json(mapOf("window" to listOf(hours(c, a), hours(c, b)), "isZoomed" to z.isZoomed))
            }
            "entityList" -> json(entityList(i["config"]).map { listOf(it.id, it.name) })
            "cssColor" -> ChartColors.cssColor(i["s"].string!!)?.let { json("#%06X".format(it and 0xFFFFFF)) } ?: JsonNull
            "statsRange" -> {
                val r = StatsRange.ofHours(i["hours"].double ?: 0.0)
                json(mapOf("range" to r.name.lowercase(), "seconds" to r.seconds, "meanPeriod" to r.meanPeriod,
                    "changePeriod" to r.changePeriod.name, "maxZoom" to r.maxZoom))
            }
            else -> error("unknown fn ${c.fn}")
        }
    }

    private fun climate(c: Case): JSON {
        val i = c.input
        val rows = i["rows"].array.orEmpty().map { Triple(at(c, it[0]), it[1].string ?: "", it[2].obj.orEmpty()) }
        val start = at(c, i["start"])
        val s = ClimateSeries.parse(rows, start, at(c, i["end"]), i["humidity"].bool == true)
        val out = mutableMapOf<String, Any?>(
            "measured" to s.measured.map { listOf(hours(c, it.time), it.value) },
            "target" to s.target.map { listOf(hours(c, it.time), it.value, it.segment) },
            "active" to s.active.map { listOf(hours(c, it.start), hours(c, it.end), it.cooling) },
            "isCooling" to s.isCooling, "isEmpty" to s.isEmpty,
        )
        i["probes"]?.let { p -> out["values"] = p.array.orEmpty().map { s.valuesAt(at(c, it)) }.map { mapOf("measured" to it.measured, "target" to it.target, "active" to it.active) } }
        i["seconds"]?.let { p -> out["seconds"] = p.array.orEmpty().map { s.activeSeconds(at(c, it[0]), at(c, it[1])) } }
        return json(out)
    }

    // ------------------------------------------------------------------------------------------ apexcharts

    private fun unitName(u: CalUnit) = when (u) {
        CalUnit.YEAR -> "year"; CalUnit.MONTH -> "month"; CalUnit.WEEK_OF_YEAR -> "week"; CalUnit.DAY -> "day"
        CalUnit.HOUR -> "hour"; CalUnit.MINUTE -> "minute"; CalUnit.SECOND -> "second"
    }

    private fun unitOf(s: String): CalUnit = CalUnit.entries.first { unitName(it) == s }
    private fun durationJson(d: ApexDuration?): JSON = d?.let { json(mapOf("value" to it.value, "unit" to unitName(it.unit))) } ?: JsonNull
    private fun iso(t: Instant) = t.toString()

    private fun apexFn(c: Case): JSON {
        val i = c.input
        val cal = ChartCalendar()
        return when (c.fn) {
            "duration" -> durationJson(ApexDuration.parse(i["s"].string))
            "spec" -> {
                val s = ApexSpec(i["config"]!!)
                val all = mapOf(
                    "usesStatistics" to s.usesStatistics, "title" to s.title, "showStates" to s.showStates, "stacked" to s.stacked,
                    "spanEnd" to s.spanEnd, "span" to durationJson(s.span),
                    "axes" to s.axes.map { mapOf("id" to it.id, "min" to it.min, "max" to it.max, "decimals" to it.decimals, "log" to it.log) },
                    "series" to s.series.map {
                        mapOf("entity" to it.entity, "kind" to it.kind, "axis" to it.axis, "unit" to it.unit, "precision" to it.precision,
                            "color" to it.color?.let { c -> "#%06X".format(c and 0xFFFFFF) }, "statType" to it.statType, "period" to it.period,
                            "groupFunc" to it.groupFunc, "groupBy" to durationJson(it.groupBy), "inLegend" to it.inLegend, "inChart" to it.inChart,
                            "dataLabels" to it.dataLabels, "inHeader" to it.inHeader, "statSource" to it.statSource)
                    },
                )
                val fields = i["fields"].array?.mapNotNull { it.string }
                json(if (fields == null) all else all.filterKeys { it in fields })
            }
            "window" -> {
                val (a, b) = ApexSpec(i["config"]!!).window(Instant.parse(i["now"].string!!), cal)
                json(listOf(iso(a), iso(b)))
            }
            "group" -> json(ApexSpec.group(i["points"].array.orEmpty().map { TimedValue(Instant.parse(it[0].string!!), it[1].double!!) },
                ApexDuration.parse(i["by"].string)!!, i["func"].string!!, Instant.parse(i["from"].string!!), cal).map { listOf(iso(it.time), it.value) })
            "reduce" -> ApexSpec.reduce(i["values"].array.orEmpty().map { it.double!! }, i["func"].string!!)?.let { json(it) } ?: JsonNull
            "ticks" -> ticksJson(ApexSpec.ticks(i["lo"].double!!..i["hi"].double!!, i["count"].int!!, i["decimals"].int))
            "niceAxis" -> scaleJson(ApexSpec.niceAxis(i["lo"].double!!..i["hi"].double!!, i["count"].int!!, i["decimals"].int,
                i["fixedMin"].bool == true, i["fixedMax"].bool == true))
            "logAxis" -> scaleJson(ApexSpec.logAxis(i["values"].array.orEmpty().map { it.double!! }, i["min"].double, i["max"].double))
            "xDomain" -> {
                val d = ApexSpec.xDomain(Instant.parse(i["start"].string!!), Instant.parse(i["end"].string!!), unitOf(i["unit"].string!!), cal)
                json(listOf(iso(d.start), iso(d.endInclusive)))
            }
            "periodUnit" -> json(unitName(ApexSpec.periodUnit(i["period"].string)))
            else -> error("unknown fn ${c.fn}")
        }
    }

    private fun ticksJson(t: AxisTicks): JSON = json(mapOf("values" to t.values, "decimals" to t.decimals))
    private fun scaleJson(s: AxisScale): JSON = json(mapOf("domain" to listOf(s.domain.start, s.domain.endInclusive), "values" to s.ticks.values, "decimals" to s.ticks.decimals))

    // ------------------------------------------------------------------------------------------ energy

    private fun energyFn(c: Case): JSON {
        val i = c.input
        return when (c.fn) {
            "range" -> {
                val unit = EnergyRange.Unit.entries.first { it.raw == i["unit"].string }
                var r = EnergyRange(unit, Instant.parse(i["anchor"].string!!))
                i["step"].int?.let { r = r.step(it) }
                val iv = r.interval()
                json(mapOf("bucket" to r.bucket, "bucketUnit" to unitName(r.bucketUnit), "start" to iso(iv.start), "end" to iso(iv.end), "isCurrent" to r.isCurrent()))
            }
            "model" -> {
                fun ids(k: String) = i[k].array.orEmpty().mapNotNull { it.string }
                val m = EnergyModel()
                m.gridFrom = ids("gridFrom"); m.gridTo = ids("gridTo"); m.solar = ids("solar"); m.batteryOut = ids("batteryOut"); m.batteryIn = ids("batteryIn")
                m.changes = i["changes"].obj.orEmpty().mapValues { (_, byDate) -> byDate.obj.orEmpty().entries.associate { Instant.parse(it.key) to (it.value.double ?: 0.0) } }
                val out = mutableMapOf<String, Any?>("fromGrid" to m.fromGrid, "toGrid" to m.toGrid, "solarTotal" to m.solarTotal,
                    "batteryOutTotal" to m.batteryOutTotal, "batteryInTotal" to m.batteryInTotal, "consumption" to m.consumption)
                i["at"]?.let { a -> out["at"] = a.array.orEmpty().map { q -> m.at(q["ids"].array.orEmpty().mapNotNull { it.string }, Instant.parse(q["date"].string!!)) } }
                json(out)
            }
            else -> error("unknown fn ${c.fn}")
        }
    }

    // ------------------------------------------------------------------------------------------ thermostat

    private fun thermostatFn(c: Case): JSON {
        val i = c.input
        return when (c.fn) {
            "dialValue" -> DialRing.value(i["x"].double!!, i["y"].double!!, i["cx"].double!!, i["cy"].double!!, i["previous"].double!!)?.let { json(it) } ?: JsonNull
            "fraction" -> json((i["lo"].double!!..i["hi"].double!!).fraction(i["v"].double!!))
            else -> error("unknown fn ${c.fn}")
        }
    }
}

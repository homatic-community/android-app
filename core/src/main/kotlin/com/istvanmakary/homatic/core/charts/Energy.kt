package com.istvanmakary.homatic.core.charts

import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.StatPoint
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.max
import kotlin.math.min

/** "2.45 kWh" (two decimals under 10, else one; the energy cards' value text). */
fun kWhText(v: Double, unit: String = "kWh"): String = "${ApexSpec.fractionText(v, if (abs(v) < 10) 2 else 1)} $unit"

/** The period the energy cards show; `energy-date-selection` moves it (shared per dashboard). */
data class EnergyRange(val unit: Unit = Unit.DAY, val anchor: Instant = Clock.now()) {
    enum class Unit(val raw: String, val component: CalUnit, val labelKey: String) {
        DAY("day", CalUnit.DAY, "Day"), WEEK("week", CalUnit.WEEK_OF_YEAR, "Week"),
        MONTH("month", CalUnit.MONTH, "Month"), YEAR("year", CalUnit.YEAR, "Year");

        val label: String get() = tr(labelKey)
    }

    fun interval(cal: ChartCalendar = ChartCalendar()): TimeInterval = cal.interval(unit.component, anchor)

    /** Statistics period of one bar. */
    val bucket: String get() = if (unit == Unit.DAY) "hour" else if (unit == Unit.YEAR) "month" else "day"
    val bucketUnit: CalUnit get() = if (unit == Unit.DAY) CalUnit.HOUR else if (unit == Unit.YEAR) CalUnit.MONTH else CalUnit.DAY

    fun isCurrent(now: Instant = Clock.now(), cal: ChartCalendar = ChartCalendar()): Boolean = now in interval(cal)

    /** Changes with the unit and the period (what re-triggers a load). */
    fun key(cal: ChartCalendar = ChartCalendar()): String = "${unit.raw}|${interval(cal).start.epochSecond}"

    /** The range `n` units further (negative: back). */
    fun step(n: Int, cal: ChartCalendar = ChartCalendar()): EnergyRange = copy(anchor = cal.add(unit.component, n, anchor))

    /** "Today", "December 12, Fri", "Dec 7 - Dec 13", "December 2026", "2026". */
    fun title(now: Instant = Clock.now(), cal: ChartCalendar = ChartCalendar()): String {
        val i = interval(cal)
        val loc = cal.locale
        fun fmt(pattern: String, t: Instant) = DateTimeFormatter.ofPattern(pattern, loc).format(t.atZone(cal.zone))
        return when (unit) {
            Unit.DAY -> if (cal.isSameDay(i.start, now)) tr("Today") else fmt("MMMM d, EEE", i.start)
            Unit.WEEK -> "${fmt("MMM d", i.start)} – ${fmt("MMM d", i.end.minusSeconds(1))}"
            Unit.MONTH -> fmt("yyyy MMMM", i.start)
            Unit.YEAR -> fmt("yyyy", i.start)
        }
    }

    /** The statistics screen's window for a tap on a card: at least a day, up to now. */
    fun statisticsHours(now: Instant = Clock.now(), cal: ChartCalendar = ChartCalendar()): Double {
        val i = interval(cal)
        return max(24.0, secondsBetween(i.start, minOf(i.end, now)) / 3600)
    }
}

/** A device from the Energy settings. */
data class EnergyDevice(val id: String, val name: String)

/** The Energy settings' statistic ids by role (`energy/get_prefs`). */
data class EnergyPrefs(
    val gridFrom: List<String> = emptyList(),
    val gridTo: List<String> = emptyList(),
    val solar: List<String> = emptyList(),
    val batteryOut: List<String> = emptyList(),
    val batteryIn: List<String> = emptyList(),
    val gas: List<String> = emptyList(),
    val water: List<String> = emptyList(),
    val devices: List<EnergyDevice> = emptyList(),
) {
    val allIds: List<String> get() = gridFrom + gridTo + solar + batteryOut + batteryIn + gas + water + devices.map { it.id }

    companion object {
        /** `nameOf` names a device without a `name` (its entity's name). Understands the old flow_from / flow_to and the flat grid formats. */
        fun parse(prefs: JSON, nameOf: (String) -> String = { it }): EnergyPrefs {
            val gridFrom = ArrayList<String>(); val gridTo = ArrayList<String>(); val solar = ArrayList<String>()
            val batteryOut = ArrayList<String>(); val batteryIn = ArrayList<String>(); val gas = ArrayList<String>(); val water = ArrayList<String>()
            for (s in prefs["energy_sources"].array.orEmpty()) {
                val from = s["stat_energy_from"].string
                val to = s["stat_energy_to"].string
                when (s["type"].string) {
                    "grid" -> {
                        gridFrom += listOfNotNull(from) + s["flow_from"].array.orEmpty().mapNotNull { it["stat_energy_from"].string }
                        gridTo += listOfNotNull(to) + s["flow_to"].array.orEmpty().mapNotNull { it["stat_energy_to"].string }
                    }
                    "solar" -> solar += listOfNotNull(from)
                    "battery" -> { batteryOut += listOfNotNull(from); batteryIn += listOfNotNull(to) }
                    "gas" -> gas += listOfNotNull(from)
                    "water" -> water += listOfNotNull(from)
                }
            }
            val devices = prefs["device_consumption"].array.orEmpty().mapNotNull { d ->
                d["stat_consumption"].string?.let { EnergyDevice(it, d["name"].string ?: nameOf(it)) }
            }
            return EnergyPrefs(gridFrom, gridTo, solar, batteryOut, batteryIn, gas, water, devices)
        }
    }
}

/** The Energy settings' statistics and their per-bar `change` over the selected period (iOS `EnergyModel`). */
class EnergyModel(prefs: EnergyPrefs = EnergyPrefs()) {
    var gridFrom: List<String> = prefs.gridFrom
    var gridTo: List<String> = prefs.gridTo
    var solar: List<String> = prefs.solar
    var batteryOut: List<String> = prefs.batteryOut
    var batteryIn: List<String> = prefs.batteryIn
    var gas: List<String> = prefs.gas
    var water: List<String> = prefs.water
    var devices: List<EnergyDevice> = prefs.devices

    /** Statistic id to bar start to change. */
    var changes: Map<String, Map<Instant, Double>> = emptyMap()
    var buckets: List<Instant> = emptyList()
    var loaded = false
    var noPrefs = false

    fun apply(prefs: EnergyPrefs) {
        gridFrom = prefs.gridFrom; gridTo = prefs.gridTo; solar = prefs.solar; batteryOut = prefs.batteryOut
        batteryIn = prefs.batteryIn; gas = prefs.gas; water = prefs.water; devices = prefs.devices
        noPrefs = prefs.allIds.isEmpty()
    }

    /** The statistics rows as per-bar changes (equal bar starts add up). */
    fun applyStatistics(r: Map<String, List<StatPoint>>) {
        changes = r.mapValues { (_, pts) ->
            val m = LinkedHashMap<Instant, Double>()
            for (p in pts) p.change?.let { m[p.start] = (m[p.start] ?: 0.0) + it }
            m
        }
    }

    /** The bar starts of the range up to `now`. */
    fun bucketStarts(range: EnergyRange, now: Instant = Clock.now(), cal: ChartCalendar = ChartCalendar()): List<Instant> {
        val i = range.interval(cal)
        val end = minOf(i.end, now)
        val out = ArrayList<Instant>()
        var t = i.start
        while (t < end) { out.add(t); t = cal.add(range.bucketUnit, 1, t) }
        return out
    }

    /** Loads the settings and the period's statistics. On a failed request the model stays `loaded` but empty. */
    suspend fun load(store: HAStore, range: EnergyRange, now: Instant = Clock.now(), cal: ChartCalendar = ChartCalendar()) {
        val prefsJson = try { store.connection.command(jsonOf("type" to "energy/get_prefs")) }
        catch (e: CancellationException) { throw e } catch (e: Exception) { loaded = true; return }
        apply(EnergyPrefs.parse(prefsJson) { store.entity(it).value.name })
        if (noPrefs) { loaded = true; return }
        val i = range.interval(cal)
        val end = minOf(i.end, now)
        try {
            applyStatistics(store.statistics(allIds(), i.start, end, range.bucket, listOf("change")))
        } catch (e: CancellationException) { throw e } catch (e: Exception) { /* keep the old changes */ }
        buckets = bucketStarts(range, now, cal)
        loaded = true
    }

    private fun allIds() = gridFrom + gridTo + solar + batteryOut + batteryIn + gas + water + devices.map { it.id }

    fun at(ids: List<String>, d: Instant): Double = ids.fold(0.0) { acc, id -> acc + (changes[id]?.get(d) ?: 0.0) }
    fun total(ids: List<String>): Double = ids.fold(0.0) { acc, id -> acc + (changes[id]?.values?.sum() ?: 0.0) }

    val fromGrid: Double get() = total(gridFrom)
    val toGrid: Double get() = total(gridTo)
    val solarTotal: Double get() = total(solar)
    val batteryOutTotal: Double get() = total(batteryOut)
    val batteryInTotal: Double get() = total(batteryIn)

    /** Home consumption: everything in minus what went back out. */
    val consumption: Double get() = max(0.0, fromGrid + solarTotal + batteryOutTotal - toGrid - batteryInTotal)

    /** The first id's unit, else `default`; `unitOf` reads an entity's unit (null: unknown entity). */
    fun unit(ids: List<String>, default: String, unitOf: (String) -> String?): String = ids.firstOrNull()?.let(unitOf) ?: default

    /** Every configured source as (statistic id, label): what a tap on a summary card opens. */
    val allSeries: List<EntityRef>
        get() = named(gridFrom, tr("From grid")) + named(gridTo, tr("To grid")) + named(solar, tr("Solar")) +
            named(batteryOut, tr("From battery")) + named(batteryIn, tr("To battery"))
    val deviceSeries: List<EntityRef> get() = devices.map { EntityRef(it.id, it.name) }
    val gasWaterSeries: List<EntityRef> get() = named(gas, tr("Gas")) + named(water, tr("Water"))
    val gridFromSeries: List<EntityRef> get() = named(gridFrom, tr("From grid"))
    val gridToSeries: List<EntityRef> get() = named(gridTo, tr("To grid"))
    val solarSeries: List<EntityRef> get() = named(solar, tr("Solar"))

    private fun named(ids: List<String>, label: String) = ids.map { EntityRef(it, label) }
}

/** energy-grid-neutrality-gauge: today's net grid import (right) / export (left). */
object GridNeutrality {
    /** The grid import / export statistic ids of the Energy settings. */
    fun ids(prefs: JSON): Pair<List<String>, List<String>> {
        val p = EnergyPrefs.parse(prefs)
        return p.gridFrom to p.gridTo
    }

    /** Sums the hourly `change` rows of `ids` in a raw `statistics_during_period` response. */
    fun sum(ids: List<String>, response: JSON): Double =
        ids.fold(0.0) { acc, id -> acc + response[id].array.orEmpty().fold(0.0) { a, row -> a + (row["change"].double ?: 0.0) } }

    /** Net import (positive) / export, the gauge's range (the larger flow) and the marker position -1...1. */
    data class Net(val net: Double, val range: Double, val gauge: Double) {
        val isImport: Boolean get() = net > 0
        val captionKey: String get() = if (net > 0) "Net import from the grid" else "Net export to the grid"
    }

    fun net(from: Double, to: Double): Net {
        val net = from - to
        val range = max(max(from, to), 0.001)
        return Net(net, range, net / range)
    }

    /** `energy/get_prefs` has a grid source at all. */
    fun hasGrid(from: List<String>, to: List<String>): Boolean = from.isNotEmpty() || to.isNotEmpty()
}

/** Half-circle gauge geometry (iOS `SemiGauge`). */
object SemiGauge {
    /**
     * The marker's angle in degrees (0 = right, clockwise, screen coordinates) for a value in -1...1 on a gauge of
     * `width`: -1 is 180, 0 is 270 (top), 1 is 360; pulled in at the ends so the marker stays inside the arc.
     */
    fun markerAngle(value: Double, width: Double): Double {
        val thickness = width * 0.14
        val r = width / 2 - thickness / 2
        val v = min(max(value, -1.0), 1.0)
        val marker = thickness * 0.75
        val inset = Math.toDegrees(asin(min(1.0, marker / 2 / r)))
        return 270 + (90 - inset) * v
    }
}

/** The energy bar charts (usage, solar, gas, water, device detail). */
object EnergyBars {
    enum class Kind { USAGE, SOLAR, GAS, WATER, DEVICES_DETAIL }

    data class Bar(val date: Instant, val series: String, val value: Double)

    /** Bars, the legend (names with colours, in order) and the unit. */
    data class Result(val bars: List<Bar>, val names: List<String>, val colors: List<Int>, val unit: String)

    fun defaultTitle(kind: Kind): String = when (kind) {
        Kind.USAGE -> tr("Energy usage")
        Kind.SOLAR -> tr("Solar production")
        Kind.GAS -> tr("Gas consumption")
        Kind.WATER -> tr("Water consumption")
        Kind.DEVICES_DETAIL -> tr("Device usage")
    }

    /** What a tap on the card opens the statistics screen with. */
    fun statSeries(kind: Kind, m: EnergyModel): List<EntityRef> = when (kind) {
        Kind.USAGE -> m.allSeries
        Kind.SOLAR -> m.solar.map { EntityRef(it, tr("Solar")) }
        Kind.GAS -> m.gas.map { EntityRef(it, tr("Gas")) }
        Kind.WATER -> m.water.map { EntityRef(it, tr("Water")) }
        Kind.DEVICES_DETAIL -> m.deviceSeries
    }

    /** "Total: 12.3 kWh": the sum of the positive bars. */
    fun summary(r: Result): String = "${tr("Total")}: ${kWhText(r.bars.filter { it.value > 0 }.sumOf { it.value }, r.unit)}"

    /** `unitOf` reads an entity's unit (gas / water bars use their sensor's unit). */
    fun series(kind: Kind, m: EnergyModel, unitOf: (String) -> String? = { null }): Result {
        val bars = ArrayList<Bar>()
        fun add(name: String, f: (Instant) -> Double) {
            for (d in m.buckets) { val v = f(d); if (v != 0.0) bars.add(Bar(d, name, v)) }
        }
        return when (kind) {
            Kind.USAGE -> {
                val grid = tr("From grid"); val sun = tr("Solar"); val bat = tr("From battery")
                val back = tr("To grid"); val charge = tr("To battery")
                add(grid) { m.at(m.gridFrom, it) }
                add(sun) { max(0.0, m.at(m.solar, it) - m.at(m.gridTo, it) - m.at(m.batteryIn, it)) }
                add(bat) { m.at(m.batteryOut, it) }
                add(back) { -m.at(m.gridTo, it) }
                add(charge) { -m.at(m.batteryIn, it) }
                // Only the sources that are set up (no battery: no battery entries in the legend).
                val all = listOf(Triple(grid, ChartColors.BLUE, m.gridFrom.isNotEmpty()), Triple(sun, ChartColors.ORANGE, m.solar.isNotEmpty()),
                    Triple(bat, ChartColors.GREEN, m.batteryOut.isNotEmpty()), Triple(back, ChartColors.PURPLE, m.gridTo.isNotEmpty()),
                    Triple(charge, ChartColors.TEAL, m.batteryIn.isNotEmpty())).filter { it.third }
                Result(bars, all.map { it.first }, all.map { it.second }, "kWh")
            }
            Kind.SOLAR -> { val sun = tr("Solar"); add(sun) { m.at(m.solar, it) }; Result(bars, listOf(sun), listOf(ChartColors.ORANGE), "kWh") }
            Kind.GAS -> {
                val gas = tr("Gas"); add(gas) { m.at(m.gas, it) }
                Result(bars, listOf(gas), listOf(ChartColors.DEEP_ORANGE), m.unit(m.gas, "m³", unitOf))
            }
            Kind.WATER -> {
                val water = tr("Water"); add(water) { m.at(m.water, it) }
                Result(bars, listOf(water), listOf(ChartColors.LIGHT_BLUE), m.unit(m.water, "L", unitOf))
            }
            Kind.DEVICES_DETAIL -> {
                for (d in m.devices) add(d.name) { m.at(listOf(d.id), it) }
                val names = m.devices.map { it.name }
                Result(bars, names, names.indices.map { ChartColors.paletteColor(it) }, "kWh")
            }
        }
    }
}

/** energy-devices-graph: each device's total for the period, largest first. */
object EnergyDevices {
    data class Row(val name: String, val total: Double, val color: Int)

    fun rows(m: EnergyModel): List<Row> =
        m.devices.map { it.name to m.total(listOf(it.id)) }.sortedByDescending { it.second }
            .mapIndexed { i, r -> Row(r.first, r.second, ChartColors.paletteColor(i)) }

    /** A row's bar length as a fraction of the largest (the renderer applies its minimum bar length). */
    fun fraction(rows: List<Row>, i: Int): Double = rows[i].total / max(rows.firstOrNull()?.total ?: 0.0, 0.001)
}

/** energy-sources-table: every source's total for the period. */
object EnergySources {
    data class Row(val label: String, val symbol: String, val color: Int, val ids: List<String>, val unit: String, val total: Double)

    /** Rows for the configured sources; `symbol` is the SF Symbol name of iOS (for the icon mapping). */
    fun rows(m: EnergyModel, unitOf: (String) -> String? = { null }): List<Row> = listOf(
        Row(tr("From grid"), "bolt.fill", ChartColors.BLUE, m.gridFrom, "kWh", m.total(m.gridFrom)),
        Row(tr("To grid"), "arrow.uturn.left", ChartColors.PURPLE, m.gridTo, "kWh", m.total(m.gridTo)),
        Row(tr("Solar"), "sun.max.fill", ChartColors.ORANGE, m.solar, "kWh", m.total(m.solar)),
        Row(tr("From battery"), "battery.75percent", ChartColors.GREEN, m.batteryOut, "kWh", m.total(m.batteryOut)),
        Row(tr("To battery"), "battery.100percent.bolt", ChartColors.TEAL, m.batteryIn, "kWh", m.total(m.batteryIn)),
        Row(tr("Gas"), "flame.fill", ChartColors.DEEP_ORANGE, m.gas, m.unit(m.gas, "m³", unitOf), m.total(m.gas)),
        Row(tr("Water"), "drop.fill", ChartColors.LIGHT_BLUE, m.water, m.unit(m.water, "L", unitOf), m.total(m.water)),
    ).filter { it.ids.isNotEmpty() }
}

/** Percentage gauges: solar consumed locally, self-sufficiency, low-carbon share. */
object EnergyPercent {
    enum class Kind { SOLAR_CONSUMED, SELF_SUFFICIENCY, CARBON }

    fun title(kind: Kind): String = when (kind) {
        Kind.SOLAR_CONSUMED -> tr("Self-consumed solar energy")
        Kind.SELF_SUFFICIENCY -> tr("Self-sufficiency")
        Kind.CARBON -> tr("Low-carbon energy consumed")
    }

    /** The fossil-fuel share sensor the carbon gauge needs (a CO2 Signal entity). */
    fun fossilID(entityIDs: List<String>): String? = entityIDs.firstOrNull { it.endsWith("fossil_fuel_percentage") }

    /** What the percentage is made of (the statistics screen's series). */
    fun statSeries(kind: Kind, m: EnergyModel, fossilID: String?): List<EntityRef> = when (kind) {
        Kind.SOLAR_CONSUMED -> m.solarSeries + m.gridToSeries
        Kind.SELF_SUFFICIENCY -> m.gridFromSeries + m.solarSeries
        Kind.CARBON -> m.gridFromSeries + listOfNotNull(fossilID?.let { EntityRef(it, null) })
    }

    /** 0...100, or null when it can't be told (no solar / no consumption / no fossil-fuel sensor value). */
    fun percent(kind: Kind, m: EnergyModel, fossilPercentage: Double?): Double? = when (kind) {
        Kind.SOLAR_CONSUMED -> if (m.solarTotal > 0) min(100.0, max(0.0, (m.solarTotal - m.toGrid) / m.solarTotal * 100)) else null
        Kind.SELF_SUFFICIENCY -> if (m.consumption > 0) min(100.0, max(0.0, (1 - m.fromGrid / m.consumption) * 100)) else null
        Kind.CARBON ->
            if (m.consumption > 0 && fossilPercentage != null)
                min(100.0, max(0.0, (m.consumption - m.fromGrid * fossilPercentage / 100) / m.consumption * 100)) else null
    }
}

/** energy-distribution: grid, solar, battery and home with the period's flows between them (positions are fractions of the canvas). */
object EnergyDistribution {
    data class Pt(val x: Double, val y: Double)
    data class Node(val title: String, val symbol: String, val color: Int, val lines: List<String>, val at: Pt)

    /** A curve from `from` to `to` through the quadratic `control`; inactive flows are dashed and faint. */
    data class Flow(val from: Pt, val to: Pt, val control: Pt, val color: Int, val active: Boolean)

    data class Layout(val nodes: List<Node>, val flows: List<Flow>)

    val GRID = Pt(0.15, 0.5)
    val HOME = Pt(0.85, 0.5)
    val SUN = Pt(0.5, 0.14)
    val BATTERY = Pt(0.5, 0.86)

    /** Diagonal flows bow outwards, like HA's. */
    fun control(a: Pt, b: Pt): Pt = if (a.y == b.y) Pt((a.x + b.x) / 2, a.y) else Pt(b.x, a.y)

    fun layout(m: EnergyModel): Layout {
        val hasSolar = m.solar.isNotEmpty()
        val hasBattery = m.batteryOut.isNotEmpty() || m.batteryIn.isNotEmpty()
        fun flow(a: Pt, b: Pt, color: Int, active: Boolean) = Flow(a, b, control(a, b), color, active)
        val flows = buildList {
            add(flow(GRID, HOME, ChartColors.BLUE, m.fromGrid > 0))
            if (hasSolar) {
                add(flow(SUN, HOME, ChartColors.ORANGE, m.solarTotal > 0))
                add(flow(SUN, GRID, ChartColors.PURPLE, m.toGrid > 0))
            }
            if (hasBattery) add(flow(BATTERY, HOME, ChartColors.GREEN, m.batteryOutTotal > 0))
        }
        val nodes = buildList {
            add(Node(tr("Grid"), "bolt.fill", ChartColors.BLUE, listOf("↓ ${kWhText(m.fromGrid)}") + if (m.gridTo.isEmpty()) emptyList() else listOf("↑ ${kWhText(m.toGrid)}"), GRID))
            // The home node takes the app's accent colour (renderer): 0 = unset.
            add(Node(tr("Home"), "house.fill", 0, listOf(kWhText(m.consumption)), HOME))
            if (hasSolar) add(Node(tr("Solar"), "sun.max.fill", ChartColors.ORANGE, listOf(kWhText(m.solarTotal)), SUN))
            if (hasBattery) add(Node(tr("Battery"), "battery.75percent", ChartColors.GREEN,
                listOf("↓ ${kWhText(m.batteryInTotal)}", "↑ ${kWhText(m.batteryOutTotal)}"), BATTERY))
        }
        return Layout(nodes, flows)
    }
}

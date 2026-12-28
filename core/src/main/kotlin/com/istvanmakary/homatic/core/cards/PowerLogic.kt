package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.format.HAColor
import com.istvanmakary.homatic.core.format.Rgba
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import java.util.Locale

/**
 * The Energy settings' power sensors (`stat_rate`, iOS `PowerPrefs`): grid + = import, battery + = discharge, solar ≥ 0.
 * Battery sources with per-direction sensors (`power_config.stat_rate_to_home` …) are summed into a net rate.
 */
data class PowerPrefs(
    val solar: List<String> = emptyList(),
    val grid: List<String> = emptyList(),
    val battery: List<String> = emptyList(),
    /** Per-direction battery sensors, all ≥ 0: discharge (to home / grid) and charge (from grid / solar). */
    val batteryOut: List<String> = emptyList(),
    val batteryIn: List<String> = emptyList(),
    val home: String? = null,
    val devices: List<Pair<String, String?>> = emptyList(),
) {
    val isEmpty: Boolean get() = solar.isEmpty() && grid.isEmpty() && battery.isEmpty() && batteryOut.isEmpty() && batteryIn.isEmpty()

    /** The sources' (not the devices') sensors: what the power graph loads. */
    val sourceIds: List<String> get() = solar + grid + battery + batteryOut + batteryIn + listOfNotNull(home)

    companion object {
        fun parse(prefs: JSON?): PowerPrefs {
            val solar = mutableListOf<String>(); val grid = mutableListOf<String>(); val battery = mutableListOf<String>()
            val out = mutableListOf<String>(); val inn = mutableListOf<String>()
            var home: String? = null
            for (s in prefs["energy_sources"].array.orEmpty()) {
                val rate = s["stat_rate"].string
                when (s["type"].string) {
                    "solar" -> rate?.let(solar::add)
                    "grid" -> rate?.let(grid::add)
                    "home" -> if (home == null) home = rate
                    "battery" -> {
                        val pc = s["power_config"]
                        val o = listOfNotNull(pc["stat_rate_to_home"].string, pc["stat_rate_to_grid"].string)
                        val i = listOfNotNull(pc["stat_rate_from_grid"].string, pc["stat_rate_from_solar"].string)
                        if (o.isNotEmpty() || i.isNotEmpty()) { out += o; inn += i } else rate?.let(battery::add)
                    }
                }
            }
            // Only top-level devices: children (`included_in_stat`) are already inside their parent's reading.
            val devices = prefs["device_consumption"].array.orEmpty().mapNotNull { d ->
                if (d["included_in_stat"].string != null) null else d["stat_rate"].string?.let { it to d["name"].string }
            }
            return PowerPrefs(solar, grid, battery, out, inn, home, devices)
        }

        /** A power reading in W (kW / MW sensors scaled), null when not numeric. */
        fun watts(value: Double?, unit: String?): Double? = value?.let {
            when (unit) { "kW" -> it * 1_000; "MW" -> it * 1_000_000; "GW" -> it * 1_000_000_000; else -> it }
        }

        fun watts(e: Entity?): Double? = e?.let { watts(it.numericState, it.unit) }

        /** "820 W", "2,34 kW" (two decimals under 10 kW, one above). */
        fun text(w: Double, locale: Locale = Locale.getDefault()): String {
            if (Math.abs(w) < 1_000) return "${Math.round(w)} W"
            val kw = w / 1_000
            return String.format(locale, if (Math.abs(kw) < 10) "%.2f kW" else "%.1f kW", kw)
        }
    }
}

/**
 * The live power flows between grid, solar, battery and home – HA's computeConsumptionSingle (iOS `PowerFlows`):
 * solar feeds the home first, then the battery, then the grid; whatever the battery sends to the grid comes after solar.
 */
data class PowerFlows(
    val solar: Double = 0.0, val fromGrid: Double = 0.0, val toGrid: Double = 0.0,
    val fromBattery: Double = 0.0, val toBattery: Double = 0.0,
    val solarToHome: Double = 0.0, val solarToBattery: Double = 0.0, val solarToGrid: Double = 0.0,
    val gridToHome: Double = 0.0, val gridToBattery: Double = 0.0,
    val batteryToHome: Double = 0.0, val batteryToGrid: Double = 0.0,
    val home: Double = 0.0,
) {
    companion object {
        fun of(p: PowerPrefs, watts: (String) -> Double?): PowerFlows {
            fun sum(ids: List<String>) = ids.sumOf { watts(it) ?: 0.0 }
            val solar = maxOf(0.0, p.solar.sumOf { maxOf(0.0, watts(it) ?: 0.0) })
            var fromGrid = 0.0; var toGrid = 0.0
            for (id in p.grid) { val w = watts(id) ?: 0.0; if (w > 0) fromGrid += w else toGrid += -w }
            val net = sum(p.battery) + sum(p.batteryOut) - sum(p.batteryIn)
            val fromBattery = maxOf(0.0, net); val toBattery = maxOf(0.0, -net)
            val solarToGrid = minOf(toGrid, solar)
            val batteryToGrid = minOf(maxOf(0.0, toGrid - solarToGrid), fromBattery)
            val solarToBattery = minOf(toBattery, maxOf(0.0, solar - solarToGrid))
            val gridToBattery = minOf(maxOf(0.0, toBattery - solarToBattery), fromGrid)
            val solarToHome = maxOf(0.0, solar - solarToGrid - solarToBattery)
            val batteryToHome = maxOf(0.0, fromBattery - batteryToGrid)
            val gridToHome = maxOf(0.0, fromGrid - gridToBattery)
            val home = maxOf(0.0, p.home?.let(watts) ?: (solarToHome + batteryToHome + gridToHome))
            return PowerFlows(solar, fromGrid, toGrid, fromBattery, toBattery, solarToHome, solarToBattery, solarToGrid,
                gridToHome, gridToBattery, batteryToHome, batteryToGrid, home)
        }
    }
}

/** power-sankey's diagram: three layers (sources → home / charge / export → devices) and the links between them. */
object PowerSankey {
    data class Node(val id: String, val label: String, val value: Double, val color: Rgba?)
    data class Link(val source: String, val target: String, val value: Double)
    data class Graph(val layers: List<List<Node>>, val links: List<Link>) {
        val nodes: List<Node> get() = layers.flatten()
    }

    /** Device colours, in order of size. Null = the app accent (home). */
    val palette = listOf(HAColor.teal, Rgba.hex(0x5856D6), HAColor.cyan, HAColor.deepOrange, Rgba.hex(0x00C7BE), HAColor.red,
        HAColor.lightBlue, HAColor.amber, Rgba.hex(0xA2845E), HAColor.green)
    val gray = Rgba.hex(0x8E8E93)

    /** `deviceName`: the device's configured name or its entity's. Devices: biggest first, below 0.1 % of the home dropped. */
    fun graph(p: PowerPrefs, f: PowerFlows, homeName: String, maxDevices: Int, watts: (String) -> Double?, deviceName: (String, String?) -> String): Graph {
        val sources = buildList {
            if (f.solar > 0) add(Node("solar", tr("Solar"), f.solar, HAColor.orange))
            if (f.fromGrid > 0) add(Node("grid", tr("Grid"), f.fromGrid, HAColor.blue))
            if (f.fromBattery > 0) add(Node("battery", tr("Battery"), f.fromBattery, HAColor.pink))
        }
        val middle = buildList {
            add(Node("home", homeName, f.home, null))
            if (f.toBattery > 0) add(Node("battery_in", tr("To battery"), f.toBattery, HAColor.green))
            if (f.toGrid > 0) add(Node("grid_out", tr("To grid"), f.toGrid, HAColor.purple))
        }
        val links = mutableListOf<Link>()
        listOf(
            Triple("solar", "home", f.solarToHome), Triple("grid", "home", f.gridToHome), Triple("battery", "home", f.batteryToHome),
            Triple("solar", "battery_in", f.solarToBattery), Triple("grid", "battery_in", f.gridToBattery),
            Triple("solar", "grid_out", f.solarToGrid), Triple("battery", "grid_out", f.batteryToGrid),
        ).filter { it.third > 0 }.forEach { links += Link(it.first, it.second, it.third) }
        val threshold = maxOf(1.0, f.home * 0.001)
        val readings = p.devices.mapNotNull { (id, name) ->
            watts(id)?.takeIf { it > threshold }?.let { Triple(id, deviceName(id, name), it) }
        }.sortedByDescending { it.third }.take(maxOf(1, maxDevices))
        val devices = readings.mapIndexed { i, d -> Node(d.first, d.second, d.third, palette[i % palette.size]) }.toMutableList()
        val untracked = f.home - devices.sumOf { it.value }
        if (untracked >= 1) devices += Node("untracked", tr("Untracked"), untracked, gray)
        devices.forEach { links += Link("home", it.id, it.value) }
        return Graph(listOf(sources, middle, devices).filter { it.isNotEmpty() }, links)
    }

    /** A rectangle in px. */
    data class Box(val x: Double, val y: Double, val w: Double, val h: Double) {
        val maxX get() = x + w
        val maxY get() = y + h
        val midX get() = x + w / 2
    }

    data class Layout(val nodes: Map<String, Box>, val out: Map<String, Box>, val into: Map<String, Box>)

    /**
     * Top to bottom: each layer a row of bars sized by value with one scale for all, links leaving a node in the order
     * of their targets and arriving in the order of their sources (no crossing inside a node). A layer narrower than the
     * widest is centred under the node its links come from, kept on screen. Link slices are keyed `source>target`.
     */
    fun layout(g: Graph, width: Double, height: Double, inset: Double, barHeight: Double, gap: Double): Layout {
        val rows = maxOf(1, g.layers.size - 1)
        val step = (height - 2 * inset - barHeight) / rows
        val k = g.layers.minOfOrNull { l ->
            val total = l.sumOf { it.value }
            if (total > 0) (width - gap * maxOf(0, l.size - 1)) / total else Double.POSITIVE_INFINITY
        } ?: 1.0
        val nodes = LinkedHashMap<String, Box>()
        g.layers.forEachIndexed { i, layer ->
            val w = layer.sumOf { it.value } * k + gap * maxOf(0, layer.size - 1)
            var x = (width - w) / 2
            if (i > 0 && g.layers[i - 1].size > 1) {
                val parent = g.links.firstOrNull { l -> layer.any { it.id == l.target } }?.let { nodes[it.source] }
                if (parent != null) x = minOf(maxOf(0.0, parent.midX - w / 2), width - w)
            }
            for (n in layer) {
                val bw = maxOf(2.0, n.value * k)
                nodes[n.id] = Box(x, inset + i * step, bw, barHeight)
                x += bw + gap
            }
        }
        val out = HashMap<String, Box>(); val into = HashMap<String, Box>()
        val outX = HashMap<String, Double>(); val inX = HashMap<String, Double>()
        for (l in g.links.sortedBy { nodes[it.target]?.x ?: 0.0 }) {
            val s = nodes[l.source] ?: continue
            val w = l.value * k; val x = outX[l.source] ?: s.x
            out["${l.source}>${l.target}"] = Box(x, s.y, w, s.h); outX[l.source] = x + w
        }
        for (l in g.links.sortedBy { nodes[it.source]?.x ?: 0.0 }) {
            val t = nodes[l.target] ?: continue
            val w = l.value * k; val x = inX[l.target] ?: t.x
            into["${l.source}>${l.target}"] = Box(x, t.y, w, t.h); inX[l.target] = x + w
        }
        return Layout(nodes, out, into)
    }
}

/** power-sources-graph's series: today's 5-minute means per source, positive and negative parts apart. */
object PowerSourcesGraph {
    enum class Series(val key: String, val color: Rgba?) {
        SOLAR("Solar", HAColor.orange), GRID("Grid", HAColor.blue), BATTERY("Battery", HAColor.pink),
        GRID_OUT("To grid", HAColor.purple), BATTERY_IN("To battery", HAColor.green), USAGE("Usage", null);

        val label: String get() = tr(key)
    }

    /** Stacking order, bottom up: positives above zero, negatives below. */
    val stacked = listOf(Series.SOLAR, Series.GRID, Series.BATTERY, Series.GRID_OUT, Series.BATTERY_IN)

    /**
     * Bucket midpoint → series → W, from statistics rows (`start`/`end` in epoch seconds, `mean` in the sensor's unit),
     * plus the usage line: the home sensor if there is one, else the signed sum (never below 0).
     */
    fun buckets(
        p: PowerPrefs, rows: Map<String, List<Triple<Long, Long, Double?>>>, unit: (String) -> String?,
    ): List<Pair<Long, Map<Series, Double>>> {
        val sums = java.util.TreeMap<Long, MutableMap<Series, Double>>()
        val home = HashMap<Long, Double>()
        fun add(ids: List<String>, sign: Double = 1.0, split: (Double) -> Series) {
            for (id in ids) for ((s, e, mean) in rows[id].orEmpty()) {
                val w = PowerPrefs.watts(mean, unit(id)) ?: continue
                val t = s + (e - s) / 2
                val m = sums.getOrPut(t) { HashMap() }
                val key = split(w * sign)
                m[key] = (m[key] ?: 0.0) + w * sign
            }
        }
        add(p.solar) { Series.SOLAR }
        add(p.grid) { if (it >= 0) Series.GRID else Series.GRID_OUT }
        add(p.battery + p.batteryOut) { if (it >= 0) Series.BATTERY else Series.BATTERY_IN }
        add(p.batteryIn, -1.0) { Series.BATTERY_IN }
        p.home?.let { h -> for ((s, e, mean) in rows[h].orEmpty()) PowerPrefs.watts(mean, unit(h))?.let { home[s + (e - s) / 2] = it } }
        return sums.map { (t, m) ->
            val row = stacked.associateWith { m[it] ?: 0.0 }.toMutableMap()
            row[Series.USAGE] = home[t] ?: maxOf(0.0, m.values.sum())
            t to row
        }
    }
}

/** alert card: which states are an alert, and the fill colour (iOS `AlertCard`). */
object AlertLogic {
    val domains = listOf("alarm_control_panel", "binary_sensor", "cover", "lock")

    fun isActive(e: Entity): Boolean = when (e.domain) {
        "alarm_control_panel" -> e.state == "triggered"
        "cover" -> e.state == "open"
        "lock" -> e.state in setOf("jammed", "unlocked", "open")
        else -> e.state == "on"
    }

    /** `state` → the entity's state colour, `none` → no fill, anything else → that HA colour name / hex. */
    fun color(name: String, e: Entity): Rgba? = when (name) {
        "none" -> null
        "state" -> com.istvanmakary.homatic.core.format.Format.domainColor(e) ?: HAColor.red
        else -> com.istvanmakary.homatic.core.format.Format.namedColor(name)
    }
}

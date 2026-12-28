package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.cards.PowerFlows
import com.istvanmakary.homatic.core.cards.PowerPrefs
import com.istvanmakary.homatic.core.cards.PowerSankey
import com.istvanmakary.homatic.core.cards.PowerSourcesGraph
import com.istvanmakary.homatic.core.cards.PowerSourcesGraph.Series
import com.istvanmakary.homatic.core.charts.ChartCalendar
import com.istvanmakary.homatic.core.charts.TimedValue
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.charts.ChartAxes
import com.istvanmakary.homatic.ui.charts.ChartFrame
import com.istvanmakary.homatic.ui.charts.ChartLoading
import com.istvanmakary.homatic.ui.charts.XTick
import com.istvanmakary.homatic.ui.charts.lineMark
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.color
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import java.time.Instant

/** Live power cards (iOS PowerCards.swift). */
object PowerCards {
    val renderers: Map<String, CardRenderer> = mapOf(
        "power-sources-graph" to { c -> PowerSourcesGraphCard(c) },
        "power-sankey" to { c -> PowerSankeyCard(c) },
    )
}

/** The Energy settings' power sensors, loaded once per connection; null while loading. */
@Composable
private fun rememberPowerPrefs(): PowerPrefs? {
    val store = LocalStore.current
    val epoch by store.epoch.collectAsState()
    var prefs by remember { mutableStateOf<PowerPrefs?>(null) }
    LaunchedEffect(epoch) {
        prefs = try { PowerPrefs.parse(store.connection.command(jsonOf("type" to "energy/get_prefs"))) }
        catch (e: CancellationException) { throw e } catch (e: Exception) { PowerPrefs() }
    }
    return prefs
}

/** Live watts of `ids`, recomposing when one of them changes. */
@Composable
private fun liveWatts(ids: List<String>): (String) -> Double? {
    val store = LocalStore.current
    val flow = remember(store, ids) { if (ids.isEmpty()) flowOf(Unit) else combine(ids.map { store.entity(it).flow }) { } }
    flow.collectAsState(Unit).value
    return { id -> PowerPrefs.watts(store.entity(id).value) }
}

@Composable
private fun NoPower(text: String) {
    Box(Modifier.fillMaxWidth().heightIn(min = 60.dp), contentAlignment = Alignment.Center) {
        Text(text, style = Typo.caption, color = LocalPalette.current.secondary)
    }
}

private fun Series.tint(): Color = color?.color ?: Theme.accent

// MARK: - power-sources-graph

/**
 * power-sources-graph: today's power per source (5-minute means) stacked above zero, grid export / battery charge
 * below it, with home usage as a line; the legend shows the live readings.
 */
@Composable
private fun PowerSourcesGraphCard(config: JSON) {
    val store = LocalStore.current
    val palette = LocalPalette.current
    val prefs = rememberPowerPrefs()
    val still = LocalStillFrames.current
    var buckets by remember { mutableStateOf<List<Pair<Long, Map<Series, Double>>>>(emptyList()) }
    val cal = remember { ChartCalendar() }
    val start = cal.startOfDay(Clock.now())
    val end = start.plusSeconds(86_400)
    LaunchedEffect(prefs) {
        val p = prefs ?: return@LaunchedEffect
        if (p.isEmpty) return@LaunchedEffect
        while (true) {
            try {
                val r = store.statistics(p.sourceIds, cal.startOfDay(Clock.now()), Clock.now(), "5minute", listOf("mean"))
                val rows = r.mapValues { (_, pts) -> pts.map { Triple(it.start.epochSecond, it.end.epochSecond, it.mean) } }
                buckets = PowerSourcesGraph.buckets(p, rows) { store.entity(it).value.unit }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { /* next round */ }
            if (still) return@LaunchedEffect
            delay(300_000)
        }
    }
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            config["title"].string?.let { Text(it, style = Typo.cardTitle, color = palette.primary) }
            when {
                prefs == null -> ChartLoading(160.dp)
                prefs.isEmpty -> NoPower(tr("No power sensors in the Energy settings"))
                else -> {
                    // Cumulative bands: each series from the running total below it to the total with it (kW).
                    val bands = remember(buckets) {
                        val pos = DoubleArray(buckets.size); val neg = DoubleArray(buckets.size)
                        PowerSourcesGraph.stacked.map { s ->
                            val lower = ArrayList<TimedValue>(); val upper = ArrayList<TimedValue>()
                            buckets.forEachIndexed { i, (t, row) ->
                                val v = (row[s] ?: 0.0) / 1_000
                                val base = if (v >= 0) pos[i] else neg[i]
                                val at = Instant.ofEpochSecond(t)
                                lower += TimedValue(at, base); upper += TimedValue(at, base + v)
                                if (v >= 0) pos[i] += v else neg[i] += v
                            }
                            Triple(s, lower, upper)
                        }
                    }
                    val usage = remember(buckets) { buckets.map { (t, row) -> TimedValue(Instant.ofEpochSecond(t), (row[Series.USAGE] ?: 0.0) / 1_000) } }
                    val scale = remember(bands) { ChartAxes.scale(bands.flatMap { (_, l, u) -> l.map { it.value } + u.map { it.value } } + 0.0, includeZero = true, count = 3) }
                    ChartFrame(
                        start, end, scale.domain, scale.ticks.values, { "${ChartAxes.labels(scale.ticks.decimals)(it)} kW" }, height = 180.dp,
                        xTicks = { a, _ -> (0..3).map { h -> XTick(a.plusSeconds(h * 6L * 3600), "${h * 6}") } },
                    ) { plot ->
                        // One closed outline per band (upper edge forward, lower edge back), so it never closes across itself.
                        for ((s, lower, upper) in bands) {
                            if (upper.size < 2) continue
                            val path = Path()
                            upper.forEachIndexed { i, p -> if (i == 0) path.moveTo(plot.x(p.time), plot.y(p.value)) else path.lineTo(plot.x(p.time), plot.y(p.value)) }
                            for (p in lower.asReversed()) path.lineTo(plot.x(p.time), plot.y(p.value))
                            path.close()
                            drawPath(path, s.tint().copy(alpha = 0.55f))
                        }
                        lineMark(plot, usage, Series.USAGE.tint(), 1.5.dp.toPx())
                        drawLine(palette.secondary.copy(alpha = 0.4f), Offset(plot.left, plot.y(0.0)), Offset(plot.right, plot.y(0.0)), 1f)
                    }
                    if (config["show_legend"].bool != false) PowerLegend(prefs)
                }
            }
        }
    }
}

/** Live readings per source, like HA's legend values. */
@Composable
private fun PowerLegend(p: PowerPrefs) {
    val watts = liveWatts(p.sourceIds)
    val f = PowerFlows.of(p, watts)
    val items = buildList {
        if (p.solar.isNotEmpty()) add(Series.SOLAR to f.solar)
        if (p.grid.isNotEmpty()) add(Series.GRID to f.fromGrid - f.toGrid)
        if ((p.battery + p.batteryOut + p.batteryIn).isNotEmpty()) add(Series.BATTERY to f.fromBattery - f.toBattery)
        add(Series.USAGE to f.home)
    }
    ReadingsGrid(items.map { (s, w) -> Triple(s.label, s.tint(), w) })
}

/** Two columns of "● name   value" (the sankey's readings, the graph's legend). */
@Composable
private fun ReadingsGrid(items: List<Triple<String, Color, Double>>) {
    val palette = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (row in items.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for ((name, c, w) in row) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).background(c, CircleShape))
                        Spacer(Modifier.width(5.dp))
                        Text(name, Modifier.weight(1f), style = Typo.caption, color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(PowerPrefs.text(w), style = Typo.caption.copy(fontFeatureSettings = "tnum"), color = palette.primary, maxLines = 1)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

// MARK: - power-sankey

/**
 * power-sankey: where the power goes right now – sources (solar, grid, battery) → home (and battery charge / grid
 * export) → the Energy settings' devices with a power sensor, plus "Untracked". Drawn top to bottom like HA's mobile
 * layout; the readings are listed under the diagram.
 */
@Composable
private fun PowerSankeyCard(config: JSON) {
    val store = LocalStore.current
    val palette = LocalPalette.current
    val prefs = rememberPowerPrefs()
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            config["title"].string?.let { Text(it, style = Typo.cardTitle, color = palette.primary) }
            when {
                prefs == null -> ChartLoading(160.dp)
                prefs.isEmpty -> NoPower(tr("No power sensors in the Energy settings"))
                else -> {
                    val watts = liveWatts(prefs.sourceIds + prefs.devices.map { it.first })
                    val f = PowerFlows.of(prefs, watts)
                    val g = PowerSankey.graph(prefs, f, config["name"].string ?: tr("Home"), config["max_devices"].int ?: 20, watts) { id, name ->
                        name ?: store.entity(id).value.name
                    }
                    if (g.nodes.none { it.value > 0 }) NoPower(tr("No power right now"))
                    else {
                        SankeyView(g)
                        ReadingsGrid(g.nodes.map { Triple(it.label, it.color?.color ?: Theme.accent, it.value) })
                    }
                }
            }
        }
    }
}

/** A top-to-bottom Sankey diagram: bars sized by value per layer, ribbons between them, labels where they fit. */
@Composable
private fun SankeyView(g: PowerSankey.Graph) {
    val measurer = rememberTextMeasurer()
    val palette = LocalPalette.current
    val labelStyle = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = palette.primary)
    val describe = g.nodes.joinToString(", ") { "${it.label} ${PowerPrefs.text(it.value)}" }
    Canvas(Modifier.fillMaxWidth().height(220.dp).semantics { contentDescription = describe }) {
        val l = PowerSankey.layout(g, size.width.toDouble(), size.height.toDouble(), 16.dp.toPx().toDouble(), 10.dp.toPx().toDouble(), 6.dp.toPx().toDouble())
        val byId = g.nodes.associateBy { it.id }
        fun c(n: PowerSankey.Node?) = n?.color?.color ?: Theme.accent
        for (link in g.links) {
            val key = "${link.source}>${link.target}"
            val s = l.out[key] ?: continue
            val t = l.into[key] ?: continue
            val midY = ((s.maxY + t.y) / 2).toFloat()
            val path = Path().apply {
                moveTo(s.x.toFloat(), s.maxY.toFloat())
                cubicTo(s.x.toFloat(), midY, t.x.toFloat(), midY, t.x.toFloat(), t.y.toFloat())
                lineTo(t.maxX.toFloat(), t.y.toFloat())
                cubicTo(t.maxX.toFloat(), midY, s.maxX.toFloat(), midY, s.maxX.toFloat(), s.maxY.toFloat())
                close()
            }
            drawPath(path, Brush.verticalGradient(listOf(c(byId[link.source]).copy(alpha = 0.35f), c(byId[link.target]).copy(alpha = 0.35f)),
                startY = s.maxY.toFloat(), endY = t.y.toFloat()))
        }
        val first = g.layers.firstOrNull().orEmpty().map { it.id }.toSet()
        for ((id, r) in l.nodes) {
            val n = byId[id] ?: continue
            drawRoundRect(c(n), Offset(r.x.toFloat(), r.y.toFloat()), Size(r.w.toFloat(), r.h.toFloat()), CornerRadius(3.dp.toPx()))
            // A label only where it fits; the card lists every reading below.
            val text = measurer.measure(n.label, labelStyle)
            if (text.size.width <= r.w) {
                val y = if (id in first) r.y.toFloat() - 4.dp.toPx() - text.size.height else r.maxY.toFloat() + 4.dp.toPx()
                drawText(text, topLeft = Offset((r.midX - text.size.width / 2).toFloat(), y))
            }
        }
    }
}


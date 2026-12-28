package com.istvanmakary.homatic.ui.cards

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.charts.ChartCalendar
import com.istvanmakary.homatic.core.charts.EnergyBars
import com.istvanmakary.homatic.core.charts.EnergyDevices
import com.istvanmakary.homatic.core.charts.EnergyDistribution
import com.istvanmakary.homatic.core.charts.EnergyModel
import com.istvanmakary.homatic.core.charts.EnergyPercent
import com.istvanmakary.homatic.core.charts.EnergyRange
import com.istvanmakary.homatic.core.charts.EnergySources
import com.istvanmakary.homatic.core.charts.GridNeutrality
import com.istvanmakary.homatic.core.charts.kWhText
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.charts.BarEntry
import com.istvanmakary.homatic.ui.charts.BucketBarChart
import com.istvanmakary.homatic.ui.charts.ChartLoading
import com.istvanmakary.homatic.ui.charts.LegendItem
import com.istvanmakary.homatic.ui.charts.OpensStatistics
import com.istvanmakary.homatic.ui.charts.RingGauge
import com.istvanmakary.homatic.ui.charts.SemiGauge
import com.istvanmakary.homatic.ui.charts.chartColor
import com.istvanmakary.homatic.ui.charts.clickableRipple
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.color
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.Instant
import java.util.Locale

/** Energy dashboard cards (iOS EnergyCards.swift). */
object EnergyCards {
    val renderers: Map<String, CardRenderer> = mapOf(
        "energy-grid-neutrality-gauge" to { c -> GridNeutralityGaugeCard(c) },
        "energy-date-selection" to { _ -> EnergyDateSelectionCard() },
        "energy-usage-graph" to { c -> EnergyBarsCard(c, EnergyBars.Kind.USAGE) },
        "energy-solar-graph" to { c -> EnergyBarsCard(c, EnergyBars.Kind.SOLAR) },
        "energy-gas-graph" to { c -> EnergyBarsCard(c, EnergyBars.Kind.GAS) },
        "energy-water-graph" to { c -> EnergyBarsCard(c, EnergyBars.Kind.WATER) },
        "energy-devices-detail-graph" to { c -> EnergyBarsCard(c, EnergyBars.Kind.DEVICES_DETAIL) },
        "energy-devices-graph" to { c -> EnergyDevicesCard(c) },
        "energy-sources-table" to { c -> EnergySourcesTableCard(c) },
        "energy-distribution" to { c -> EnergyDistributionCard(c) },
        "energy-solar-consumed-gauge" to { c -> EnergyPercentGaugeCard(c, EnergyPercent.Kind.SOLAR_CONSUMED) },
        "energy-self-sufficiency-gauge" to { c -> EnergyPercentGaugeCard(c, EnergyPercent.Kind.SELF_SUFFICIENCY) },
        "energy-carbon-consumed-gauge" to { c -> EnergyPercentGaugeCard(c, EnergyPercent.Kind.CARBON) },
        "energy-grid-balance" to { c -> GridBalanceCard(c) },
    )
}

// MARK: - Grid neutrality

private val returnColor = Color(0.64f, 0.50f, 0.85f)
private val importColor = Color(0.73f, 0.73f, 0.93f)

/** energy-grid-neutrality-gauge: today's net grid import (right) / export (left), from the Energy dashboard's grid sources. */
@Composable
private fun GridNeutralityGaugeCard(config: JSON) {
    val store = LocalStore.current
    val epoch by store.epoch.collectAsState()
    val still = LocalStillFrames.current
    var net by remember { mutableStateOf<GridNeutrality.Net?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(epoch) {
        while (true) {
            try {
                val prefs = store.connection.command(jsonOf("type" to "energy/get_prefs"))
                val (from, to) = GridNeutrality.ids(prefs)
                if (!GridNeutrality.hasGrid(from, to)) { failed = true } else {
                    val start = ChartCalendar().startOfDay(Clock.now())
                    val r = store.connection.command(jsonOf(
                        "type" to "recorder/statistics_during_period", "start_time" to java.time.format.DateTimeFormatter.ISO_INSTANT.format(start),
                        "statistic_ids" to from + to, "period" to "hour", "types" to listOf("change"),
                        "units" to jsonOf("energy" to "kWh"),
                    ))
                    net = GridNeutrality.net(GridNeutrality.sum(from, r), GridNeutrality.sum(to, r))
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { /* try again next round */ }
            if (still) return@LaunchedEffect // gallery shots: one load, no refresh timer
            delay(300_000)
        }
    }
    val palette = LocalPalette.current
    Card {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val n = net
            if (n != null) {
                SemiGauge(animatedValue(n.gauge), returnColor, importColor, Modifier.widthIn(max = 260.dp)) {
                    Text(String.format(Locale.ROOT, "%.2f", Math.abs(n.net)) + " kWh", style = Typo.bigValue, color = palette.primary)
                }
                Text(tr(n.captionKey), style = Typo.caption, color = palette.secondary)
            } else if (failed) {
                Text(tr("No grid source in the Energy settings"), style = Typo.caption, color = palette.secondary)
            } else ChartLoading(120.dp)
        }
    }
}

/** The gauge marker eases to its value (spring in iOS); gallery shots jump straight there. */
@Composable
private fun animatedValue(v: Double): Double {
    if (LocalStillFrames.current) return v
    val a by animateFloatAsState(v.toFloat(), label = "gauge")
    return a.toDouble()
}

// MARK: - Energy model plumbing

/** The loaded [EnergyModel] of the dashboard's selected period; `version` bumps recompose readers after a load. */
@Stable
private class EnergyHolder {
    val model = EnergyModel()
    var version by mutableIntStateOf(0)
}

/**
 * The model and the load count it was read at: a fresh value after every load, so lambdas that capture it (or read
 * `view.model`) recompose when the data arrives.
 */
private data class EnergyView(val model: EnergyModel, val version: Int)

/** Loads an [EnergyModel] for the selected period (and again when the connection restarts). */
@Composable
private fun rememberEnergyModel(): EnergyView {
    val store = LocalStore.current
    val range = LocalEnergyPeriod.current.range
    val epoch by store.epoch.collectAsState()
    val holder = remember { EnergyHolder() }
    LaunchedEffect(range.key(), epoch) {
        holder.model.load(store, range)
        holder.version++
    }
    return EnergyView(holder.model, holder.version)
}

/** Spinner / "no energy settings" / the content. */
@Composable
private fun EnergyState(view: EnergyView, empty: Boolean = false, content: @Composable () -> Unit) {
    val model = view.model
    if (!model.loaded) ChartLoading(100.dp)
    else if (model.noPrefs || empty) {
        Box(Modifier.fillMaxWidth().heightIn(min = 60.dp), contentAlignment = Alignment.Center) {
            Text(tr("Not set up in the Energy settings"), style = Typo.caption, color = LocalPalette.current.secondary)
        }
    } else content()
}

@Composable
private fun CardTitle(text: String) = Text(text, style = Typo.cardTitle, color = LocalPalette.current.primary)

/** Tap → the statistics screen for the card's sources over the selected period (unless the card has a tap_action). */
@Composable
private fun EnergyStatistics(title: String, model: EnergyModel, series: List<com.istvanmakary.homatic.core.charts.EntityRef>, config: JSON, content: @Composable () -> Unit) {
    val range = LocalEnergyPeriod.current.range
    OpensStatistics(title, series, range.statisticsHours(), config, content = content)
}

// MARK: - energy-date-selection

/** energy-date-selection: day / week / month / year and back / forward. */
@Composable
private fun EnergyDateSelectionCard() {
    val period = LocalEnergyPeriod.current
    val range = period.range
    val palette = LocalPalette.current
    val current = range.isCurrent()
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Segmented(EnergyRange.Unit.entries, range.unit, { it.label }) { period.range = range.copy(unit = it) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clickableRipple { period.range = range.step(-1) }, contentAlignment = Alignment.Center) {
                    MdiIcon("mdi:chevron-left", palette.primary, 26.dp)
                }
                Text(range.title(), Modifier.weight(1f), style = Typo.tileName, color = palette.primary, textAlign = TextAlign.Center)
                Box(
                    Modifier.size(36.dp).alpha(if (current) 0.3f else 1f).let { if (current) it else it.clickableRipple { period.range = range.step(1) } },
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("mdi:chevron-right", palette.secondary, 26.dp) }
            }
            if (!current) Text(tr("Back to now"), Modifier.clickableRipple { period.range = range.copy(anchor = Clock.now()) }, style = Typo.caption, color = Theme.accent)
        }
    }
}

/** A segmented picker (iOS `.pickerStyle(.segmented)`): a pill with the selected segment raised. */
@Composable
private fun <T> Segmented(items: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    val palette = LocalPalette.current
    val track = if (palette.dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.07f)
    val thumb = if (palette.dark) Color.White.copy(alpha = 0.3f) else Color.White
    Row(Modifier.fillMaxWidth().height(34.dp).background(track, CircleShape).padding(2.dp)) {
        for (it in items) {
            val on = it == selected
            Box(
                Modifier.weight(1f).height(30.dp).background(if (on) thumb else Color.Transparent, CircleShape).clickableRipple { onSelect(it) },
                contentAlignment = Alignment.Center,
            ) { Text(label(it), style = Typo.rowName.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal), color = palette.primary) }
        }
    }
}

// MARK: - Bars

/** Bar charts of the period: usage (stacked sources, returns below zero), solar, gas, water, per-device detail. */
@Composable
private fun EnergyBarsCard(config: JSON, kind: EnergyBars.Kind) {
    val store = LocalStore.current
    val view = rememberEnergyModel()
    val model = view.model
    val range = LocalEnergyPeriod.current.range
    val cal = remember { ChartCalendar() }
    val title = config["title"].string ?: EnergyBars.defaultTitle(kind)
    val palette = LocalPalette.current
    EnergyStatistics(title, model, EnergyBars.statSeries(kind, model), config) {
        Card {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardTitle(title)
                val result = if (model.loaded) EnergyBars.series(kind, model) { store.existingEntity(it)?.unit } else null
                EnergyState(view, empty = result == null || result.bars.isEmpty()) {
                    val r = result!!
                    val colors = if (kind == EnergyBars.Kind.DEVICES_DETAIL) r.names.indices.map { chartColor(it) } else r.colors.map { Color(it) }
                    val bars = r.bars.map { BarEntry(it.date, r.names.indexOf(it.series), it.value) }
                    val buckets = model.buckets
                    val unit = range.bucketUnit
                    BucketBarChart(
                        bars, colors, unit, buckets.first(), cal.add(unit, 1, buckets.last()),
                        height = 180.dp, legend = r.names.mapIndexed { i, n -> LegendItem(n, colors[i]) },
                    )
                    Text(EnergyBars.summary(r), style = Typo.caption, color = palette.secondary)
                }
            }
        }
    }
}

/** energy-devices-graph: each device's total for the period, largest first. */
@Composable
private fun EnergyDevicesCard(config: JSON) {
    val view = rememberEnergyModel()
    val model = view.model
    val palette = LocalPalette.current
    val title = config["title"].string ?: tr("Device usage")
    val rows = EnergyDevices.rows(model)
    EnergyStatistics(title, model, model.deviceSeries, config) {
        Card {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardTitle(title)
                EnergyState(view, empty = rows.isEmpty()) {
                    // Name above its bar (not a chart y axis, which the bars would cover), value at the end.
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        rows.forEachIndexed { i, r ->
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row {
                                    Text(r.name, Modifier.weight(1f), style = Typo.caption, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(kWhText(r.total), style = Typo.caption.copy(fontFeatureSettings = "tnum"), color = palette.secondary)
                                }
                                val fill = chartColor(i)
                                val track = palette.separator
                                val frac = EnergyDevices.fraction(rows, i).toFloat()
                                Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                                    val rad = androidx.compose.ui.geometry.CornerRadius(size.height / 2f)
                                    drawRoundRect(track, size = size, cornerRadius = rad)
                                    drawRoundRect(fill, size = androidx.compose.ui.geometry.Size(maxOf(6.dp.toPx(), size.width * frac), size.height), cornerRadius = rad)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// MARK: - Sources table

private val symbolIcons = mapOf(
    "bolt.fill" to "mdi:flash", "arrow.uturn.left" to "mdi:undo-variant", "sun.max.fill" to "mdi:white-balance-sunny",
    "battery.75percent" to "mdi:battery-70", "battery.100percent.bolt" to "mdi:battery-charging", "flame.fill" to "mdi:fire",
    "drop.fill" to "mdi:water", "house.fill" to "mdi:home",
)

/** energy-sources-table: every source's total for the period. */
@Composable
private fun EnergySourcesTableCard(config: JSON) {
    val store = LocalStore.current
    val view = rememberEnergyModel()
    val model = view.model
    val palette = LocalPalette.current
    val title = config["title"].string ?: tr("Sources")
    EnergyStatistics(title, model, model.allSeries + model.gasWaterSeries, config) {
        Card {
            Column {
                Text(title, Modifier.padding(bottom = 6.dp), style = Typo.cardTitle, color = palette.primary)
                EnergyState(view) {
                    for (r in EnergySources.rows(model) { store.existingEntity(it)?.unit }) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { MdiIcon(symbolIcons[r.symbol], Color(r.color), 20.dp) }
                            Spacer(Modifier.width(10.dp))
                            Text(r.label, Modifier.weight(1f), style = Typo.rowName, color = palette.primary)
                            Text(kWhText(r.total, r.unit), style = Typo.rowValue, color = palette.secondary)
                        }
                        Box(Modifier.fillMaxWidth().height(0.5.dp).background(palette.separator.copy(alpha = palette.separator.alpha * 0.5f)))
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Text(tr("Home consumption"), Modifier.weight(1f), style = Typo.rowName.copy(fontWeight = FontWeight.SemiBold), color = palette.primary)
                        Text(kWhText(model.consumption), style = Typo.rowValue, color = palette.primary)
                    }
                }
            }
        }
    }
}

// MARK: - Percent gauges

/** Percentage gauges: solar consumed locally, self-sufficiency, low-carbon share (needs a CO2 Signal fossil-fuel sensor). */
@Composable
private fun EnergyPercentGaugeCard(config: JSON, kind: EnergyPercent.Kind) {
    val store = LocalStore.current
    val view = rememberEnergyModel()
    val model = view.model
    val palette = LocalPalette.current
    val entityIDs by store.entityIDs.collectAsState()
    val fossilID = EnergyPercent.fossilID(entityIDs)
    val fossil = fossilID?.let { store.entity(it).flow.collectAsState().value.numericState }
    val value = if (model.loaded) EnergyPercent.percent(kind, model, fossil) else null
    val name = config["name"].string ?: EnergyPercent.title(kind)
    EnergyStatistics(name, model, EnergyPercent.statSeries(kind, model, fossilID), config) {
        Card {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EnergyState(view, empty = value == null) {
                    val v = value ?: 0.0
                    Box(Modifier.height(70.dp), contentAlignment = Alignment.Center) {
                        RingGauge(v, Modifier, 76.dp, listOf(Color(0xFFF44336), Color(0xFFFFC107), Color(0xFF4CAF50))) {
                            Text("${Math.round(v)} %", style = Typo.cardTitle.copy(fontFeatureSettings = "tnum"), color = palette.primary)
                        }
                    }
                }
                Text(name, style = Typo.caption, color = palette.primary, textAlign = TextAlign.Center, maxLines = 2)
            }
        }
    }
}

// MARK: - Distribution

/** energy-distribution: grid, solar, battery and home with the period's flows between them. */
@Composable
private fun EnergyDistributionCard(config: JSON) {
    val view = rememberEnergyModel()
    val model = view.model
    val palette = LocalPalette.current
    val title = config["title"].string
    EnergyStatistics(title ?: tr("Energy distribution"), model, model.allSeries, config) {
        Card {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                title?.let { CardTitle(it) }
                EnergyState(view) {
                    val layout = EnergyDistribution.layout(model)
                    val accent = Theme.accent
                    androidx.compose.ui.layout.Layout(
                        content = {
                            for (n in layout.nodes) {
                                val color = if (n.color == 0) accent else Color(n.color)
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Column(
                                        Modifier.size(76.dp).background((if (palette.dark) Color.Black else Color.White).copy(alpha = 0.85f), CircleShape).border(2.dp, color, CircleShape),
                                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                                    ) {
                                        MdiIcon(symbolIcons[n.symbol], color, 18.dp)
                                        for (l in n.lines) Text(l, style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = palette.primary, maxLines = 1)
                                    }
                                    Text(n.title, Modifier.padding(top = 3.dp), style = Typo.caption, color = palette.secondary, maxLines = 1)
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(250.dp).drawBehind {
                            for (f in layout.flows) {
                                val path = Path().apply {
                                    moveTo((f.from.x * size.width).toFloat(), (f.from.y * size.height).toFloat())
                                    quadraticTo((f.control.x * size.width).toFloat(), (f.control.y * size.height).toFloat(), (f.to.x * size.width).toFloat(), (f.to.y * size.height).toFloat())
                                }
                                drawPath(
                                    path, Color(f.color).copy(alpha = if (f.active) 0.8f else 0.2f),
                                    style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, pathEffect = if (f.active) null else PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))),
                                )
                            }
                        },
                    ) { ms, c ->
                        val w = c.maxWidth
                        val h = 250.dp.roundToPx()
                        val half = 38.dp.roundToPx()
                        val ps = ms.map { it.measure(androidx.compose.ui.unit.Constraints(0, w, 0, h)) }
                        layout(w, h) {
                            ps.forEachIndexed { i, p ->
                                val at = layout.nodes[i].at
                                p.place((at.x * w).toInt() - p.width / 2, (at.y * h).toInt() - half)
                            }
                        }
                    }
                }
            }
        }
    }
}

// MARK: - energy-grid-balance

/**
 * energy-grid-balance: the period's grid import − export = net, as an equation and a two-sided bar
 * (export grows left, import right from the centre, the net darker on its side).
 */
@Composable
private fun GridBalanceCard(config: JSON) {
    val view = rememberEnergyModel()
    val m = view.model
    val palette = LocalPalette.current
    val importColor = com.istvanmakary.homatic.core.format.HAColor.blue.color
    val exportColor = com.istvanmakary.homatic.core.format.HAColor.purple.color
    val imported = m.fromGrid
    val exported = m.toGrid
    val net = imported - exported
    val title = config["title"].string ?: tr("Grid balance")
    val noGrid = m.gridFrom.isEmpty() && m.gridTo.isEmpty()
    EnergyStatistics(title, m, m.gridFromSeries + m.gridToSeries, config) {
        Card(padding = 10.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TileIcon("mdi:transmission-tower", null, null)
                    Spacer(Modifier.width(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(title, style = Typo.tileName, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        when {
                            !m.loaded -> Text(tr("Loading…"), style = Typo.tileValue, color = palette.secondary)
                            noGrid -> Text(tr("Not set up in the Energy settings"), style = Typo.tileValue, color = palette.secondary)
                            else -> Text(
                                androidx.compose.ui.text.buildAnnotatedString {
                                    fun part(t: String, c: Color) = withStyle(androidx.compose.ui.text.SpanStyle(color = c)) { append(t) }
                                    part(kWhText(imported), importColor); part(" − ", palette.secondary)
                                    part(kWhText(exported), exportColor); part(" = ", palette.secondary)
                                    part(kWhText(net), if (net >= 0) importColor else exportColor)
                                },
                                style = Typo.tileValue, maxLines = 2,
                            )
                        }
                    }
                }
                if (m.loaded && !noGrid) {
                    val top = maxOf(imported, exported, 0.0001)
                    Canvas(Modifier.fillMaxWidth().height(30.dp)) {
                        val half = size.width / 2
                        val r = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx())
                        drawRoundRect(palette.secondary.copy(alpha = 0.12f), cornerRadius = r)
                        val ew = (half * exported / top).toFloat()
                        drawRoundRect(exportColor.copy(alpha = 0.35f), Offset(half - ew, 0f), androidx.compose.ui.geometry.Size(ew, size.height), r)
                        val iw = (half * imported / top).toFloat()
                        drawRoundRect(importColor.copy(alpha = 0.35f), Offset(half, 0f), androidx.compose.ui.geometry.Size(iw, size.height), r)
                        // Net on its own side, solid and thinner.
                        val nw = (half * Math.abs(net) / top).toFloat()
                        val nh = size.height * 0.4f
                        drawRoundRect(if (net >= 0) importColor else exportColor, Offset(if (net >= 0) half else half - nw, (size.height - nh) / 2),
                            androidx.compose.ui.geometry.Size(nw, nh), androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
                        drawRect(palette.primary.copy(alpha = 0.5f), Offset(half - 1.dp.toPx(), 0f), androidx.compose.ui.geometry.Size(2.dp.toPx(), size.height))
                    }
                }
            }
        }
    }
}

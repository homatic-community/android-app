package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.charts.ApexSpec
import com.istvanmakary.homatic.core.charts.CalUnit
import com.istvanmakary.homatic.core.charts.ChartCalendar
import com.istvanmakary.homatic.core.charts.EntityRef
import com.istvanmakary.homatic.core.charts.StatisticsGraphSpec
import com.istvanmakary.homatic.core.charts.StatsGraphPoint
import com.istvanmakary.homatic.core.charts.TimedValue
import com.istvanmakary.homatic.core.charts.entityList
import com.istvanmakary.homatic.core.charts.plusSec
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.charts.BarEntry
import com.istvanmakary.homatic.ui.charts.BucketBarChart
import com.istvanmakary.homatic.ui.charts.ChartLoading
import com.istvanmakary.homatic.ui.charts.HistoryChart
import com.istvanmakary.homatic.ui.charts.LegendItem
import com.istvanmakary.homatic.ui.charts.LineChartView
import com.istvanmakary.homatic.ui.charts.LineSeries
import com.istvanmakary.homatic.ui.charts.OpensStatistics
import com.istvanmakary.homatic.ui.charts.chartColor
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.CancellationException
import java.time.Instant

/** Graph cards (iOS GraphCards.swift + ApexChartsCard.swift): history-graph, statistics-graph, apexcharts-card. */
object GraphCards {
    val renderers: Map<String, CardRenderer> = mapOf(
        "history-graph" to { c ->
            HistoryGraphCard(c["title"].string, entityList(c["entities"]), c["hours_to_show"].double ?: 24.0, c)
        },
        "custom:apexcharts-card" to { c ->
            if (ApexSpec(c).usesStatistics) ApexChartsCard(c)
            else HistoryGraphCard(
                c["header"]["title"].string,
                c["series"].array.orEmpty().mapNotNull { s -> s["entity"].string?.let { EntityRef(it, s["name"].string) } },
                span(c["graph_span"].string) ?: 24.0, c,
            )
        },
        "statistics-graph" to { c -> StatisticsGraphCard(c) },
    )

    /** apexcharts `graph_span` ("6h", "7d", "2w") in hours. */
    private fun span(s: String?): Double? {
        val n = s?.dropLast(1)?.toDoubleOrNull() ?: return null
        return when (s.last()) { 'h' -> n; 'd' -> n * 24; 'w' -> n * 24 * 7; else -> null }
    }
}

/** history-graph (and the apexcharts fallback): title + [HistoryChart] in a card. Tap: statistics screen (unless the card has its own tap_action). */
@Composable
fun HistoryGraphCard(title: String?, entities: List<EntityRef>, hours: Double, config: JSON? = null) {
    OpensStatistics(title, entities, hours, config) {
        Card {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                title?.let { Text(it, style = Typo.cardTitle, color = LocalPalette.current.primary) }
                HistoryChart(entities, hours)
            }
        }
    }
}

/** statistics-graph: long-term statistics (mean per hour / day) as lines or bars. Tap: statistics screen. */
@Composable
fun StatisticsGraphCard(config: JSON) {
    val store = LocalStore.current
    val epoch by store.epoch.collectAsState()
    val spec = remember(config) { StatisticsGraphSpec.parse(config) }
    var points by remember(config) { mutableStateOf<List<StatsGraphPoint>>(emptyList()) }
    var loaded by remember(config) { mutableStateOf(false) }
    LaunchedEffect(epoch, config) {
        try {
            val r = store.statistics(spec.entities.map { it.id }, spec.start(), Clock.now(), spec.period, listOf(spec.statType))
            points = spec.points(r) { store.entity(it).value.name }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { /* nothing to draw */ }
        loaded = true
    }
    OpensStatistics(spec.title, spec.entities, spec.hours, config) {
        Card {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                spec.title?.let { Text(it, style = Typo.cardTitle, color = LocalPalette.current.primary) }
                if (!loaded) ChartLoading(120.dp) else StatisticsChart(spec, points)
            }
        }
    }
}

@Composable
private fun StatisticsChart(spec: StatisticsGraphSpec, points: List<StatsGraphPoint>) {
    if (points.isEmpty()) return
    val names = points.map { it.series }.distinct()
    val colors = names.indices.map { chartColor(it) }
    if (spec.bars) {
        val cal = remember { ChartCalendar() }
        val bars = points.map { BarEntry(cal.start(spec.barUnit, it.start), names.indexOf(it.series), it.value) }
        val first = bars.minOf { it.bucket }
        val last = bars.maxOf { it.bucket }
        BucketBarChart(
            bars, colors, spec.barUnit, first, cal.add(spec.barUnit, 1, last), height = 170.dp,
            legend = names.mapIndexed { i, n -> LegendItem(n, colors[i]) },
        )
    } else {
        val series = names.mapIndexed { i, n ->
            LineSeries(n, colors[i], points.filter { it.series == n }.map { TimedValue(it.start, it.value) })
        }
        LineChartView(series, points.minOf { it.start }, points.maxOf { it.start }, height = 170.dp, legend = true)
    }
}

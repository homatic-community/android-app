package com.istvanmakary.homatic.ui.statistics

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.charts.CalUnit
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.charts.ChartTime
import com.istvanmakary.homatic.core.charts.EntityRef
import com.istvanmakary.homatic.core.charts.StatisticsData
import com.istvanmakary.homatic.core.charts.StatisticsScreen as StatsLogic
import com.istvanmakary.homatic.core.charts.StatsKind
import com.istvanmakary.homatic.core.charts.StatsRange
import com.istvanmakary.homatic.core.charts.TimedValue
import com.istvanmakary.homatic.core.charts.TimelineChart as TimelineMath
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.charts.ChartLegend
import com.istvanmakary.homatic.ui.charts.ChartPalette
import com.istvanmakary.homatic.ui.charts.ChartText
import com.istvanmakary.homatic.ui.charts.ChartZoomState
import com.istvanmakary.homatic.ui.charts.ClimateChart
import com.istvanmakary.homatic.ui.charts.ClimateLegend
import com.istvanmakary.homatic.ui.charts.FormatStateStyle
import com.istvanmakary.homatic.ui.charts.TimelineChartView
import com.istvanmakary.homatic.ui.charts.TimelineRow
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.moreinfo.ListSection
import com.istvanmakary.homatic.ui.moreinfo.ListText
import com.istvanmakary.homatic.ui.moreinfo.groupedColors
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.color
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/** [StatisticsScreen] full screen over whatever is showing (a dialog: opened from graph cards and the more-info chart). */
@Composable
fun StatisticsDialog(title: String?, entities: List<EntityRef>, range: StatsRange = StatsRange.DAY, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        com.istvanmakary.homatic.ui.common.ToastAbove(Modifier.fillMaxSize()) { StatisticsScreen(title, entities, range, Modifier.fillMaxSize(), onClose = onDismiss) }
    }
}

/**
 * General statistics for one or more entities: range + period stepping, a chart per kind of entity (measurement lines
 * with min-max band, counter bars, thermostat, state timeline), pinch zoom / scroll shared by all time charts,
 * drag-to-inspect, summary tiles (iOS `StatisticsScreen`).
 */
@Composable
fun StatisticsScreen(
    title: String?,
    entities: List<EntityRef>,
    initialRange: StatsRange = StatsRange.DAY,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    val store = LocalStore.current
    val palette = LocalPalette.current
    val colors = groupedColors()
    val epoch by store.epoch.collectAsState()
    var range by remember { mutableStateOf(initialRange) }
    // How many whole ranges back from now.
    var offset by remember { mutableIntStateOf(0) }
    var hidden by remember { mutableStateOf(setOf<String>()) }
    var data by remember { mutableStateOf<StatisticsData?>(null) }
    var selection by remember { mutableStateOf<Instant?>(null) }
    // Pinch zoom, shared by every time chart on the screen (they scroll together).
    val zoom = remember(range) { ChartZoomState(range.maxZoom) }
    val ids = entities.map { it.id }
    val dark = palette.dark

    fun label(id: String) = entities.firstOrNull { it.id == id }?.name ?: store.entity(id).value.name
    val visibleIDs = ids.filter { it !in hidden }
    fun color(id: String): Color = ChartPalette.color(maxOf(ids.indexOf(id), 0), dark)
    fun kind(id: String) = StatsKind.of(store.entity(id).value)
    fun short(id: String) = if (visibleIDs.size > 1) "${label(id)}: " else ""
    fun unit(id: String) = if (store.entity(id).value.domain == "humidifier") "%" else store.entity(id).value.attributes["temperature_unit"].string ?: "°C"
    fun valueText(id: String, v: Double): String {
        val e = store.entity(id).value
        val text = Format.numberText(v, v.toString(), e.displayPrecision ?: if (abs(v) < 100) 1 else 0)
        val u = e.unit ?: return text
        return if (u == "%") "$text%" else "$text $u"
    }

    LaunchedEffect(range, offset, epoch) {
        selection = null
        zoom.reset()
        data = null
        try {
            data = StatsLogic.load(store, ids, range, offset)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { /* leave empty */ }
    }

    Column(modifier.background(colors.page)) {
        Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
            Text(
                title ?: if (entities.size == 1) label(ids[0]) else tr("Statistics"), style = ListText.nav, color = palette.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 64.dp),
            )
            if (onClose != null) Box(
                Modifier.align(Alignment.CenterStart).padding(start = 8.dp).size(40.dp).clip(CircleShape)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
                contentAlignment = Alignment.Center,
            ) { MdiIcon("mdi:close", palette.primary, 22.dp) }
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            ListSection {
                row {
                    SegmentedRange(range) { range = it; offset = 0 }
                }
                row {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(44.dp).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { offset += 1; zoom.reset() },
                            contentAlignment = Alignment.CenterStart,
                        ) { MdiIcon("mdi:chevron-left", colors.tint, 24.dp) }
                        Text(
                            periodTitle(range, offset, data), style = ListText.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                            color = palette.primary, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier.size(44.dp).alpha(if (offset == 0) 0.3f else 1f)
                                .clickable(enabled = offset != 0, interactionSource = remember { MutableInteractionSource() }, indication = null) { offset -= 1; zoom.reset() },
                            contentAlignment = Alignment.CenterEnd,
                        ) { MdiIcon("mdi:chevron-right", colors.tint, 24.dp) }
                    }
                }
                if (zoom.zoom.isZoomed) row {
                    Row(
                        Modifier.fillMaxWidth().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { zoom.reset() }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MdiIcon("mdi:arrow-collapse", colors.tint, 20.dp)
                        Text(
                            tr("Zoom %@× – show all", com.istvanmakary.homatic.core.numberText(Math.round(zoom.zoom.scale * 10) / 10.0)),
                            style = ListText.body.copy(fontSize = 15.sp), color = colors.tint,
                        )
                    }
                }
                if (entities.size > 1) row { Chips(entities, hidden, ::color, ::label) { id, on ->
                    hidden = if (on) { if (hidden.size + 1 < entities.size) hidden + id else hidden } else hidden - id
                } }
            }
            val d = data
            if (d == null) ListSection { row { Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { com.istvanmakary.homatic.ui.cards.PendingSpinner(28.dp) } } }
            else Content(d, entities, visibleIDs, range, offset, zoom, selection, { selection = it }, ::color, ::label, ::kind, ::short, ::unit, ::valueText)
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun Content(
    d: StatisticsData, entities: List<EntityRef>, ids: List<String>, range: StatsRange, offset: Int, zoom: ChartZoomState,
    selection: Instant?, onSelect: (Instant?) -> Unit, color: (String) -> Color, label: (String) -> String, kind: (String) -> StatsKind,
    short: (String) -> String, unit: (String) -> String, valueText: (String, Double) -> String,
) {
    val store = LocalStore.current
    val palette = LocalPalette.current
    val meas = ids.filter { kind(it) == StatsKind.MEASUREMENT }
    val counters = ids.filter { kind(it) == StatsKind.COUNTER }
    val climates = ids.filter { kind(it) == StatsKind.CLIMATE }
    val timelines = ids.filter { kind(it) == StatsKind.TIMELINE }
    val zone = ZoneId.systemDefault()
    val noData: @Composable () -> Unit = {
        Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.CenterStart) {
            Text(tr("No data in this period"), style = ListText.body, color = palette.secondary)
        }
    }
    fun entity(id: String) = store.entity(id).value
    /** Hours per day as bars (heating time, on time). */
    @Composable fun dailyHours(title: String, series: List<Pair<String, List<Pair<Instant, Double>>>>, tint: Color?) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            Text(title, style = ListText.caption, color = palette.secondary)
            BarsChart(
                series.map { (id, vs) -> BarSeries(id, tint ?: color(id), vs.map { TimedValue(it.first, it.second / 3600) }) },
                CalUnit.DAY, range, d.start, d.end, zoom, selection, onSelect, { _, v -> ChartTime.durationText(v * 3600) }, short, 140.dp,
                dayOnly = true, yLabel = { "${it.toInt()} h" },
            )
        }
    }
    val days = StatsLogic.days(d.start, d.end)
    val chartModifier = Modifier.padding(vertical = 8.dp)

    if (meas.isNotEmpty()) ListSection(header = tr("Measurements")) {
        row {
            val series = meas.map { Triple(it, color(it), d.meas[it].orEmpty()) }
            if (series.all { it.third.isEmpty() }) noData() else Column(chartModifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MeasurementChart(series, d.start, d.end, zoom, selection, onSelect, range.seconds, valueText, short)
                if (series.size == 1 && series[0].third.any { it.min != null }) {
                    Text(tr("Line: average · band: min–max"), style = ListText.caption, color = palette.secondary)
                }
            }
        }
    }
    // One bar chart per unit: kWh next to litres would flatten one of them.
    val units = counters.map { entity(it).unit ?: "" }.distinct()
    for (u in units) {
        val title = tr(range.changePeriod.titleKey)
        ListSection(header = if (units.size > 1 && u.isNotEmpty()) "$title · $u" else title) {
            row {
                val inUnit = counters.filter { (entity(it).unit ?: "") == u }
                val series = inUnit.map { BarSeries(it, color(it), d.change[it].orEmpty()) }
                if (series.all { it.bars.isEmpty() }) noData() else Column(chartModifier) {
                    BarsChart(series, range.changePeriod.unit, range, d.start, d.end, zoom, selection, onSelect, valueText, short, 200.dp)
                }
            }
        }
    }
    for (id in climates) {
        val humidifier = entity(id).domain == "humidifier"
        val title = if (climates.size > 1 || entities.size > 1) label(id)
        else if (humidifier) tr("Humidity and humidifier") else tr("Temperature and heating")
        ListSection(header = title) {
            row {
                val s = d.climate[id]
                if (range == StatsRange.MONTH || range == StatsRange.YEAR) {
                    Text(tr("Detailed thermostat history only covers a few days – pick 24 hours or 7 days."), style = ListText.body.copy(fontSize = 16.sp), color = palette.secondary, modifier = Modifier.padding(vertical = 12.dp))
                } else if (s != null && !s.isEmpty) {
                    Column(chartModifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ClimateChart(s, d.start, d.end, unit = unit(id), selection = selection, onSelect = onSelect, zoom = zoom)
                        ClimateLegend(s, d.start, d.end)
                        if (range == StatsRange.WEEK) {
                            dailyHours(
                                if (s.humidity) tr("Running per day") else if (s.isCooling) tr("Cooling per day") else tr("Heating per day"),
                                listOf(id to days.map { it.first to s.activeSeconds(it.first, it.second) }), Color(s.activeColor()),
                            )
                        }
                    }
                } else noData()
            }
        }
    }
    if (timelines.isNotEmpty()) ListSection(header = tr("Status")) {
        row {
            val rows = timelines.filter { d.raw[it]?.isNotEmpty() == true }
            if (rows.isEmpty()) noData() else Column(chartModifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val spans = remember(d, rows) { rows.flatMap { TimelineMath.spans(entity(it), d.raw[it].orEmpty(), d.start, d.end, FormatStateStyle) } }
                TimelineChartView(rows.map { TimelineRow(it, label(it)) }, spans, d.start, d.end, selection = selection, onSelect = onSelect, zoom = zoom)
                val first = rows.mapNotNull { d.raw[it]?.firstOrNull()?.first }.minOrNull()
                if (first != null && StatsLogic.historyStartsLate(first, d.start, range)) {
                    Text(
                        tr("History from: %@", ChartText.time(com.istvanmakary.homatic.core.charts.TimeFormat.MONTH_DAY_HOUR_MINUTE, first)),
                        style = ListText.caption, color = palette.secondary,
                    )
                }
                val onOff = rows.filter { !Format.alwaysActiveDomains.contains(entity(it).domain) }
                if ((range == StatsRange.WEEK || range == StatsRange.MONTH) && onOff.isNotEmpty()) {
                    dailyHours(
                        tr("On time per day"),
                        onOff.map { id -> id to days.map { it.first to StatsLogic.activeSeconds(entity(id), d.raw[id].orEmpty(), it.first, it.second, d.end, FormatStateStyle) } },
                        if (onOff.size == 1) Format.domainColorWhenOn(entity(onOff[0]))?.color else null,
                    )
                }
            }
        }
    }
    ListSection(header = tr("Summary")) {
        for (id in ids) row { Summary(id, ids.size > 1, color(id), label(id), tiles(id, d, range, offset, kind(id), valueText, unit, zone)) }
    }
}

/** (title, value) tiles of one entity's summary. */
@Composable
private fun tiles(
    id: String, d: StatisticsData, range: StatsRange, offset: Int, kind: StatsKind, valueText: (String, Double) -> String,
    unit: (String) -> String, zone: ZoneId,
): List<Pair<String, String>> {
    val e = LocalStore.current.entity(id).value
    val out = ArrayList<Pair<String, String>>()
    if (offset == 0) out += tr("Now") to Format.tileSecondary(e)
    fun climateText(v: Double) = "${String.format(java.util.Locale.getDefault(), "%.1f", v)} ${unit(id)}"
    when (kind) {
        StatsKind.MEASUREMENT -> {
            val pts = d.meas[id].orEmpty()
            if (pts.isEmpty()) return out
            d.average[id]?.let { out += tr("Average") to valueText(id, it) }
            StatsLogic.measurementRange(pts)?.let { (lo, hi) -> out += tr("Min") to valueText(id, lo); out += tr("Max") to valueText(id, hi) }
        }
        StatsKind.COUNTER -> {
            val sum = StatsLogic.counterSummary(d.change[id].orEmpty(), range) ?: return out
            out += tr("Total") to valueText(id, sum.total)
            sum.dailyAverage?.let { out += tr("Daily average") to valueText(id, it) }
            sum.peak?.let { out += tr("Peak (%@)", ChartText.time(ChartTime.axisFormat(range.seconds), it.time)) to valueText(id, it.value) }
        }
        StatsKind.CLIMATE -> {
            val s = d.climate[id]
            if (s == null || s.isEmpty || !(range == StatsRange.DAY || range == StatsRange.WEEK)) return out
            val vals = s.measured.map { it.value }
            d.average[id]?.let { out += tr("Average") to climateText(it) }
            vals.minOrNull()?.let { out += tr("Min") to climateText(it) }
            vals.maxOrNull()?.let { out += tr("Max") to climateText(it) }
            val title = if (s.humidity) (if (s.isCooling) tr("Drying time") else tr("Humidifying time"))
            else if (s.isCooling) tr("Cooling time") else tr("Heating time")
            out += title to ChartTime.durationText(s.activeSeconds(d.start, d.end))
        }
        StatsKind.TIMELINE -> {
            val pts = d.raw[id]
            if (Format.alwaysActiveDomains.contains(e.domain) || pts.isNullOrEmpty()) return out
            out += tr("On time") to ChartTime.durationText(StatsLogic.activeSeconds(e, pts, d.start, d.end, d.end, FormatStateStyle))
            out += tr("Turn-ons") to "${StatsLogic.turnOns(e, pts, FormatStateStyle)}×"
        }
    }
    return out
}

/** Name (with several entities) and an adaptive grid of value / caption tiles. */
@Composable
private fun Summary(id: String, showName: Boolean, color: Color, name: String, tiles: List<Pair<String, String>>) {
    val palette = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showName) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(8.dp).background(color, CircleShape))
            Text(name, style = ListText.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = palette.primary)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = maxOf(1, ((maxWidth.value + 8) / (78 + 8)).toInt())
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in tiles.chunked(columns)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((t, v) in row) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(v, style = ListText.body.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(t, style = ListText.caption, color = palette.secondary, maxLines = 1)
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** The four-way range picker (segmented control). */
@Composable
private fun SegmentedRange(range: StatsRange, onPick: (StatsRange) -> Unit) {
    val palette = LocalPalette.current
    val colors = groupedColors()
    Row(Modifier.fillMaxWidth().height(32.dp).clip(RoundedCornerShape(9.dp)).background(colors.fill).padding(2.dp)) {
        for (r in StatsRange.entries) {
            val on = r == range
            Box(
                Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(7.dp))
                    .background(if (on) (if (palette.dark) Color(0xFF636366) else Color.White) else Color.Transparent)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onPick(r) },
                contentAlignment = Alignment.Center,
            ) { Text(r.title, style = ListText.caption.copy(fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal), color = palette.primary, maxLines = 1) }
        }
    }
}

/** Entity chips of a multi-entity screen: tap to hide / show a series (at least one stays). */
@Composable
private fun Chips(entities: List<EntityRef>, hidden: Set<String>, color: (String) -> Color, label: (String) -> String, onToggle: (String, Boolean) -> Unit) {
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (e in entities) {
            val on = e.id !in hidden
            val c = color(e.id)
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(if (on) c.copy(alpha = 0.15f) else palette.secondary.copy(alpha = 0.08f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onToggle(e.id, !on) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(8.dp).background(if (on) c else palette.secondary.copy(alpha = 0.4f), CircleShape))
                Text(label(e.id), style = ListText.caption, color = if (on) palette.primary else palette.secondary, maxLines = 1)
            }
        }
    }
}

private fun periodTitle(range: StatsRange, offset: Int, data: StatisticsData?): String {
    if (offset == 0) return tr("Last %@", range.title)
    val (start, end) = data?.let { it.start to it.end } ?: StatsLogic.window(range, offset, Clock.now())
    val f = StatsLogic.periodFormat(range)
    return "${ChartText.time(f, start)} – ${ChartText.time(f, end)}"
}

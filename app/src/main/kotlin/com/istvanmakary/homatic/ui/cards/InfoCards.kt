package com.istvanmakary.homatic.ui.cards

import com.istvanmakary.homatic.ui.common.tick
import com.istvanmakary.homatic.ui.common.confirm
import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.cards.AlarmPanel
import com.istvanmakary.homatic.core.cards.InfoCardsLogic
import com.istvanmakary.homatic.core.charts.ChartColors
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.format.HAColor
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalActionPending
import com.istvanmakary.homatic.ui.LocalDashboard
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.entityState
import com.istvanmakary.homatic.ui.icons.EntityIcon
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.color
import com.istvanmakary.homatic.ui.theme.glass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/** Info cards (iOS `InfoCards.swift`): sensor, distribution, clock, plant-status, statistic, iframe, map, entity-filter, alarm-panel. */
object InfoCards {
    val renderers: Map<String, CardRenderer> = mapOf(
        "sensor" to { c -> SensorCard(c) },
        "distribution" to { c -> DistributionCard(c) },
        "clock" to { c -> ClockCard(c) },
        "plant-status" to { c -> PlantStatusCard(c) },
        "statistic" to { c -> StatisticCard(c) },
        "iframe" to { c -> IframeCard(c) },
        "entity-filter" to { c -> EntityFilterCard(c) },
        "alarm-panel" to { c -> AlarmPanelCard(c) },
    )
}

private val accent get() = Theme.accent

/** sensor card: icon, name, big value; `graph: line` adds the last `hours_to_show` underneath. */
@Composable
private fun SensorCard(config: JSON) {
    val palette = LocalPalette.current
    val id = config["entity"].string ?: ""
    val e by entityState(id)
    val color = config["color"].string?.let(Format::namedColor)?.color ?: Format.stateColor(e)?.color ?: accent
    Card(Modifier.clip(Theme.cardShape)) {
        ActionArea(config, id) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(config["name"].string ?: e.name, style = Typo.tileName, color = palette.secondary, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    EntityIcon(config["icon"].string, e, palette.secondary)
                }
                Text(Format.stateText(e), style = Typo.bigValue, color = palette.primary)
                if (config["graph"].string == "line" && e.numericState != null) {
                    // Runs out to the card's edges (iOS `.padding(.horizontal, -12).padding(.bottom, -12)`).
                    SparkChartView(listOf(id to color), config["hours_to_show"].double ?: 24.0,
                        Modifier.layout12())
                }
            }
        }
    }
}

/** Grows the child 12 dp past the card padding on the left, right and bottom. */
private fun Modifier.layout12(): Modifier = this.then(Layout12)

private object Layout12 : androidx.compose.ui.layout.LayoutModifier {
    override fun androidx.compose.ui.layout.MeasureScope.measure(measurable: androidx.compose.ui.layout.Measurable, constraints: androidx.compose.ui.unit.Constraints): androidx.compose.ui.layout.MeasureResult {
        val pad = 12.dp.roundToPx()
        val p = measurable.measure(androidx.compose.ui.unit.Constraints.fixedWidth(constraints.maxWidth + 2 * pad).copy(minHeight = 0, maxHeight = constraints.maxHeight))
        return layout(constraints.maxWidth, maxOf(0, p.height - pad)) { p.place(-pad, 0) }
    }
    // Intrinsics must match the 12 dp bottom overhang, or a parent that sizes from them leaves a gap.
    override fun androidx.compose.ui.layout.IntrinsicMeasureScope.minIntrinsicHeight(measurable: androidx.compose.ui.layout.IntrinsicMeasurable, width: Int) =
        maxOf(0, measurable.minIntrinsicHeight(width + 24.dp.roundToPx()) - 12.dp.roundToPx())
    override fun androidx.compose.ui.layout.IntrinsicMeasureScope.maxIntrinsicHeight(measurable: androidx.compose.ui.layout.IntrinsicMeasurable, width: Int) =
        maxOf(0, measurable.maxIntrinsicHeight(width + 24.dp.roundToPx()) - 12.dp.roundToPx())
}

/**
 * distribution card: the entities' values as one segmented bar, legend underneath. Tapping a segment opens more-info,
 * tapping a legend item hides / shows its segment. More than 4 items collapse behind "More" unless `expand_legend`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DistributionCard(config: JSON) {
    val palette = LocalPalette.current
    val ctx = LocalDashboard.current
    val rawItems = config["entities"].array.orEmpty()
    val refs = entityList(config["entities"])
    val states by entitiesState(refs.map { it.first })
    var hidden by remember { mutableStateOf(setOf<String>()) }
    var expanded by remember { mutableStateOf(false) }

    class Item(val id: String, val name: String, val color: Color, val value: Double?, val text: String)
    val items = refs.mapIndexed { i, (id, name) ->
        val e = states.getOrNull(i)?.takeIf { it.id == id } ?: LocalStore.current.entity(id).value
        val custom = rawItems.getOrNull(i)?.get("color").string?.let { com.istvanmakary.homatic.core.charts.ChartColors.cssColor(it) }
        Item(id, name ?: e.name, Color(custom ?: ChartColors.paletteColor(i)), e.numericState?.let { maxOf(it, 0.0) }, Format.stateText(e))
    }
    val shown = items.filter { it.id !in hidden && (it.value ?: 0.0) > 0 }
    val collapsible = InfoCardsLogic.distributionCollapsible(config, items.size)
    val legend = if (collapsible && !expanded) items.take(4) else items
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            config["title"].string?.let { Text(it, style = Typo.cardTitle, color = palette.primary) }
            val fractions = InfoCardsLogic.distributionFractions(shown.map { it.value })
            BoxWithConstraints(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)).background(palette.separator)) {
                val usable = maxWidth - 2.dp * maxOf(shown.size - 1, 0)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    shown.forEachIndexed { i, it ->
                        Box(Modifier.width(usable * fractions[i].toFloat()).fillMaxSize().background(it.color)
                            .clickable(role = androidx.compose.ui.semantics.Role.Button) { ctx.moreInfoEntity = it.id })
                    }
                }
            }
            WrapRow(12.dp, 4.dp) {
                legend.forEach { it ->
                    val off = it.id in hidden
                    Row(
                        Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) { hidden = if (off) hidden - it.id else hidden + it.id },
                        horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(9.dp).let { m -> if (off) m.border(1.5.dp, it.color, CircleShape) else m.background(it.color, CircleShape) })
                        val a = if (off || it.value == null) 0.45f else 1f
                        Text(it.name, style = Typo.caption, color = palette.secondary.copy(alpha = palette.secondary.alpha * a), maxLines = 1,
                            textDecoration = if (off) TextDecoration.LineThrough else null)
                        Text(it.text, style = Typo.caption, color = palette.primary.copy(alpha = a), maxLines = 1)
                    }
                }
                if (collapsible) {
                    Text(if (expanded) tr("Less") else tr("More"), style = Typo.caption.copy(fontWeight = FontWeight.Medium), color = Theme.accent,
                        modifier = Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) { expanded = !expanded })
                }
            }
        }
    }
}

/** clock card: the time (and optionally seconds), local time zone or `time_zone`. */
@Composable
private fun ClockCard(config: JSON) {
    val palette = LocalPalette.current
    val size = config["clock_size"].string ?: "small"
    var now by remember { mutableStateOf(Clock.now()) }
    val still = LocalStillFrames.current
    if (!still) LaunchedEffect(Unit) { while (true) { delay(1000); now = Clock.now() } }
    Card {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            config["title"].string?.let { Text(it, style = Typo.caption, color = palette.secondary) }
            Text(InfoCardsLogic.clockText(config, now), color = palette.primary, textAlign = TextAlign.Center,
                style = Typo.bigValue.copy(fontSize = InfoCardsLogic.clockFontSize(size).sp, fontWeight = FontWeight.SemiBold, lineHeight = (InfoCardsLogic.clockFontSize(size) * 1.2).sp))
            if (InfoCardsLogic.clockShowsDate(config)) Text(InfoCardsLogic.clockDate(config, now), style = Typo.caption, color = palette.secondary)
        }
    }
}

/** plant-status card: the plant's state and its readings (moisture, temperature, …); a problem reading turns red. */
@Composable
private fun PlantStatusCard(config: JSON) {
    val palette = LocalPalette.current
    val id = config["entity"].string ?: ""
    val e by entityState(id)
    val ok = !InfoCardsLogic.plantHasProblem(e)
    val problem = e.attributes["problem"].string ?: ""
    val shown = InfoCardsLogic.plantReadings.filter { e.attributes[it.key] != null }
    val red = HAColor.red.color
    Card {
        ActionArea(config, id) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    InfoIconBadge(config["icon"].string ?: "mdi:flower", if (ok) HAColor.green.color else red, filled = true)
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(config["name"].string ?: e.name, style = Typo.tileName, color = palette.primary)
                        Text(Format.stateText(e), style = Typo.tileValue, color = palette.secondary)
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    shown.forEach { r ->
                        val bad = problem.contains(r.key)
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            MdiIcon(r.icon, if (bad) red else palette.secondary)
                            Text(InfoCardsLogic.plantReadingText(e, r), style = Typo.caption, color = if (bad) red else palette.primary, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/** statistic card: one long-term statistic (change / mean / min / max) over a calendar period, fixed period or rolling window. */
@Composable
private fun StatisticCard(config: JSON) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    val id = config["entity"].string ?: ""
    val e by entityState(id)
    val epoch by store.epoch.collectAsState()
    var value by remember { mutableStateOf<Double?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(epoch, config) {
        val type = config["stat_type"].string ?: "change"
        val (start, end) = InfoCardsLogic.statisticRange(config, Clock.now())
        val r = runCatching { store.statistics(listOf(id), start, end, InfoCardsLogic.statisticBucket(start, end), listOf(type)) }.getOrNull()
        if (r != null) value = InfoCardsLogic.statisticValue(type, r[id].orEmpty().mapNotNull { it.values[type] })
        loaded = true
    }
    Card {
        ActionArea(config, id) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(config["name"].string ?: e.name, style = Typo.tileName, color = palette.secondary, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    EntityIcon(config["icon"].string, e, palette.secondary)
                }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val v = value
                    Text(if (v != null) Format.numberText(v, "", InfoCardsLogic.statisticPrecision(v)) else if (loaded) "–" else " ",
                        style = Typo.bigValue, color = palette.primary)
                    (config["unit"].string ?: e.unit)?.let { Text(it, style = Typo.tileValue, color = palette.secondary, modifier = Modifier.padding(bottom = 2.dp)) }
                }
                Text(InfoCardsLogic.statisticPeriodText(config), style = Typo.caption, color = palette.secondary)
            }
        }
    }
}

/**
 * iframe card: a web page in a WebView (iOS `WebView`, non-persistent data store). Only http(s) addresses load, in the
 * card and on every navigation; the HA server's host gets the client certificate (mTLS), no other site does; cookies and
 * storage are wiped when the card leaves.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun IframeCard(config: JSON) {
    val palette = LocalPalette.current
    val url = InfoCardsLogic.iframeURL(config)
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = LocalStore.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val holder = remember { arrayOfNulls<WebView>(1) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            holder[0]?.let { w -> w.stopLoading(); w.destroy() }
            // Nothing of the page's session outlives the card (the HTTP cache may stay).
            android.webkit.CookieManager.getInstance().removeAllCookies(null)
            android.webkit.WebStorage.getInstance().deleteAllData()
        }
    }
    Column(Modifier.fillMaxWidth().glass(palette).clip(Theme.cardShape), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        config["title"].string?.let { Text(it, style = Typo.cardTitle, color = palette.primary, modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp)) }
        if (url != null) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        holder[0] = this
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.setSupportMultipleWindows(false)
                        settings.javaScriptCanOpenWindowsAutomatically = false
                        webViewClient = object : android.webkit.WebViewClient() {
                            // Only http(s) loads, also on redirects and links (no intent:, file:, ...).
                            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean =
                                !InfoCardsLogic.iframeAllowsScheme(request.url.scheme)

                            /** mTLS: the client certificate goes to HA's own host only. */
                            override fun onReceivedClientCertRequest(view: WebView, request: android.webkit.ClientCertRequest) {
                                if (!InfoCardsLogic.iframeAnswersCertificate(request.host, store.connection.baseURL.value?.host)) { request.cancel(); return }
                                val app = context.applicationContext as com.istvanmakary.homatic.HomaticApp
                                scope.launch {
                                    val kc = withContext(Dispatchers.IO) { app.clientCertificates.keyAndChain() }
                                    if (kc != null) request.proceed(kc.first, kc.second) else request.cancel()
                                }
                            }
                        }
                        loadUrl(url)
                    }
                },
                modifier = Modifier.fillMaxWidth().aspectRatio(InfoCardsLogic.iframeRatio(config).toFloat()),
            )
        } else {
            Text(tr("Invalid address"), style = Typo.caption, color = palette.secondary, modifier = Modifier.padding(12.dp))
        }
    }
}

/**
 * entity-filter: only the entities passing the filters, in `card` (entities by default). Filters: `conditions`
 * (state / numeric_state, all must hold) or legacy `state_filter` (any may match), per card or per entity.
 */
@Composable
private fun EntityFilterCard(config: JSON) {
    val store = LocalStore.current
    val items = config["entities"].array.orEmpty()
    val ids = items.mapNotNull { it.string ?: it["entity"].string }
    val states by entitiesState(ids)
    val shown = items.filter { InfoCardsLogic.filterPasses(it, config) { id -> states.firstOrNull { e -> e.id == id } ?: store.entity(id).value } }
    if (shown.isNotEmpty() || config["show_empty"].bool == true) CardView(InfoCardsLogic.filterWrapped(config, shown))
}

/** alarm-panel card: state header, optional number pad (`code_format: number`), arm / disarm buttons. */
@Composable
private fun AlarmPanelCard(config: JSON) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    val haptics = LocalHapticFeedback.current
    val id = config["entity"].string ?: ""
    val e by entityState(id)
    val slow by store.slow.collectAsState()
    var code by remember { mutableStateOf("") }
    val armed = e.state.startsWith("armed") || e.state == "triggered"
    val modes = config["states"].array?.mapNotNull { it.string } ?: listOf("arm_home", "arm_away")
    val needsCode = e.attributes["code_format"].string == "number"
    val color = AlarmPanel.color(e.state)?.let { Color(it) } ?: palette.secondary
    val capsule = RoundedCornerShape(50)

    @Composable
    fun GlassButton(title: String, minHeight: androidx.compose.ui.unit.Dp, modifier: Modifier, enabled: Boolean = true, style: androidx.compose.ui.text.TextStyle = Typo.tileName, onClick: () -> Unit) {
        Box(
            modifier.heightIn(min = minHeight).glass(palette, capsule).clip(capsule)
                .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Text(title, style = style, color = palette.primary.copy(alpha = if (enabled) 1f else 0.4f)) }
    }

    @Composable
    fun ActionButton(title: String, service: String, modifier: Modifier) =
        GlassButton(title, 36.dp, modifier, enabled = !e.isUnavailable) {
            store.perform("alarm_control_panel", service, e.id, if (code.isEmpty()) emptyMap() else mapOf("code" to com.istvanmakary.homatic.core.json(code)))
            code = ""
            haptics.confirm()
        }

    Card {
        CompositionLocalProvider(LocalActionPending provides (id in slow)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionArea(jsonOf("tap_action" to jsonOf("action" to "more-info")), id) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        InfoIconBadge(InfoCardsLogic.alarmIcon(e.state), color, filled = true)
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(config["name"].string ?: e.name, style = Typo.tileName, color = palette.primary)
                            Text(Format.stateWord(e.state), style = Typo.tileValue, color = color)
                        }
                    }
                }
                if (needsCode) {
                    Text(InfoCardsLogic.alarmCodeDots(code), color = palette.secondary, fontSize = 26.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "C")).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                row.forEach { k ->
                                    GlassButton(k, 40.dp, Modifier.weight(1f), style = Typo.cardTitle.copy(fontSize = 20.sp, fontWeight = FontWeight.Medium)) {
                                        haptics.tick()
                                        code = InfoCardsLogic.alarmKey(code, k)
                                    }
                                }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (armed) ActionButton(tr("Disarm"), "alarm_disarm", Modifier.weight(1f))
                    else modes.forEach { m -> ActionButton(AlarmPanel.label(m), "alarm_$m", Modifier.weight(1f)) }
                }
            }
        }
    }
}

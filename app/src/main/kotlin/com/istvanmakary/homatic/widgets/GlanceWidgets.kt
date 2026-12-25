package com.istvanmakary.homatic.widgets

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import com.istvanmakary.homatic.core.exposure.EntityCatalog
import com.istvanmakary.homatic.core.exposure.WidgetCapacity
import com.istvanmakary.homatic.core.exposure.WidgetItem
import com.istvanmakary.homatic.core.exposure.WidgetKind
import com.istvanmakary.homatic.core.exposure.WidgetSize
import com.istvanmakary.homatic.core.exposure.WidgetStatus
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.tr

/** What a widget draws: the entities picked for it (cache first, then fresh), and why the states may be stale. */
data class WidgetData(val items: List<WidgetItem>, val status: WidgetStatus)

/** Colours that follow the system's day / night (Glance can't read the app's own appearance setting). */
internal object WidgetColors {
    val surface = ColorProvider(day = Color(0xFFF3F4FD), night = Color(0xFF0E1A36))
    val primary = ColorProvider(day = Color(0xFF000000), night = Color(0xFFFFFFFF))
    val secondary = ColorProvider(day = Color(0x993C3C43), night = Color(0x99EBEBF5))
    val tileFill = ColorProvider(day = Color(0x0F000000), night = Color(0x14FFFFFF))
    val accent = ColorProvider(day = Color(0xFF3F6FE0), night = Color(0xFF739EFF))

    fun tint(argb: Int, alpha: Float) = ColorProvider(day = Color(argb).copy(alpha = alpha), night = Color(argb).copy(alpha = alpha))
}

/** The widget's colour for an item: its state colour, muted when off / unavailable / not turned on. */
internal fun WidgetItem.argb(lit: Boolean = true): Int {
    if (!enabled || !lit) return WidgetIcons.MUTED
    return state?.entity?.let { Format.stateColor(it)?.argb } ?: WidgetIcons.MUTED
}

private val SIZES = setOf(DpSize(110.dp, 110.dp), DpSize(220.dp, 110.dp), DpSize(220.dp, 220.dp))

private fun GlanceAppWidget.sizeOf(size: DpSize) = WidgetSize.of(size.width.value, size.height.value)

private suspend fun load(context: Context, kind: WidgetKind, id: GlanceId): WidgetData {
    val phone = Phone.of(context)
    val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
    val ids = WidgetConfig.get(context, appWidgetId).take(WidgetCapacity.maxPicked(kind))
    val catalog = phone.resolve(ids)
    val loaded = phone.load(ids)
    return WidgetData(phone.items(catalog, loaded), loaded.status)
}

/** Switches: 1 (small), 4 (medium), 8 (large) tiles; a tap toggles (scenes: runs) through the trampoline. */
class SwitchesWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(SIZES)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = load(context, WidgetKind.Switches, id)
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        provideContent { SwitchesContent(data, appWidgetId) }
    }
}

/** State: one entity, big; a tap opens it in the app. */
class StateWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(SIZES)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = load(context, WidgetKind.State, id)
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        provideContent { StateContent(data, appWidgetId) }
    }
}

/** States: several entities at a glance; a tap opens one in the app. */
class StatesWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(SIZES)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = load(context, WidgetKind.States, id)
        val appWidgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        provideContent { StatesContent(data, appWidgetId) }
    }
}

abstract class HomaticWidgetReceiver : GlanceAppWidgetReceiver() {
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        WidgetConfig.remove(context, appWidgetIds)
        super.onDeleted(context, appWidgetIds)
    }
}

class SwitchesWidgetReceiver : HomaticWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = SwitchesWidget() }
class StateWidgetReceiver : HomaticWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = StateWidget() }
class StatesWidgetReceiver : HomaticWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = StatesWidget() }

// MARK: - Content

@Composable
private fun Frame(onClick: Action? = null, content: @Composable () -> Unit) {
    Box(
        GlanceModifier.fillMaxSize().appWidgetBackground().background(WidgetColors.surface).cornerRadius(22.dp).padding(12.dp)
            .let { if (onClick != null) it.clickable(onClick) else it },
    ) { content() }
}

@Composable
private fun configure(appWidgetId: Int): Action {
    val context = LocalContext.current
    return actionStartActivity(
        Intent(context, WidgetConfigActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

@Composable
private fun Message(mdi: String, text: String) {
    val context = LocalContext.current
    Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
        Image(ImageProvider(WidgetIcons.glyph(context, mdi, 0xFF739EFF.toInt(), px(context, 24))), null, GlanceModifier.size(24.dp))
        Spacer(GlanceModifier.height(6.dp))
        Text(text, style = TextStyle(color = WidgetColors.secondary, fontSize = 12.sp, textAlign = TextAlign.Center))
    }
}

private fun px(context: Context, dp: Int) = (dp * context.resources.displayMetrics.density).toInt()

@Composable
private fun Disc(item: WidgetItem, dp: Int, lit: Boolean = true) {
    val context = LocalContext.current
    val color = item.argb(lit)
    Image(
        ImageProvider(WidgetIcons.disc(context, item.icon, color, px(context, dp), if (lit && item.enabled) 0.2f else 0.12f)),
        contentDescription = null, modifier = GlanceModifier.size(dp.dp),
    )
}

@Composable
private fun OfflineMark(status: WidgetStatus) {
    if (status != WidgetStatus.Offline) return
    val context = LocalContext.current
    Image(ImageProvider(WidgetIcons.glyph(context, "mdi:wifi-off", WidgetIcons.MUTED, px(context, 12))), tr("Offline – last known state"), GlanceModifier.size(12.dp))
}

/** The signed-out / empty messages shared by all three widgets; null when there is something to show. */
@Composable
private fun placeholder(data: WidgetData, appWidgetId: Int, pickText: String, mdi: String): Boolean {
    val context = LocalContext.current
    if (data.status == WidgetStatus.SignedOut) {
        Frame(actionStartActivity(PhoneIntents.openApp(context))) { Message("mdi:account-alert-outline", tr("Sign in to Homatic first.")) }
        return true
    }
    if (data.items.isEmpty()) {
        Frame(configure(appWidgetId)) { Message(mdi, pickText) }
        return true
    }
    return false
}

private fun pickDevices() = tr("Tap the widget to pick devices.")

@Composable
fun SwitchesContent(data: WidgetData, appWidgetId: Int) {
    if (placeholder(data, appWidgetId, pickDevices(), "mdi:view-grid-outline")) return
    val size = WidgetSize.of(LocalSize.current.width.value, LocalSize.current.height.value)
    val shown = data.items.take(WidgetCapacity.switches(size))
    Frame {
        Box(GlanceModifier.fillMaxSize()) {
            if (size == WidgetSize.Small) {
                SwitchTile(shown.first(), large = true)
            } else {
                Column(GlanceModifier.fillMaxSize(), verticalAlignment = if (shown.size <= 2) Alignment.CenterVertically else Alignment.Top) {
                    shown.chunked(2).forEachIndexed { r, row ->
                        if (r > 0) Spacer(GlanceModifier.height(8.dp))
                        Row(GlanceModifier.fillMaxWidth()) {
                            row.forEachIndexed { c, item ->
                                if (c > 0) Spacer(GlanceModifier.width(8.dp))
                                Box(GlanceModifier.defaultWeight()) { SwitchTile(item, large = false) }
                            }
                            if (row.size == 1) { Spacer(GlanceModifier.width(8.dp)); Box(GlanceModifier.defaultWeight()) {} }
                        }
                    }
                }
            }
            Box(GlanceModifier.fillMaxSize().padding(top = if (size == WidgetSize.Small) 0.dp else 8.dp, end = if (size == WidgetSize.Small) 0.dp else 10.dp), contentAlignment = Alignment.TopEnd) { OfflineMark(data.status) }
        }
    }
}

@Composable
private fun SwitchTile(item: WidgetItem, large: Boolean) {
    val context = LocalContext.current
    val on = item.isOn || (item.isAction && !item.isUnavailable)
    val tinted = on && item.state?.entity?.let { Format.tintsCard(it) } == true
    val faded = (item.isUnavailable && item.state != null) || !item.enabled
    val nameColor = if (faded) WidgetColors.secondary else WidgetColors.primary
    // Disabled entities do nothing; everything else goes through the trampoline (authentication for locks and covers).
    val click: Action? = if (item.enabled) actionStartActivity(PhoneIntents.action(context, item.id, "widget")) else null
    var m = GlanceModifier.fillMaxWidth()
    if (large) m = GlanceModifier.fillMaxSize()
    else m = m.background(if (tinted) WidgetColors.tint(item.argb(), 0.18f) else WidgetColors.tileFill).cornerRadius(14.dp).padding(8.dp)
    if (click != null) m = m.clickable(click)
    if (large) {
        Column(m) {
            Disc(item, 44, on)
            Spacer(GlanceModifier.defaultWeight())
            Text(item.name, maxLines = 3, style = TextStyle(color = nameColor, fontSize = 14.sp, fontWeight = FontWeight.Medium))
            Text(item.switchSecondary, maxLines = 1, style = TextStyle(color = WidgetColors.secondary, fontSize = 11.sp))
        }
    } else {
        Row(m, verticalAlignment = Alignment.CenterVertically) {
            Disc(item, 30, on)
            Spacer(GlanceModifier.width(8.dp))
            Column(GlanceModifier.defaultWeight()) {
                Text(item.name, maxLines = 1, style = TextStyle(color = nameColor, fontSize = 12.sp, fontWeight = FontWeight.Medium))
                Text(item.switchSecondary, maxLines = 1, style = TextStyle(color = WidgetColors.secondary, fontSize = 10.sp))
            }
        }
    }
}

@Composable
fun StateContent(data: WidgetData, appWidgetId: Int) {
    if (placeholder(data, appWidgetId, tr("Tap the widget to pick a device."), "mdi:gauge")) return
    val context = LocalContext.current
    val item = data.items.first()
    val size = WidgetSize.of(LocalSize.current.width.value, LocalSize.current.height.value)
    val e = item.state?.entity
    Frame(if (item.enabled) actionStartActivity(PhoneIntents.open(context, item.id)) else null) {
        Column(GlanceModifier.fillMaxSize()) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Disc(item, 36)
                Spacer(GlanceModifier.defaultWeight())
                OfflineMark(data.status)
            }
            Spacer(GlanceModifier.defaultWeight())
            Text(item.valueText, maxLines = 1, style = TextStyle(color = WidgetColors.primary, fontSize = fitSp(item.valueText, if (size == WidgetSize.Small) 28 else 34, if (size == WidgetSize.Small) 136 else 296).sp, fontWeight = FontWeight.Bold))
            Text(item.name, maxLines = if (size == WidgetSize.Small) 2 else 1, style = TextStyle(color = WidgetColors.secondary, fontSize = 13.sp, fontWeight = FontWeight.Medium))
            if (size != WidgetSize.Small && e != null && e.lastChanged.toEpochMilli() > 0) {
                Text(Format.relative(e.lastChanged), maxLines = 1, style = TextStyle(color = WidgetColors.secondary, fontSize = 11.sp))
            }
        }
    }
}

@Composable
fun StatesContent(data: WidgetData, appWidgetId: Int) {
    if (placeholder(data, appWidgetId, pickDevices(), "mdi:format-list-bulleted")) return
    val context = LocalContext.current
    val size = WidgetSize.of(LocalSize.current.width.value, LocalSize.current.height.value)
    val shown = data.items.take(WidgetCapacity.states(size))
    // Small can't hold several links: the whole widget opens the first entity.
    Frame(if (size == WidgetSize.Small) actionStartActivity(PhoneIntents.open(context, shown.first().id)) else null) {
        Box(GlanceModifier.fillMaxSize()) {
            when (size) {
                WidgetSize.Small -> Column(GlanceModifier.fillMaxSize()) {
                    shown.forEachIndexed { i, item ->
                        if (i > 0) Spacer(GlanceModifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Disc(item, 22)
                            Spacer(GlanceModifier.width(6.dp))
                            Text(item.name, maxLines = 1, style = TextStyle(color = WidgetColors.secondary, fontSize = 11.sp, fontWeight = FontWeight.Medium))
                        }
                        Text(item.valueText, maxLines = 1, style = TextStyle(color = WidgetColors.primary, fontSize = fitSp(item.valueText, 20, 136).sp, fontWeight = FontWeight.Bold))
                    }
                }
                WidgetSize.Medium -> Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    shown.chunked(2).forEachIndexed { r, row ->
                        if (r > 0) Spacer(GlanceModifier.height(8.dp))
                        Row(GlanceModifier.fillMaxWidth()) {
                            row.forEachIndexed { c, item ->
                                if (c > 0) Spacer(GlanceModifier.width(8.dp))
                                Row(
                                    GlanceModifier.defaultWeight().background(WidgetColors.tileFill).cornerRadius(14.dp).padding(horizontal = 8.dp, vertical = 6.dp)
                                        .let { if (item.enabled) it.clickable(actionStartActivity(PhoneIntents.open(context, item.id))) else it },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Disc(item, 28)
                                    Spacer(GlanceModifier.width(8.dp))
                                    Column {
                                        Text(item.valueText, maxLines = 1, style = TextStyle(color = WidgetColors.primary, fontSize = fitSp(item.valueText, 15, 92).sp, fontWeight = FontWeight.Bold))
                                        Text(item.name, maxLines = 1, style = TextStyle(color = WidgetColors.secondary, fontSize = 10.sp))
                                    }
                                }
                            }
                            if (row.size == 1) { Spacer(GlanceModifier.width(8.dp)); Box(GlanceModifier.defaultWeight()) {} }
                        }
                    }
                }
                WidgetSize.Large -> Column(GlanceModifier.fillMaxSize()) {
                    shown.forEach { item ->
                        Row(
                            GlanceModifier.fillMaxWidth().padding(vertical = 6.dp)
                                .let { if (item.enabled) it.clickable(actionStartActivity(PhoneIntents.open(context, item.id))) else it },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Disc(item, 30)
                            Spacer(GlanceModifier.width(10.dp))
                            Text(item.name, maxLines = 1, modifier = GlanceModifier.defaultWeight(), style = TextStyle(color = if (item.enabled) WidgetColors.primary else WidgetColors.secondary, fontSize = 14.sp, fontWeight = FontWeight.Medium))
                            Spacer(GlanceModifier.width(8.dp))
                            Text(item.valueText, maxLines = 1, style = TextStyle(color = if (item.enabled) WidgetColors.primary else WidgetColors.secondary, fontSize = 14.sp, fontWeight = FontWeight.Bold))
                        }
                    }
                }
            }
            Box(GlanceModifier.fillMaxSize().padding(top = if (size == WidgetSize.Small) 0.dp else 8.dp, end = if (size == WidgetSize.Small) 0.dp else 10.dp), contentAlignment = Alignment.TopEnd) { OfflineMark(data.status) }
        }
    }
}

/** Resolved catalog items for the picker's preview (kept here so the config activity and widgets agree). */
internal fun resolved(context: Context, ids: List<String>): List<EntityCatalog.Item> = Phone.of(context).resolve(ids)

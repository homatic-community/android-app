package com.istvanmakary.homatic.widgets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.exposure.WidgetCapacity
import com.istvanmakary.homatic.core.exposure.WidgetItem
import com.istvanmakary.homatic.core.exposure.WidgetSize
import com.istvanmakary.homatic.core.exposure.WidgetStatus
import com.istvanmakary.homatic.core.format.EntityActivityState
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import java.time.Duration

/**
 * The widgets' content in plain Compose, same structure as the Glance layouts in `GlanceWidgets.kt`. Glance renders
 * to RemoteViews, which Roborazzi can't draw on the JVM, so the gallery shots (iOS `widget` stories) are made from this
 * and not from the real widget. Keep the two in step when a layout changes.
 */
object WidgetPreview {
    /** The frame size of a size class (a 2×2, 4×2 and 4×4 cell on a 390 dp phone). */
    fun frame(size: WidgetSize): Pair<Dp, Dp> = when (size) {
        WidgetSize.Small -> 160.dp to 160.dp
        WidgetSize.Medium -> 320.dp to 160.dp
        WidgetSize.Large -> 320.dp to 320.dp
    }
}

/** A value's font size shrunk (never below 11sp) so `text` fits `widthDp` on one line; short values keep `base`. */
internal fun fitSp(text: String, base: Int, widthDp: Int): Int {
    val needed = text.length * base * 0.56f
    return if (needed <= widthDp) base else (base * widthDp / needed).toInt().coerceIn(11, base)
}

/** The Glance colours in Compose: the app's Material scheme stands in for the fallback `GlanceTheme` (a phone without Material You). */
@Composable
private fun primary() = MaterialTheme.colorScheme.onSurface
@Composable
private fun secondary() = MaterialTheme.colorScheme.onSurfaceVariant
@Composable
private fun tileFill() = MaterialTheme.colorScheme.surfaceVariant

/** The widget background: the scheme's surface (the Glance fallback's `widgetBackground`). */
private val WidgetSurface: Color @Composable get() = if (LocalPalette.current.dark) Color(0xFF0E1A36) else Color(0xFFF3F4FD)

/** A widget on its surface at `size`. */
@Composable
fun WidgetFrame(size: WidgetSize, content: @Composable () -> Unit) {
    val (w, h) = WidgetPreview.frame(size)
    Box(Modifier.width(w).height(h).clip(RoundedCornerShape(22.dp)).background(WidgetSurface).padding(12.dp)) { content() }
}

@Composable
private fun Disc(item: WidgetItem, size: Dp, lit: Boolean = true) {
    val color = Color(item.argb(lit))
    Box(Modifier.size(size).clip(CircleShape).background(color.copy(alpha = if (lit && item.enabled) 0.2f else 0.12f)), contentAlignment = Alignment.Center) {
        MdiIcon(item.icon, color, size * 0.58f)
    }
}

@Composable
private fun OfflineMark(status: WidgetStatus) {
    if (status == WidgetStatus.Offline) MdiIcon("mdi:wifi-off", Color(WidgetIcons.MUTED), 12.dp)
}

@Composable
private fun Message(mdi: String, text: String) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        MdiIcon(mdi, MaterialTheme.colorScheme.primary, 24.dp)
        Spacer(Modifier.height(6.dp))
        Text(text, style = TextStyle(fontSize = 12.sp), color = secondary(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** True when it drew the signed-out / empty message instead. */
@Composable
private fun Placeholder(items: List<WidgetItem>, status: WidgetStatus, mdi: String, text: String): Boolean {
    if (status == WidgetStatus.SignedOut) { Message("mdi:account-alert-outline", tr("Sign in to Homatic first.")); return true }
    if (items.isEmpty()) { Message(mdi, text); return true }
    return false
}

@Composable
fun SwitchesPreview(items: List<WidgetItem>, size: WidgetSize, status: WidgetStatus) = WidgetFrame(size) {
    if (Placeholder(items, status, "mdi:view-grid-outline", tr("Tap the widget to pick devices."))) return@WidgetFrame
    val shown = items.take(WidgetCapacity.switches(size))
    Box(Modifier.fillMaxSize()) {
        if (size == WidgetSize.Small) SwitchTile(shown.first(), large = true)
        else Column(Modifier.fillMaxSize(), verticalArrangement = if (shown.size <= 2) Arrangement.Center else Arrangement.Top) {
            shown.chunked(2).forEachIndexed { r, row ->
                if (r > 0) Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth()) {
                    row.forEachIndexed { c, item ->
                        if (c > 0) Spacer(Modifier.width(8.dp))
                        Box(Modifier.weight(1f)) { SwitchTile(item, large = false) }
                    }
                    if (row.size == 1) { Spacer(Modifier.width(8.dp)); Box(Modifier.weight(1f)) {} }
                }
            }
        }
        Box(Modifier.fillMaxSize().padding(top = if (size == WidgetSize.Small) 0.dp else 8.dp, end = if (size == WidgetSize.Small) 0.dp else 10.dp), contentAlignment = Alignment.TopEnd) { OfflineMark(status) }
    }
}

@Composable
private fun SwitchTile(item: WidgetItem, large: Boolean) {
    val on = item.isOn || (item.isAction && !item.isUnavailable)
    val tinted = on && item.state?.entity?.let { Format.tintsCard(it) } == true
    val faded = (item.isUnavailable && item.state != null) || !item.enabled
    val nameColor = if (faded) secondary() else primary()
    if (large) {
        Column(Modifier.fillMaxSize()) {
            Disc(item, 44.dp, on)
            Spacer(Modifier.weight(1f))
            Text(item.name, maxLines = 3, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = nameColor)
            Text(item.switchSecondary, maxLines = 1, style = TextStyle(fontSize = 11.sp), color = secondary())
        }
    } else {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (tinted) Color(item.argb()).copy(alpha = 0.18f) else tileFill()).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Disc(item, 30.dp, on)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = nameColor)
                Text(item.switchSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 10.sp), color = secondary())
            }
        }
    }
}

@Composable
fun StatePreview(item: WidgetItem?, size: WidgetSize, status: WidgetStatus) = WidgetFrame(size) {
    if (Placeholder(listOfNotNull(item), status, "mdi:gauge", tr("Tap the widget to pick a device."))) return@WidgetFrame
    val it = item!!
    val e = it.state?.entity
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Disc(it, 36.dp)
            Spacer(Modifier.weight(1f))
            OfflineMark(status)
        }
        Spacer(Modifier.weight(1f))
        Text(it.valueText, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = fitSp(it.valueText, if (size == WidgetSize.Small) 28 else 34, if (size == WidgetSize.Small) 136 else 296).sp, fontWeight = FontWeight.Bold), color = primary())
        Text(it.name, maxLines = if (size == WidgetSize.Small) 2 else 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium), color = secondary())
        if (size != WidgetSize.Small && e != null && e.lastChanged.toEpochMilli() > 0) {
            Text(Format.relative(e.lastChanged), maxLines = 1, style = TextStyle(fontSize = 11.sp), color = secondary())
        }
    }
}

@Composable
fun StatesPreview(items: List<WidgetItem>, size: WidgetSize, status: WidgetStatus) = WidgetFrame(size) {
    if (Placeholder(items, status, "mdi:format-list-bulleted", tr("Tap the widget to pick devices."))) return@WidgetFrame
    val shown = items.take(WidgetCapacity.states(size))
    Box(Modifier.fillMaxSize()) {
        when (size) {
            WidgetSize.Small -> Column(Modifier.fillMaxSize()) {
                shown.forEachIndexed { i, item ->
                    if (i > 0) Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Disc(item, 22.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium), color = secondary())
                    }
                    Text(item.valueText, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = fitSp(item.valueText, 20, 136).sp, fontWeight = FontWeight.Bold), color = primary())
                }
            }
            WidgetSize.Medium -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                shown.chunked(2).forEachIndexed { r, row ->
                    if (r > 0) Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth()) {
                        row.forEachIndexed { c, item ->
                            if (c > 0) Spacer(Modifier.width(8.dp))
                            Row(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(tileFill()).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Disc(item, 28.dp)
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(item.valueText, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = fitSp(item.valueText, 15, 92).sp, fontWeight = FontWeight.Bold), color = primary())
                                    Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 10.sp), color = secondary())
                                }
                            }
                        }
                        if (row.size == 1) { Spacer(Modifier.width(8.dp)); Box(Modifier.weight(1f)) {} }
                    }
                }
            }
            WidgetSize.Large -> Column(Modifier.fillMaxSize()) {
                shown.forEach { item ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Disc(item, 30.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = if (item.enabled) primary() else secondary())
                        Spacer(Modifier.width(8.dp))
                        Text(item.valueText, maxLines = 1, style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold), color = if (item.enabled) primary() else secondary())
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize().padding(top = if (size == WidgetSize.Small) 0.dp else 8.dp, end = if (size == WidgetSize.Small) 0.dp else 10.dp), contentAlignment = Alignment.TopEnd) { OfflineMark(status) }
    }
}

/** The "follow" notification's content (iOS Live Activity banner): icon, name, state, progress bar or countdown. */
@Composable
fun FollowPreview(name: String, state: EntityActivityState) {
    val dark = LocalPalette.current.dark
    val color = if (state.active) Theme.accent else secondary()
    Column(
        Modifier.width(360.dp).clip(RoundedCornerShape(22.dp)).background(if (dark) Color(0xFF1B2540) else Color(0xFFFFFFFF)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(color.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) { MdiIcon(state.symbol, color, 22.dp) }
            Column(Modifier.weight(1f)) {
                Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = primary())
                Text(state.stateText, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 15.sp), color = secondary())
            }
            state.endDate?.let { end ->
                val left = Duration.between(Clock.now(), end).seconds.coerceAtLeast(0)
                Text(
                    if (left >= 3600) "%d:%02d:%02d".format(left / 3600, left / 60 % 60, left % 60) else "%d:%02d".format(left / 60, left % 60),
                    style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold), color = primary(),
                )
            }
        }
        state.detail?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = TextStyle(fontSize = 13.sp), color = secondary()) }
        state.progress?.let {
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Theme.accent.copy(alpha = 0.2f))) {
                Box(Modifier.fillMaxWidth(it.toFloat().coerceIn(0f, 1f)).fillMaxSize().background(Theme.accent))
            }
        }
    }
}

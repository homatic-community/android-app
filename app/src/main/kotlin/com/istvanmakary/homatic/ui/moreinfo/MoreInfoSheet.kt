package com.istvanmakary.homatic.ui.moreinfo

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.charts.EntityRef
import com.istvanmakary.homatic.core.charts.StatsRange
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.moreinfo.EntityLogbook
import com.istvanmakary.homatic.core.moreinfo.MoreInfo
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalActionPending
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.camera.CameraFeed
import com.istvanmakary.homatic.ui.cards.TileIcon
import com.istvanmakary.homatic.ui.charts.ClimateHistoryChart
import com.istvanmakary.homatic.ui.charts.HistoryChart
import com.istvanmakary.homatic.ui.common.SheetMotion
import com.istvanmakary.homatic.ui.common.sheetStretch
import com.istvanmakary.homatic.ui.entityState
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.statistics.StatisticsDialog
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.color

/**
 * The more-info sheet (iOS `MoreInfoSheet` in a sheet): half height, drag up for full; opens on a spring and stretches
 * when pulled past full height. A camera in landscape is just
 * the picture, edge to edge, in a full-screen dialog. Wire with
 * `MoreInfoPresenter = { id, icon, dismiss -> MoreInfoSheet(id, icon, dismiss) }`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoreInfoSheet(entityID: String, icon: String?, onDismiss: () -> Unit) {
    val e by entityState(entityID)
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    if (e.domain == "camera" && landscape) {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            HideSystemBars()
            com.istvanmakary.homatic.ui.common.ToastAbove(Modifier.fillMaxSize()) { MoreInfoContent(entityID, icon, Modifier.fillMaxSize()) }
        }
    } else {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = false)
        SheetMotion {
            ModalBottomSheet(
                onDismissRequest = onDismiss, sheetState = sheet, modifier = Modifier.sheetStretch(sheet),
                containerColor = com.istvanmakary.homatic.ui.common.translucentSheetColor(),
            ) {
                com.istvanmakary.homatic.ui.common.BlurBehindSheet()
                com.istvanmakary.homatic.ui.common.ToastAbove(Modifier.fillMaxHeight()) { MoreInfoContent(entityID, icon, Modifier.fillMaxHeight(), pageBackground = false) }
            }
        }
    }
}

/** iOS statusBarHidden + persistentSystemOverlays(.hidden): immersive, the bars come back with a swipe from the edge. */
@Composable
private fun HideSystemBars() {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(view) {
        val window = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        val controller = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }
}

/**
 * The sheet's content, without the modal: title, state header, the domain's controls, history, logbook, attributes.
 * A camera in a short, wide box (a phone turned sideways) shows only its picture.
 */
@Composable
fun MoreInfoContent(entityID: String, icon: String?, modifier: Modifier = Modifier, pageBackground: Boolean = true) {
    val e by entityState(entityID)
    val colors = groupedColors()
    // In the translucent sheet the sheet itself is the background (pageBackground = false).
    BoxWithConstraints(modifier.fillMaxWidth().then(if (pageBackground) Modifier.background(colors.page) else Modifier)) {
        if (e.domain == "camera" && maxWidth > maxHeight && maxHeight < 500.dp) {
            Box(Modifier.fillMaxSize().background(Color.Black)) { CameraFeed(e.id, contain = true, live = true, modifier = Modifier.fillMaxSize()) }
        } else {
            Details(e, icon)
        }
    }
}

@Composable
private fun Details(e: Entity, icon: String?) {
    val store = LocalStore.current
    val palette = LocalPalette.current
    val epoch by store.epoch.collectAsState()
    val slow by store.slow.collectAsState()
    val logbook = remember(e.id) { LogbookModel() }
    var statistics by remember { mutableStateOf(false) }
    // Reload on every new state (and reconnect) so the newest change shows up at the top.
    LaunchedEffect(MoreInfo.logbookKey(e, epoch)) {
        if (MoreInfo.showsLogbook(e)) logbook.load(store, e.id, EntityLogbook.HOURS)
    }
    CompositionLocalProvider(LocalActionPending provides (e.id in slow)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            StateHeader(e, icon)
            if (e.domain == "camera") CameraHeader(e)
            MoreInfoControls(e)
            val link: @Composable SectionScope.() -> Unit = { item(dividerInset = 56.dp) { StatisticsLink { statistics = true } } }
            when (MoreInfo.historySection(e)) {
                MoreInfo.HistorySection.CLIMATE -> ListSection(header = tr("History (24 hours)")) {
                    row { ClimateHistoryChart(e.id, 24.0, Modifier.padding(vertical = 4.dp), humidity = e.domain == "humidifier") }
                    link()
                }
                MoreInfo.HistorySection.LINE -> ListSection(header = tr("History (24 hours)")) {
                    row { HistoryChart(listOf(EntityRef(e.id, null)), 24.0, Modifier.padding(vertical = 4.dp)) }
                    link()
                }
                MoreInfo.HistorySection.STATISTICS_ONLY -> ListSection { link() }
                MoreInfo.HistorySection.NONE -> {}
            }
            if (MoreInfo.showsLogbook(e)) EntityLogbookSections(e, logbook)
            // iOS "Follow in Live Activity" → an ongoing notification. Existing entities only; not in gallery shots (Live
            // Activities are off in the iOS gallery runs, so its baselines have no such section either).
            if (e.exists && !com.istvanmakary.homatic.ui.LocalStillFrames.current) {
                ListSection { row { com.istvanmakary.homatic.widgets.FollowRow(e) } }
            }
            ListSection(header = tr("Attributes")) {
                for ((k, v) in MoreInfo.attributeRows(e)) row { ValueRow(k, v) }
                row { ValueRow(tr("Entity"), e.id) }
            }
            Spacer(Modifier.height(40.dp))
        }
    }
    if (statistics) StatisticsDialog(null, listOf(EntityRef(e.id, null)), StatsRange.DAY) { statistics = false }
}

/** One Material header row: tonal icon circle, name, and below it the state text with "Last changed". */
@Composable
private fun StateHeader(e: Entity, icon: String?) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TileIcon(icon, e, Format.stateColor(e)?.color, size = 48.dp)
        Column(Modifier.weight(1f)) {
            Text(e.name, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val state = if (e.domain == "camera") "" else Format.tileSecondary(e)
            val changed = tr("Last changed: %@", Format.relative(e.lastChanged))
            Text(if (state.isEmpty()) changed else "$state · $changed", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The live picture with the hint to turn the phone for full screen. */
@Composable
private fun CameraHeader(e: Entity) {
    val palette = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(horizontal = ListMargin).padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
            CameraFeed(e.id, contain = true, live = true, modifier = Modifier.fillMaxSize())
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MdiIcon("mdi:phone-rotate-landscape", MaterialTheme.colorScheme.onSurfaceVariant, 20.dp)
            Text(tr("Turn the phone for full screen"), style = ListText.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "Statistics >" row opening the statistics screen. */
@Composable
private fun StatisticsLink(onClick: () -> Unit) {
    ListItem(
        leadingContent = { MdiIcon("mdi:chart-line-variant", MaterialTheme.colorScheme.primary, 24.dp) },
        headlineContent = { Text(tr("Statistics")) },
        trailingContent = { MdiIcon("mdi:chevron-right", MaterialTheme.colorScheme.onSurfaceVariant, 22.dp) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}

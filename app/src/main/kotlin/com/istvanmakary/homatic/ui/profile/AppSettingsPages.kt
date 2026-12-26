package com.istvanmakary.homatic.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.istvanmakary.homatic.AppSettings
import com.istvanmakary.homatic.core.DashboardInfo
import com.istvanmakary.homatic.core.DashboardOrder
import com.istvanmakary.homatic.core.lovelace.DashboardCompatibility
import com.istvanmakary.homatic.core.onboarding.Onboarding
import com.istvanmakary.homatic.core.profile.AppLanguage
import com.istvanmakary.homatic.core.profile.TextSize
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.onboarding.DashboardOrderRow
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import kotlin.math.roundToInt

/** Display name of an appearance choice (iOS `Appearance.title`). */
fun AppSettings.Appearance.title(): String = when (this) {
    AppSettings.Appearance.dark -> tr("Dark")
    AppSettings.Appearance.light -> tr("Light")
    AppSettings.Appearance.system -> tr("System")
}

/** Profile → Appearance: dark / light / system as a check-mark list, then the in-app text size. */
@Composable
fun AppearancePage(
    appearance: AppSettings.Appearance,
    textSize: TextSize,
    onAppearance: (AppSettings.Appearance) -> Unit,
    onTextSize: (TextSize) -> Unit,
    onBack: (() -> Unit)?,
) {
    ProfilePage(tr("Appearance"), onBack) {
        ProfileSection {
            AppSettings.Appearance.entries.forEachIndexed { i, a ->
                if (i > 0) RowDivider()
                ChoiceRow(a.title(), a == appearance) { onAppearance(a) }
            }
        }
        ProfileSection(header = tr("Text size"), footer = tr("A smaller size fits more on the dashboard. System follows the Android font size.")) {
            TextSize.entries.forEachIndexed { i, t ->
                if (i > 0) RowDivider()
                ChoiceRow(t.title, t == textSize) { onTextSize(t) }
            }
        }
    }
}

/**
 * Profile → Language: system / a fixed language. With per-app language (Android 13+) it applies at once; before that
 * the page only points to the system language settings (`onOpenSystem`).
 */
@Composable
fun LanguagePage(
    language: AppLanguage,
    perAppSupported: Boolean,
    onLanguage: (AppLanguage) -> Unit,
    onOpenSystem: () -> Unit,
    onBack: (() -> Unit)?,
) {
    ProfilePage(tr("Language"), onBack) {
        if (perAppSupported) {
            ProfileSection {
                AppLanguage.entries.forEachIndexed { i, l ->
                    if (i > 0) RowDivider()
                    ChoiceRow(l.title, l == language) { onLanguage(l) }
                }
            }
        } else {
            ProfileSection(footer = tr("A language just for this app needs Android 13 or newer. Change the system language in the Android settings.")) {
                ProfileRow(tr("Open system settings"), icon = "translate", titleColor = MaterialTheme.colorScheme.primary, onClick = onOpenSystem)
            }
        }
    }
}

/**
 * Profile → Tab bar: the dashboard order, by dragging (the same list as the onboarding's last step; stored only on this
 * device, [AppSettings.dashboardOrder]). The iOS 26 "shrink while scrolling" switch has no Android counterpart.
 * `reports`: null while the configs load.
 */
@Composable
fun DashboardOrderPage(
    dashboards: List<DashboardInfo>,
    order: String,
    reports: Map<String, DashboardCompatibility.Report>?,
    onOrder: (String) -> Unit,
    onBack: (() -> Unit)?,
    onDropped: () -> Unit = {},
) {
    val ordered = DashboardOrder.apply(dashboards, order)
    val tabIDs = DashboardOrder.tabs(ordered).map { it.id }.toSet()
    ProfilePage(tr("Tab bar"), onBack) {
        ProfileSection(
            header = tr("Dashboard order"),
            footer = tr("The first %lld dashboards (shown in the HA sidebar) go to the tab bar, the rest under Profile. The order is stored only on this device; nothing changes in HA.", 4),
        ) {
            ReorderColumn(ordered, { it.id }, { from, to -> onOrder(Onboarding.moved(ordered, from, to)) }, onDropped) { d, handle ->
                DashboardOrderRow(d, d.id in tabIDs, reports, handle)
            }
        }
        if (order.isNotEmpty()) ProfileSection {
            ProfileRow(tr("Reset to HA order"), titleColor = MaterialTheme.colorScheme.primary, onClick = { onOrder("") })
        }
    }
}

/**
 * A column whose rows can be dragged by their `handle`; the neighbour's measured height decides when two rows swap.
 * (Same mechanism as the onboarding's order list, whose version is private to that file.)
 */
@Composable
private fun <T> ReorderColumn(items: List<T>, key: (T) -> String, onMove: (Int, Int) -> Unit, onDropped: () -> Unit, row: @Composable (T, Modifier) -> Unit) {
    val heights = remember { mutableStateMapOf<String, Int>() }
    var dragging by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val currentItems by rememberUpdatedState(items)
    val currentMove by rememberUpdatedState(onMove)
    val currentDropped by rememberUpdatedState(onDropped)
    // Whether the drag in progress moved its row: the drop reports one move (iOS onMove), not every swap.
    var moved by remember { mutableStateOf(false) }
    Column {
        items.forEach { item ->
            val id = key(item)
            androidx.compose.runtime.key(id) {
                val handle = Modifier.pointerInput(id) {
                    detectDragGestures(
                        onDragStart = { dragging = id; offset = 0f; moved = false },
                        onDragEnd = { dragging = null; offset = 0f; if (moved) currentDropped() },
                        onDragCancel = { dragging = null; offset = 0f },
                    ) { change, amount ->
                        change.consume()
                        offset += amount.y
                        val list = currentItems
                        val i = list.indexOfFirst { key(it) == id }
                        val mine = heights[id] ?: return@detectDragGestures
                        val down = list.getOrNull(i + 1)?.let { heights[key(it)] }
                        val up = list.getOrNull(i - 1)?.let { heights[key(it)] }
                        if (down != null && offset > (mine + down) / 2f) { currentMove(i, i + 1); offset -= down; moved = true }
                        else if (up != null && offset < -(mine + up) / 2f) { currentMove(i, i - 1); offset += up; moved = true }
                    }
                }
                val lifted = dragging == id
                Box(
                    Modifier.fillMaxWidth().onSizeChanged { heights[id] = it.height }
                        .zIndex(if (lifted) 1f else 0f)
                        .offset { IntOffset(0, if (lifted) offset.roundToInt() else 0) }
                        .then(if (lifted) Modifier.shadow(8.dp, RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp)) else Modifier),
                ) { row(item, handle) }
            }
        }
    }
}

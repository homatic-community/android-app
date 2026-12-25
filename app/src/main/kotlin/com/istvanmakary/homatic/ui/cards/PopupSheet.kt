package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import com.istvanmakary.homatic.ui.common.SheetMotion
import com.istvanmakary.homatic.ui.common.sheetStretch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.LocalDashboard
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo

/**
 * Bubble Card pop-up as a native sheet (iOS `PopupSheet`): half height, drag up for full; the pop-up's `name` as the
 * title, its `cards` stacked. Wire with `PopupPresenter = { hash, onDismiss -> PopupSheet(hash, onDismiss) }`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PopupSheet(hash: String, onDismiss: () -> Unit) {
    val palette = LocalPalette.current
    val popup = LocalDashboard.current.popups[hash]
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    SheetMotion { ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, modifier = Modifier.sheetStretch(sheet),
        containerColor = com.istvanmakary.homatic.ui.common.translucentSheetColor()) {
        com.istvanmakary.homatic.ui.common.BlurBehindSheet()
        com.istvanmakary.homatic.ui.common.ToastAbove { Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            popup?.get("name").string?.takeIf { it.isNotEmpty() }?.let {
                Text(it, style = Typo.cardTitle, color = palette.primary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp))
            }
            if (popup == null) {
                // iOS ContentUnavailableView("No such pop-up"): the hash underneath.
                Text(com.istvanmakary.homatic.core.tr("No such pop-up"), style = Typo.cardTitle, color = palette.secondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                Text(hash, style = Typo.caption, color = palette.secondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
            popup?.get("cards").array.orEmpty().forEach { CardView(it) }
        } }
    } }
}

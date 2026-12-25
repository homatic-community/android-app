package com.istvanmakary.homatic.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.input.pointer.pointerInput
import com.istvanmakary.homatic.core.tr
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.glass
import kotlinx.coroutines.delay

/**
 * Where the toast shows. The root screen hosts it unless a sheet / dialog is open (iOS `ToastWindow` sits above
 * everything); each such window hosts its own with [ToastAbove], and only the topmost one shows it.
 */
object ToastHosts {
    internal val stack = mutableStateListOf<Any>()
    val sheetOpen: Boolean get() = stack.isNotEmpty()
}

/** Wraps the content of a sheet / dialog window so the error toast shows above it (a window of its own hides the root's). */
@Composable
fun ToastAbove(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val token = remember { Any() }
    DisposableEffect(token) { ToastHosts.stack.add(token); onDispose { ToastHosts.stack.remove(token) } }
    Box(modifier) {
        content()
        if (ToastHosts.stack.lastOrNull() === token) ErrorToast(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp))
    }
}

/** The last failed action as a snackbar at the bottom (iOS `errorToast`): tap or swipe down to dismiss, gone after 4 s. */
@Composable
fun ErrorToast(modifier: Modifier = Modifier) {
    val store = LocalStore.current
    val toast by store.toast.collectAsState()
    LaunchedEffect(toast?.id) {
        val t = toast ?: return@LaunchedEffect
        if (t.autoDismiss) { delay(4_000); if (store.toast.value?.id == t.id) store.dismissToast() }
    }
    val palette = LocalPalette.current
    AnimatedVisibility(toast != null, modifier, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
        val t = toast ?: return@AnimatedVisibility
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).glass(palette, RoundedCornerShape(18.dp), tint = Color(0xFFFF453A))
                .pointerInput(t.id) {
                    var dragged = 0f
                    detectVerticalDragGestures(onDragStart = { dragged = 0f }, onDragEnd = { if (dragged > 12.dp.toPx()) store.dismissToast() }) { _, dy -> dragged += dy }
                }
                .clickable { store.dismissToast() }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MdiIcon("mdi:alert-circle", Color(0xFFFF453A), 20.dp)
            Column {
                Text(tr("Couldn't run: %@", t.title), style = Typo.tileName, color = palette.primary, maxLines = 1)
                Text(t.message, style = Typo.caption, color = palette.secondary, maxLines = 2)
            }
        }
    }
}

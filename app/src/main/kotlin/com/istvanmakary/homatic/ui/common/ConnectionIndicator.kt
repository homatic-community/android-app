package com.istvanmakary.homatic.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.cards.PendingSpinner
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.glass
import kotlinx.coroutines.delay

enum class PillKind { connecting, offline }

/** Connected and settled → nothing; otherwise connecting / offline (iOS `ConnectionPill.Kind`). */
fun pillKind(status: HAConnection.Status, busy: HAConnection.Busy?): PillKind? = when (status) {
    HAConnection.Status.Connected -> if (busy == null) null else PillKind.connecting
    HAConnection.Status.Connecting -> PillKind.connecting
    else -> PillKind.offline
}

/** The app-wide connection capsule under the top bar; a quick check after coming to the foreground doesn't flash it. */
@Composable
fun ConnectionIndicator(modifier: Modifier = Modifier) {
    val c = LocalStore.current.connection
    val status by c.status.collectAsState()
    val busy by c.busy.collectAsState()
    val wanted = pillKind(status, busy)
    var shown by remember { mutableStateOf<PillKind?>(null) }
    LaunchedEffect(wanted) {
        if (wanted == null) { shown = null; return@LaunchedEffect }
        if (shown == null) delay(300)
        shown = wanted
    }
    AnimatedVisibility(shown != null, modifier, enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
        shown?.let { ConnectionPill(it) }
    }
}

@Composable
fun ConnectionPill(kind: PillKind) {
    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 3.dp) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (kind) {
                PillKind.connecting -> { PendingSpinner(16.dp); Text(tr("Connecting…"), style = MaterialTheme.typography.labelLarge) }
                PillKind.offline -> { MdiIcon("mdi:wifi-alert", MaterialTheme.colorScheme.error, 20.dp, Modifier.padding(end = 2.dp)); Text(tr("Disconnected"), style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}

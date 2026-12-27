package com.istvanmakary.homatic.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.tr

/** A downloaded Play update (`InAppUpdates.ready`): a Material snackbar with "Restart", which installs and relaunches. */
@Composable
fun UpdateReadySnackbar(ready: Boolean, onRestart: () -> Unit, modifier: Modifier = Modifier) {
    AnimatedVisibility(ready, modifier, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
        Snackbar(
            Modifier.padding(horizontal = 16.dp),
            action = { TextButton(onClick = onRestart) { Text(tr("Restart")) } },
        ) { Text(tr("A new version of Homatic is ready")) }
    }
}

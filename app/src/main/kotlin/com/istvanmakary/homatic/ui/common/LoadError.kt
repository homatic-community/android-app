package com.istvanmakary.homatic.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo

/** "Couldn't load" + the reason, centred (iOS `ContentUnavailableView`). */
@Composable
fun LoadError(message: String, modifier: Modifier = Modifier.fillMaxSize(), actions: @Composable () -> Unit = {}) {
    val palette = LocalPalette.current
    Column(modifier.padding(32.dp), verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally) {
        MdiIcon("mdi:alert-outline", palette.secondary, 48.dp)
        Text(tr("Couldn't load"), style = Typo.sectionTitle.copy(fontSize = Typo.bigValue.fontSize), color = palette.primary)
        Text(message, style = Typo.rowName, color = palette.secondary, textAlign = TextAlign.Center)
        actions()
    }
}

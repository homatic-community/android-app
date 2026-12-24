package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Typo

/** The markdown card (iOS `MarkdownCard`, `EntityCards.swift`); the markdown rendering itself is [MarkdownText]. */
object MarkdownCards {
    val renderers: Map<String, CardRenderer> = mapOf("markdown" to { c -> MarkdownCard(c) })
}

/** Title and a templated markdown body, in a card unless `text_only`. */
@Composable
private fun MarkdownCard(config: JSON) {
    val palette = LocalPalette.current
    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            config["title"].string?.let { Text(it, style = Typo.cardTitle, color = palette.primary) }
            TemplateText(config["content"].string ?: "") { s -> MarkdownText(s) }
        }
    }
    if (config["text_only"].bool == true) Column(Modifier.padding(horizontal = 4.dp)) { body() } else Card { body() }
}

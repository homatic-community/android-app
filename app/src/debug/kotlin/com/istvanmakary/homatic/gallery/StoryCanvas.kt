package com.istvanmakary.homatic.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.ui.LocalScreenWidth
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.dashboard.SectionView
import com.istvanmakary.homatic.ui.dashboard.ViewRenderer
import com.istvanmakary.homatic.ui.theme.AppBackground
import com.istvanmakary.homatic.ui.theme.HomaticTheme

/** Kinds the Android gallery renders so far (the rest are skipped until their phase lands). */
val renderableKinds = setOf("card", "view")

/** One story variant on the app background, `width` dp wide (iOS `StoryCanvas`). */
@Composable
fun StoryCanvas(story: Story, store: HAStore, width: Double, dark: Boolean) {
    HomaticTheme(dark = dark) {
        CompositionLocalProvider(LocalStore provides store, LocalScreenWidth provides width) {
            CompositionLocalProvider(com.istvanmakary.homatic.ui.LocalStillFrames provides true) { AppBackground(Modifier.width(width.dp)) {
                Box(Modifier.padding(12.dp)) {
                    when (story.kindType) {
                        "view" -> ViewRenderer(story.config)
                        else -> SectionView(jsonOf("cards" to listOf(story.config)))
                    }
                }
            } }
        }
    }
}

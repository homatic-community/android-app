package com.istvanmakary.homatic.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.lovelace.DashboardStrategy
import com.istvanmakary.homatic.ui.common.ConnectionPill
import com.istvanmakary.homatic.ui.common.LoadError
import com.istvanmakary.homatic.ui.common.LoadingView
import com.istvanmakary.homatic.ui.common.PillKind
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
val renderableKinds = setOf("card", "view", "connection", "loading", "strategy")

/** One story variant on the app background, `width` dp wide (iOS `StoryCanvas`). */
@Composable
fun StoryCanvas(story: Story, store: HAStore, width: Double, dark: Boolean) {
    HomaticTheme(dark = dark) {
        CompositionLocalProvider(LocalStore provides store, LocalScreenWidth provides width) {
            CompositionLocalProvider(com.istvanmakary.homatic.ui.LocalStillFrames provides true) { AppBackground(Modifier.width(width.dp)) {
                when (story.kindType) {
                    // Whole screens / strips: their own height, no section padding (iOS StoryCanvas).
                    "connection" -> Box(Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.Center) {
                        ConnectionPill(if (story.kind["pill"].string == "connecting") PillKind.connecting else PillKind.offline)
                    }
                    "loading" -> Box(Modifier.fillMaxWidth().height((story.kind["height"].double ?: 400.0).dp), contentAlignment = Alignment.Center) {
                        LoadingView()
                    }
                    "strategy" -> Box(Modifier.fillMaxWidth().height((story.kind["height"].double ?: 800.0).dp).padding(12.dp)) {
                        val view = remember(store) {
                            runCatching { DashboardStrategy.resolve(story.config, store.entityIDs.value, { store.entity(it).value }, store::isSecondary)["views"][0] }
                        }
                        view.getOrNull()?.let { ViewRenderer(it) } ?: LoadError(view.exceptionOrNull()?.message ?: "")
                    }
                    else -> Box(Modifier.padding(12.dp)) {
                        when (story.kindType) {
                            "view" -> ViewRenderer(story.config)
                            else -> SectionView(jsonOf("cards" to listOf(story.config)))
                        }
                    }
                }
            } }
        }
    }
}

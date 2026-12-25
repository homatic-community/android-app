package com.istvanmakary.homatic.ui.charts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.charts.EntityRef
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.ui.cards.ActionArea

/** What a tap on a graph card asks the statistics screen to show (iOS `opensStatistics`). */
data class StatisticsRequest(val title: String?, val entities: List<EntityRef>, val hours: Double, val config: JSON?)

/**
 * The host's "open the statistics screen" hook; null (the default) until that screen exists, then graph cards are not
 * tappable unless they have their own `tap_action`.
 */
val LocalOpenStatistics = staticCompositionLocalOf<((StatisticsRequest) -> Unit)?> { null }

/**
 * Tap on a graph card opens the statistics screen ([LocalOpenStatistics]); a card's own `tap_action` wins and then runs
 * the usual Lovelace actions on the first entity.
 */
@Composable
fun OpensStatistics(
    title: String?, entities: List<EntityRef>, hours: Double, config: JSON?,
    modifier: Modifier = Modifier, content: @Composable () -> Unit,
) {
    if (config != null && config["tap_action"] != null) {
        ActionArea(config, entities.firstOrNull()?.id, modifier, defaultTap = "none") { content() }
        return
    }
    val open = LocalOpenStatistics.current
    val source = remember { MutableInteractionSource() }
    val tap = if (open != null) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) {
        open(StatisticsRequest(title, entities, hours, config))
    } else Modifier
    Box(modifier.then(tap)) { content() }
}

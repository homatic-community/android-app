package com.istvanmakary.homatic.ui.cards

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.HAStore
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.lovelace.Actions
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.DashboardContext
import com.istvanmakary.homatic.ui.LocalActionPending
import com.istvanmakary.homatic.ui.LocalDashboard
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette

/**
 * A card's action area (iOS `ActionArea` / `.lovelaceActions`): tap → `tap_action` (default `defaultTap`), long press →
 * `hold_action` (default more-info, with a haptic). There is no double tap (iOS has none, and it would delay every single
 * tap). Material ripple on press. Its subtree gets the card's pending state, so [PendingIndicator]s spin while the call
 * is slow.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ActionArea(
    config: JSON,
    entityID: String?,
    modifier: Modifier = Modifier,
    defaultTap: String = "more-info",
    content: @Composable () -> Unit,
) {
    val store = LocalStore.current
    val ctx = LocalDashboard.current
    val haptics = LocalHapticFeedback.current
    val source = remember(config, entityID) { Actions.sourceKey(config, entityID) }
    val slow by store.slow.collectAsState()
    val icon = config["icon"].string
    CompositionLocalProvider(LocalActionPending provides (source in slow)) {
        // A fixed height (grid row, square cell) reaches the content so it can fill and centre in it; a loose minimum or any
        // width minimum never does, so nothing else stretches.
        Box(
            modifier.layout { m, c ->
                val p = m.measure(c.copy(minWidth = 0, minHeight = if (c.minHeight == c.maxHeight) c.minHeight else 0))
                layout(maxOf(p.width, c.minWidth), maxOf(p.height, c.minHeight)) { p.place(0, 0) }
            }.combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = { runAction(config["tap_action"], defaultTap, entityID, icon, source, store, ctx) },
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    runAction(config["hold_action"], "more-info", entityID, icon, source, store, ctx)
                },
            ),
            propagateMinConstraints = true,
        ) { content() }
    }
}

/** Resolves an action (:core `Actions.resolve`) and runs its plan, behind a confirmation when configured. */
fun runAction(action: JSON?, defaultAction: String, entityID: String?, icon: String?, source: String, store: HAStore, ctx: DashboardContext) {
    val r = Actions.resolve(action, defaultAction, entityID, icon, source) { id -> store.existingEntity(id) }
    val run = { execute(r.plan, r.source, store, ctx) }
    if (r.confirmation != null) ctx.pendingConfirmation = DashboardContext.PendingAction(r.confirmation!!, run) else run()
}

private fun execute(plan: Actions.Plan, source: String, store: HAStore, ctx: DashboardContext) {
    when (plan) {
        Actions.Plan.None -> {}
        is Actions.Plan.Toggle -> store.existingEntity(plan.entityID)?.let { ctx.haptic(it.state != "on"); store.toggle(it, source) }
        is Actions.Plan.MoreInfo -> { ctx.moreInfoIcon = plan.icon; ctx.moreInfoEntity = plan.entityID }
        is Actions.Plan.Popup -> ctx.presentedPopup = plan.hash
        is Actions.Plan.Navigate -> ctx.navigateToPath = plan.path
        is Actions.Plan.CallService -> { store.perform(plan.domain, plan.service, data = plan.data, source = source, label = plan.label); ctx.haptic(null) }
        is Actions.Plan.OpenUrl -> ctx.openUrl(plan.url)
    }
}

/** Swaps its content for a small spinner while the card's action is slow: same frame (no layout jump), short fade. */
@Composable
fun PendingIndicator(size: Dp = 20.dp, content: @Composable () -> Unit) {
    val pending = LocalActionPending.current
    val alpha by animateFloatAsState(if (pending) 0f else 1f, label = "pending")
    Box(contentAlignment = Alignment.Center) {
        Box(Modifier.alpha(alpha)) { content() }
        AnimatedVisibility(pending, enter = fadeIn(), exit = fadeOut()) { PendingSpinner(size) }
    }
}

/** The spinner itself; a still glyph in gallery screenshots (a spinning one differs on every shot). */
@Composable
fun PendingSpinner(size: Dp = 20.dp) {
    if (LocalStillFrames.current) SpokeSpinner(size * 0.8f, LocalPalette.current.secondary)
    else CircularProgressIndicator(Modifier.size(size * 0.8f), strokeWidth = 2.dp, color = LocalPalette.current.secondary)
}

/** A frozen, centred 8-spoke spinner (the iOS `ProgressView` look) - deterministic for screenshots. */
@Composable
fun SpokeSpinner(size: Dp, color: androidx.compose.ui.graphics.Color) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val c = center
        val outer = this.size.minDimension / 2f
        val inner = outer * 0.5f
        val w = (outer * 0.16f).coerceAtLeast(1.5f)
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0 - 90.0)
            val dx = Math.cos(a).toFloat(); val dy = Math.sin(a).toFloat()
            drawLine(
                color.copy(alpha = color.alpha * (1f - i * 0.1f)),
                androidx.compose.ui.geometry.Offset(c.x + dx * inner, c.y + dy * inner),
                androidx.compose.ui.geometry.Offset(c.x + dx * outer, c.y + dy * outer),
                strokeWidth = w, cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
        }
    }
}

package com.istvanmakary.homatic.ui.plugins

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.render.PluginTree
import com.istvanmakary.homatic.ui.common.tick
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/**
 * `Pager`: Compose's pager over the children. It owns the drag, the fling and the snap; a drag that settles on another
 * page reports `onIndexChange`, a changed `index` animates there. As tall as the page(s) on screen.
 */
@Composable
internal fun PluginPager(tree: PluginTree, p: Map<String, JSON>, kids: List<Int>, dispatch: PluginDispatch?) {
    val count = kids.size
    val per = (p["pagesVisible"].double ?: 1.0).toInt().coerceIn(1, 6)
    val looping = p["loop"].bool == true && per == 1 && count > 1
    val last = maxOf(count - per, 0)
    val index = (p["index"].double ?: 0.0).toInt().coerceIn(0, last)
    val vertical = p["axis"].string == "vertical"
    val spacing = (p["spacing"].double ?: 0.0).toFloat().dp
    val off = p.isDisabled || dispatch == null
    // With `loop` slot 0 holds a copy of the last page and slot count+1 one of the first.
    fun slot(page: Int) = if (looping) page + 1 else page
    fun page(slot: Int) = if (looping) (slot - 1 + count) % count else slot.coerceIn(0, last)
    val slots = if (looping) count + 2 else count
    val state = rememberPagerState(initialPage = slot(index)) { slots }
    val haptics = LocalHapticFeedback.current
    val props = rememberUpdatedState(p)
    val currentIndex = rememberUpdatedState(index)

    LaunchedEffect(index, looping) {
        if (page(state.settledPage) != index && !state.isScrollInProgress) state.animateScrollToPage(slot(index))
    }
    // Only a finger reports a new page; anything else that moved the pager (a resize, a page removed) goes back to `index`.
    val dragged = remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        state.interactionSource.interactions.collect { if (it is DragInteraction.Start) dragged.value = true }
    }
    LaunchedEffect(state, looping, count) {
        snapshotFlow { state.isScrollInProgress to state.settledPage }
            .filter { !it.first }
            .distinctUntilChanged()
            .collect { (_, s) ->
                val k = page(s)
                val user = dragged.value
                dragged.value = false
                val cb = props.value.cb("onIndexChange")
                if (k != currentIndex.value && (!user || off || cb == null)) {
                    state.scrollToPage(slot(currentIndex.value))
                    return@collect
                }
                // Landed on a loop copy: continue on the real page without a visible jump.
                if (looping && (s == 0 || s == count + 1)) state.scrollToPage(slot(k))
                if (k != currentIndex.value && cb != null) {
                    haptics.tick()
                    dispatch?.invoke(cb, jsonOf("index" to k))
                }
            }
    }

    val heights = remember { mutableStateMapOf<Int, Int>() }
    val density = LocalDensity.current
    val height = pagerHeight(state, per, count, heights, density, ::page)
    // The first measured height applies at once (a pager squeezed to 0 would jump pages); later changes animate.
    val animated = remember { Animatable(0f) }
    val measured = remember { mutableStateOf(false) }
    LaunchedEffect(height) {
        val h = height?.value ?: return@LaunchedEffect
        if (measured.value) animated.animateTo(h) else { animated.snapTo(h); measured.value = true }
    }
    val modifier = Modifier.fillMaxWidth()
        .then(
            when {
                height != null -> Modifier.height(if (measured.value) animated.value.dp else height)
                else -> Modifier
            },
        )
        .semantics { contentDescription = p.a11y ?: "" }
        .alpha(if (p.isDisabled) 0.5f else 1f)
    val content: @Composable (Int) -> Unit = { s ->
        Box(
            Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                .onSizeChanged { heights[page(s)] = it.height },
        ) { PluginNodeView(tree, kids[page(s)], PluginParent.None) }
    }
    if (vertical && height == null) {
        // A vertical pager needs a bounded height: the current page alone, measured first.
        Box(modifier.onSizeChanged { heights[index] = it.height }) { PluginNodeView(tree, kids[index], PluginParent.None) }
    } else if (vertical) {
        VerticalPager(state, modifier, pageSpacing = spacing, userScrollEnabled = !off && count > 1, beyondViewportPageCount = 1) { content(it) }
    } else {
        HorizontalPager(
            state, modifier, pageSize = if (per > 1) perPage(per) else PageSize.Fill, pageSpacing = spacing,
            userScrollEnabled = !off && count > 1, verticalAlignment = Alignment.Top, beyondViewportPageCount = 1,
        ) { content(it) }
    }
}

/** `per` pages side by side, the spacing shared between them. */
private fun perPage(per: Int) = object : PageSize {
    override fun Density.calculateMainAxisPageSize(availableSpace: Int, pageSpacing: Int): Int = (availableSpace - pageSpacing * (per - 1)) / per
}

/** The tallest of the pages on screen, once they are all measured. */
private fun pagerHeight(state: PagerState, per: Int, count: Int, heights: Map<Int, Int>, density: Density, page: (Int) -> Int): Dp? {
    val first = page(state.currentPage)
    val shown = (first until minOf(first + per, count)).map { heights[it] ?: return null }
    return with(density) { (shown.maxOrNull() ?: return null).toDp() }
}

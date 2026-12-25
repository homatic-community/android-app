package com.istvanmakary.homatic.ui.common

import android.content.Context
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * Translucent bottom sheets (more-info, pop-ups): the dashboard shows through, blurred where the platform can
 * (Android 12+ cross-window blur, the same effect the system uses for its own panels). Without blur the sheet stays
 * nearly opaque so the text keeps its contrast.
 */
object SheetStyle {
    fun blurSupported(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 31 && context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true
}

/** The sheet's container colour: see-through over a blur, almost solid without one. */
@Composable
fun translucentSheetColor(): Color {
    val context = LocalContext.current
    val blur = remember { SheetStyle.blurSupported(context) }
    return MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = if (blur) 0.74f else 0.93f)
}

/** Call inside the sheet's content: blurs what is behind the sheet's window (no-op before Android 12 or when off). */
@Composable
fun BlurBehindSheet() {
    val view = LocalView.current
    val radius = with(LocalDensity.current) { 28.dp.roundToPx() }
    DisposableEffect(view) {
        if (Build.VERSION.SDK_INT >= 31 && SheetStyle.blurSupported(view.context)) {
            windowOf(view)?.let { w ->
                w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                w.attributes = w.attributes.also { it.blurBehindRadius = radius }
            }
        }
        onDispose {}
    }
}

private fun windowOf(view: View): android.view.Window? {
    var v: Any? = view
    while (v is View) {
        if (v is DialogWindowProvider) return v.window
        v = v.parent
    }
    return null
}

/** Sheets open, settle and close on a spring with a small bounce (Material 3 expressive motion, a touch livelier). */
private val sheetMotion: MotionScheme = object : MotionScheme by MotionScheme.expressive() {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.72f, stiffness = 420f)
}

/** Wrap a `ModalBottomSheet` in this: the sheet takes its show / hide / settle animations from the motion scheme. */
@Composable
fun SheetMotion(content: @Composable () -> Unit) =
    MaterialTheme(MaterialTheme.colorScheme, sheetMotion, MaterialTheme.shapes, MaterialTheme.typography, content)

/**
 * The sheet's `modifier`: pulling a fully open sheet further up (its content at the end) stretches it from the bottom
 * edge with growing resistance, like Android's stretch overscroll, and on release it springs back with a bounce. A
 * spring overshoot past the open position stretches the same way instead of lifting the sheet off the bottom.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Modifier.sheetStretch(state: SheetState): Modifier {
    val scope = rememberCoroutineScope()
    val max = with(LocalDensity.current) { 160.dp.toPx() }
    var pull by remember { mutableFloatStateOf(0f) }
    var parentHeight by remember { mutableIntStateOf(0) }
    val connection = remember(state) {
        object : NestedScrollConnection {
            var release: Job? = null

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                release?.cancel()
                if (pull <= 0f || available.y <= 0f) return Offset.Zero
                val used = min(pull, available.y)
                pull -= used
                return Offset(0f, used)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                val open = state.currentValue == SheetValue.Expanded || state.targetValue == SheetValue.Expanded
                if (source != NestedScrollSource.UserInput || available.y >= 0f || !open) return Offset.Zero
                pull += -available.y * 0.5f * (1f - pull / max).coerceAtLeast(0f)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull == 0f) return Velocity.Zero
                release = scope.launch {
                    animate(pull, 0f, initialVelocity = -available.y * 0.1f, animationSpec = spring(dampingRatio = 0.45f, stiffness = 500f)) { v, _ -> pull = v }
                }
                return available
            }
        }
    }
    return this
        .nestedScroll(connection)
        .layout { measurable, constraints ->
            parentHeight = constraints.maxHeight
            val p = measurable.measure(constraints)
            layout(p.width, p.height) { p.place(0, 0) }
        }
        .graphicsLayer {
            // The sheet sits at its anchored offset inside this layer: scale around its bottom edge.
            val h = size.height
            if (h <= 0f) return@graphicsLayer
            val expanded = (parentHeight - h).coerceAtLeast(0f)
            val offset = runCatching { state.requireOffset() }.getOrNull() ?: return@graphicsLayer
            val overshoot = (expanded - offset).coerceAtLeast(0f)
            val lift = pull + overshoot
            if (lift == 0f) return@graphicsLayer
            transformOrigin = TransformOrigin(0.5f, (offset + h) / h)
            scaleY = 1f + lift / h
            translationY = overshoot
        }
}

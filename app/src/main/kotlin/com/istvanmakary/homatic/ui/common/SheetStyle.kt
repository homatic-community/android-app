package com.istvanmakary.homatic.ui.common

import android.content.Context
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider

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

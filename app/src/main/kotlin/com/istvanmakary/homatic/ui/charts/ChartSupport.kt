package com.istvanmakary.homatic.ui.charts

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.ui.composed
import androidx.compose.ui.unit.Dp
import com.istvanmakary.homatic.ui.cards.PendingSpinner
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.charts.ChartCalendar
import com.istvanmakary.homatic.core.charts.TimeFormat
import com.istvanmakary.homatic.core.charts.sec
import com.istvanmakary.homatic.ui.theme.LocalPalette
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ln

/**
 * Series colours of the iOS `chartPalette` (blue, orange, red, green, purple, teal, pink, brown) in the system's dark
 * and light variants (what SwiftUI's `.blue` etc. resolve to).
 */
object ChartPalette {
    private val dark = longArrayOf(0xFF0091FF, 0xFFFF9230, 0xFFFF4245, 0xFF30D158, 0xFFDB34F2, 0xFF00D2E0, 0xFFFF375F, 0xFFB78A66)
    private val light = longArrayOf(0xFF0088FF, 0xFFFF8D28, 0xFFFF383C, 0xFF34C759, 0xFFCB30E0, 0xFF00C3D0, 0xFFFF2D55, 0xFFAC7F5E)

    fun color(i: Int, dark: Boolean): Color = Color((if (dark) this.dark else light)[Math.floorMod(i, 8)])

    /** The 8 colours of the theme. */
    fun all(dark: Boolean): List<Color> = (0 until 8).map { color(it, dark) }
}

/** The theme's palette colour `i`. */
@Composable
fun chartColor(i: Int): Color = ChartPalette.color(i, LocalPalette.current.dark)

/** Chart text sizes (SwiftUI's default axis labels are footnote-ish, legends caption). */
object ChartText {
    val axis = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Normal, fontFeatureSettings = "tnum")
    val legend = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium)
    val bubbleDate = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Normal)
    val bubbleLine = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")

    private val skeletons = mapOf(
        TimeFormat.HOUR_MINUTE to "Hm", TimeFormat.WEEKDAY to "EEE", TimeFormat.MONTH_DAY to "MMMd", TimeFormat.MONTH to "LLL",
        TimeFormat.YEAR to "y", TimeFormat.HOUR to "H", TimeFormat.MONTH_DAY_HOUR_MINUTE to "MMMdHm", TimeFormat.WEEKDAY_MONTH_DAY to "EEEMMMd",
    )
    private val formatters = ConcurrentHashMap<Pair<TimeFormat, Locale>, DateTimeFormatter>()

    /** A time in one of the chart label layouts, localized (Swift `Date.FormatStyle`). */
    fun time(fmt: TimeFormat, t: Instant, cal: ChartCalendar = ChartCalendar(), locale: Locale = Locale.getDefault()): String {
        val f = formatters.getOrPut(fmt to locale) {
            DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeletons.getValue(fmt)), locale)
        }
        return f.format(t.atZone(cal.zone))
    }
}

/**
 * The drawing area of a chart: pixel rectangle plus the data ranges it maps (x in epoch seconds, y a value or, for a
 * log axis, its logarithm). Marks position themselves with [x] / [y].
 */
@Immutable
class Plot(
    rect: Rect,
    val x0: Double, val x1: Double,
    val y0: Double, val y1: Double,
    val logY: Boolean = false,
) {
    /**
     * Never inverted: while a sheet or card is still tiny (opening animation, first layout) the axis padding can be wider
     * than the canvas, and a negative plot width made every `coerceIn(left, right)` throw.
     */
    val rect: Rect = Rect(rect.left, rect.top, maxOf(rect.left, rect.right), maxOf(rect.top, rect.bottom))
    val left get() = rect.left
    val top get() = rect.top
    val right get() = rect.right
    val bottom get() = rect.bottom
    val width get() = rect.width
    val height get() = rect.height

    fun x(sec: Double): Float = rect.left + ((sec - x0) / (x1 - x0)).toFloat() * rect.width
    fun x(t: Instant): Float = x(t.sec)

    /** Pixel y of a value (higher values higher up). */
    fun y(v: Double): Float {
        val f = if (logY) ln(v / y0) / ln(y1 / y0) else (v - y0) / (y1 - y0)
        return rect.bottom - f.toFloat() * rect.height
    }

    /** Epoch seconds at a pixel x. */
    fun secAt(px: Float): Double = x0 + (px - rect.left) / rect.width * (x1 - x0)
}

/** One legend entry: a dot (or, for lines, a short bar) and a name. */
data class LegendItem(val name: String, val color: Color, val line: Boolean = false, val dashed: Boolean = false, val hidden: Boolean = false)

/** The wrapping row of dots and names under a chart (Swift Charts' bottom legend). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChartLegend(items: List<LegendItem>, modifier: Modifier = Modifier, onToggle: ((Int) -> Unit)? = null) {
    val palette = LocalPalette.current
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEachIndexed { i, item ->
            Row(
                Modifier.let { m -> if (onToggle != null) m.clickableRipple { onToggle(i) } else m },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.let { if (item.line) it.size(10.dp, 3.dp).background(item.color, RoundedCornerShape(1.5.dp)) else it.size(8.dp).background(item.color, CircleShape) })
                Spacer(Modifier.width(5.dp))
                Text(item.name, style = ChartText.legend, color = palette.secondary.let { if (item.hidden) it.copy(alpha = it.alpha * 0.5f) else it })
            }
        }
    }
}

/** A progress spinner in a fixed-height box while a chart loads (Swift `ProgressView().frame(minHeight:)`). */
@Composable
fun ChartLoading(height: Dp = 120.dp, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) { PendingSpinner(20.dp) }
}

/** Clickable with the Material ripple, announced as a button. */
fun Modifier.clickableRipple(onClick: () -> Unit): Modifier = composed {
    clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
}

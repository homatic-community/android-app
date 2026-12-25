package com.istvanmakary.homatic.ui.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.onboarding.OnboardingStep
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.AppBackground
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.glass
import kotlin.math.sin

/** Where a step sits in the flow and how it moves on (iOS `OnboardingNav`). */
data class OnboardingNav(
    val steps: List<OnboardingStep>,
    val current: OnboardingStep,
    val next: () -> Unit = {},
    val back: (() -> Unit)? = null,
)


/**
 * One onboarding page: logo + step indicator on top, the step's content scrolling, the primary button and an optional
 * "Later" at the bottom, on the wave background.
 */
@Composable
fun OnboardingPage(
    nav: OnboardingNav,
    primary: String,
    action: () -> Unit,
    modifier: Modifier = Modifier,
    primaryBusy: Boolean = false,
    primaryDisabled: Boolean = false,
    /** "Later" under the button (skippable steps). */
    later: (() -> Unit)? = null,
    /** false: the content scrolls by itself (a list) and gets the remaining height. */
    scrolls: Boolean = true,
    /** An error right above the button, always in view (the content may scroll it away on small screens). */
    message: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    OnboardingBackground(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    OnboardingLogo()
                    nav.back?.let { back ->
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                            IconButton(back, modifier = Modifier.semantics { contentDescription = tr("Back") }) {
                                MdiIcon("mdi:arrow-left", MaterialTheme.colorScheme.onSurface, 24.dp)
                            }
                        }
                    }
                }
                StepIndicator(nav.steps, nav.current)
            }
            if (scrolls) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 22.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp), horizontalAlignment = Alignment.CenterHorizontally, content = content)
                }
            } else {
                Column(Modifier.weight(1f).widthIn(max = 560.dp).fillMaxWidth().padding(top = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally, content = content)
            }
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                message?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.padding(bottom = 8.dp).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite })
                }
                PrimaryButton(primary, action, busy = primaryBusy, enabled = !primaryDisabled && !primaryBusy)
                if (later != null) {
                    TextButton(later) { Text(tr("Later")) }
                }
            }
        }
    }
}

/** Small mark + "Homatic" wordmark. */
@Composable
fun OnboardingLogo() {
    Row(Modifier.semantics { contentDescription = "Homatic" }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        HouseMark(Modifier.size(26.dp, 22.dp), glow = 4.dp)
        Wordmark(20)
    }
}

/** "Homatic" in the app's gradient. */
@Composable
fun Wordmark(size: Int) {
    Text("Homatic", style = TextStyle(fontSize = size.sp, fontWeight = FontWeight.Bold, brush = Theme.accentGradient))
}

/** The icon's house with a pulse line, in the app gradient; `glow`: soft halo around the strokes. */
@Composable
fun HouseMark(modifier: Modifier = Modifier, glow: Dp = 0.dp) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val house = Path().apply {
            moveTo(w * 0.03f, h * 0.5f); lineTo(w * 0.5f, h * 0.04f); lineTo(w * 0.97f, h * 0.5f)
            moveTo(w * 0.17f, h * 0.4f); lineTo(w * 0.17f, h * 0.96f); lineTo(w * 0.83f, h * 0.96f); lineTo(w * 0.83f, h * 0.4f)
        }
        val pulse = Path().apply {
            moveTo(w * 0.3f, h * 0.62f); lineTo(w * 0.42f, h * 0.62f); lineTo(w * 0.5f, h * 0.45f)
            lineTo(w * 0.58f, h * 0.8f); lineTo(w * 0.65f, h * 0.62f); lineTo(w * 0.72f, h * 0.62f)
        }
        val brush = Brush.linearGradient(listOf(Theme.cyan, Theme.violet), Offset.Zero, Offset(w, h))
        if (glow > 0.dp) {
            val g = glow.toPx()
            drawCircle(Brush.radialGradient(listOf(Theme.accent.copy(alpha = 0.35f), Color.Transparent), center = center, radius = size.maxDimension * 0.5f + g * 2),
                radius = size.maxDimension * 0.5f + g * 2)
        }
        drawPath(house, brush, style = stroke)
        drawPath(pulse, brush, style = Stroke(width = w * 0.06f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Numbered circles joined by lines: done ✓, current filled with the gradient, the rest outlined. */
@Composable
fun StepIndicator(steps: List<OnboardingStep>, current: OnboardingStep) {
    val palette = LocalPalette.current
    val at = steps.indexOf(current).coerceAtLeast(0)
    Row(Modifier.fillMaxWidth().semantics {
        contentDescription = tr("Step %lld of %lld: %@", at + 1, steps.size, steps.getOrNull(at)?.title ?: "")
    }, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        steps.forEachIndexed { i, _ ->
            if (i > 0) {
                Box(Modifier.widthIn(max = 34.dp).weight(1f, fill = false).fillMaxWidth().height(2.dp).clip(CircleShape)
                    .then(if (i <= at) Modifier.background(Theme.accentGradient) else Modifier.background(palette.separator)))
            }
            Dot(i, done = i < at, current = i == at)
        }
    }
}

@Composable
private fun Dot(i: Int, done: Boolean, current: Boolean) {
    val palette = LocalPalette.current
    val filled = done || current
    Box(
        Modifier.size(26.dp)
            .then(if (current) Modifier.shadow(6.dp, CircleShape, ambientColor = Theme.accent, spotColor = Theme.accent) else Modifier)
            .then(if (filled) Modifier.background(Theme.accentGradient, CircleShape) else Modifier.border(1.5.dp, palette.tertiary, CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        if (done) MdiIcon("check", Color.White, 14.dp)
        else Text("${i + 1}", style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            color = if (current) Color.White else palette.secondary)
    }
}

/** The filled Material button at the bottom of every page. */
@Composable
fun PrimaryButton(title: String, onClick: () -> Unit, modifier: Modifier = Modifier, busy: Boolean = false, enabled: Boolean = true) {
    Button(onClick, modifier.fillMaxWidth().heightIn(min = 54.dp), enabled = enabled || busy) {
        if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
        else Text(title, style = MaterialTheme.typography.titleMedium)
    }
}

/** Step title + one-line explanation. */
@Composable
fun OnboardingTitle(title: String, subtitle: String) {
    val palette = LocalPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** MDI glyph on a soft gradient tile; `ring`: glowing rings around it (step heroes). */
@Composable
fun IconTile(icon: String, size: Dp = 44.dp, ring: Boolean = false) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(size * 0.3f)
    val outer = if (ring) size * 2.3f else size
    Box(Modifier.size(outer), contentAlignment = Alignment.Center) {
        if (ring) {
            Canvas(Modifier.size(outer)) {
                drawCircle(Brush.radialGradient(listOf(Theme.accent.copy(alpha = if (palette.dark) 0.25f else 0.15f), Color.Transparent), radius = size.toPx() * 1.1f))
                drawCircle(Theme.accentGradient, radius = size.toPx() * 0.85f, alpha = 0.35f, style = Stroke(1.dp.toPx()))
                drawCircle(Theme.accentGradient, radius = size.toPx() * 1.15f, alpha = 0.18f, style = Stroke(1.dp.toPx()))
            }
        }
        Box(
            Modifier.size(size)
                .background(Brush.linearGradient(listOf(Theme.cyan.copy(alpha = 0.22f), Theme.violet.copy(alpha = 0.22f))), shape)
                .border(BorderStroke(1.dp, Brush.horizontalGradient(listOf(Theme.cyan, Theme.violet).map { it.copy(alpha = if (palette.dark) 0.45f else 0.35f) })), shape),
            contentAlignment = Alignment.Center,
        ) { GradientGlyph(icon, size * 0.5f) }
    }
}

/** An MDI glyph in the accent gradient. */
@Composable
fun GradientGlyph(icon: String, size: Dp) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.toSp() }
        Text(
            com.istvanmakary.homatic.ui.icons.Mdi.codepoints(ctx).glyph(icon),
            style = TextStyle(fontFamily = com.istvanmakary.homatic.ui.icons.Mdi.family(ctx), fontSize = px, lineHeight = px,
                brush = Theme.accentGradient, textAlign = TextAlign.Center),
        )
    }
}

/** Icon tile + title + one-line detail. */
@Composable
fun BenefitRow(icon: String, title: String, detail: String) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(detail) },
        leadingContent = { IconTile(icon, 38.dp) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** Green "Enabled ✓" capsule for a step whose permission is already given. */
@Composable
fun EnabledBadge() {
    Row(Modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        MdiIcon("check-circle", MaterialTheme.colorScheme.onPrimaryContainer, 18.dp)
        Text(tr("Enabled"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

/** `AppBackground` with soft gradient waves in the top-trailing and bottom-leading corners. */
@Composable
fun OnboardingBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val dark = LocalPalette.current.dark
    val o = if (dark) 0.32f else 0.2f
    AppBackground(modifier) {
        Canvas(Modifier.fillMaxSize().blur(20.dp)) {
            val w = size.width
            val top = wave(w * 1.1f, 150.dp.toPx(), 0.0, flip = true)
            val bottom = wave(w * 1.1f, 170.dp.toPx(), 0.4, flip = false)
            val tx = w * 0.6f - w * 0.55f
            drawPath(top.translated(Offset(tx, 10.dp.toPx() - 75.dp.toPx())),
                Brush.horizontalGradient(listOf(Theme.violet.copy(alpha = o * 0.6f), Theme.cyan.copy(alpha = o)), startX = tx, endX = tx + w * 1.1f))
            val bx = w * 0.4f - w * 0.55f
            val by = size.height + 10.dp.toPx() - 85.dp.toPx()
            drawPath(bottom.translated(Offset(bx, by)),
                Brush.horizontalGradient(listOf(Theme.violet.copy(alpha = o * 0.6f), Theme.cyan.copy(alpha = o)), startX = bx, endX = bx + w * 1.1f))
        }
        content()
    }
}

private fun Path.translated(o: Offset) = Path().also { it.addPath(this, o) }

/** A gentle wave on top of a filled band (bottom edge of the rect); `flip`: rotated by 180 degrees. */
private fun wave(width: Float, height: Float, phase: Double, flip: Boolean): Path {
    val p = Path()
    val steps = 48
    fun pt(x: Float, y: Float) = if (flip) Offset(width - x, height - y) else Offset(x, y)
    pt(0f, height).let { p.moveTo(it.x, it.y) }
    for (i in 0..steps) {
        val t = i / steps.toDouble()
        val y = height * (0.45 + 0.25 * sin((t * 1.6 + phase) * Math.PI * 2) * (0.6 + 0.4 * t))
        pt(width * t.toFloat(), y.toFloat()).let { p.lineTo(it.x, it.y) }
    }
    pt(width, height).let { p.lineTo(it.x, it.y) }
    p.close()
    return p
}

/** Material card around a step's form / list content. */
@Composable
fun OnboardingCard(modifier: Modifier = Modifier, padding: Dp = 16.dp, onClick: (() -> Unit)? = null, enabled: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    if (onClick != null) Card(onClick, modifier.fillMaxWidth(), enabled = enabled, colors = colors) { Column(Modifier.fillMaxWidth().padding(padding), content = content) }
    else Card(modifier.fillMaxWidth(), colors = colors) { Column(Modifier.fillMaxWidth().padding(padding), content = content) }
}

package com.istvanmakary.homatic.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** App look, taken from the icon: deep navy with a cyan → violet glow (iOS `Theme`). */
object Theme {
    val cyan = Color(0xFF5ED9FF)
    val violet = Color(0xFF9473FF)
    val accent = Color(0xFF739EFF)
    val accentGradient = Brush.horizontalGradient(listOf(cyan, violet))
    val badgeHeight = 40.dp
    val cardShape = RoundedCornerShape(20.dp)
}

/** Light/dark-dependent colours; the iOS `.primary` / `.secondary` / material equivalents. */
data class Palette(
    val dark: Boolean,
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val cardFill: Color,
    val cardBorder: Color,
    val separator: Color,
    /** Dashboard card surface: a solid tonal surface a step above the background (Material filled card). */
    val cardSurface: Color,
    /** Its 1 dp outline. */
    val cardOutline: Color,
)

private val darkPalette = Palette(true, Color.White, Color(0x99EBEBF5), Color(0x4DEBEBF5), Color(0x1FFFFFFF), Color(0x14FFFFFF), Color(0x26FFFFFF),
    cardSurface = Color(0xFF18223F), cardOutline = Color(0x17FFFFFF))
private val lightPalette = Palette(false, Color.Black, Color(0x993C3C43), Color(0x4D3C3C43), Color(0xB8FFFFFF), Color(0x0F000000), Color(0x1F000000),
    cardSurface = Color(0xFFFFFFFF), cardOutline = Color(0x0F1A1C24))

val LocalPalette = staticCompositionLocalOf { darkPalette }

/**
 * Type scale – the iOS Dynamic Type sizes (SF Pro Rounded there; the system sans here, which is what Android users
 * expect), tabular digits for values.
 */
object Typo {
    private val tnum = "tnum"
    val sectionTitle = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold)
    val sectionSubtitle = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium)
    val cardTitle = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    val header = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium)
    val tileName = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    val tileValue = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = tnum)
    val rowName = TextStyle(fontSize = 15.sp)
    val rowValue = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = tnum)
    val badgeLabel = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    val badgeValue = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = tnum)
    val caption = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium)
    val bigValue = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = tnum)
}

/**
 * Material 3 colour roles from the brand colours (accent blue, violet, cyan on navy): Material components (top app bars,
 * lists, sliders, segmented buttons, chips, snackbars, switches) take these, so Android screens look like Android while
 * keeping the app's colours. Surfaces sit on [AppBackground]'s navy / pale blue.
 */
private val darkScheme = darkColorScheme(
    primary = Theme.accent, onPrimary = Color.White,
    primaryContainer = Color(0xFF2B3F7A), onPrimaryContainer = Color(0xFFDCE3FF),
    secondary = Theme.violet, onSecondary = Color.White,
    secondaryContainer = Color(0xFF3A2D6E), onSecondaryContainer = Color(0xFFE6DEFF),
    tertiary = Theme.cyan, onTertiary = Color(0xFF00363F),
    tertiaryContainer = Color(0xFF0E4A57), onTertiaryContainer = Color(0xFFB8EEFF),
    background = Color(0xFF080D1F), onBackground = Color(0xFFE3E6F2),
    surface = Color(0xFF0B1328), onSurface = Color(0xFFE3E6F2),
    surfaceVariant = Color(0xFF2A3350), onSurfaceVariant = Color(0xFFB6BCD2),
    surfaceContainerLowest = Color(0xFF060A18), surfaceContainerLow = Color(0xFF111A33),
    surfaceContainer = Color(0xFF16203B), surfaceContainerHigh = Color(0xFF1C2744), surfaceContainerHighest = Color(0xFF232F4F),
    outline = Color(0xFF7F87A3), outlineVariant = Color(0xFF353F5E),
    error = Color(0xFFFF8A80), onError = Color(0xFF5C0A05), errorContainer = Color(0xFF8C1D18), onErrorContainer = Color(0xFFFFDAD6),
    inverseSurface = Color(0xFFE3E6F2), inverseOnSurface = Color(0xFF1C2238), inversePrimary = Color(0xFF3D5BB8),
)

private val lightScheme = lightColorScheme(
    primary = Color(0xFF3D5BB8), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE3FF), onPrimaryContainer = Color(0xFF0E1A47),
    secondary = Color(0xFF6A4FD0), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6DEFF), onSecondaryContainer = Color(0xFF21115A),
    tertiary = Color(0xFF00677A), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFB8EEFF), onTertiaryContainer = Color(0xFF001F26),
    background = Color(0xFFF7F5FF), onBackground = Color(0xFF1A1C24),
    surface = Color(0xFFF7F8FF), onSurface = Color(0xFF1A1C24),
    surfaceVariant = Color(0xFFE1E3F0), onSurfaceVariant = Color(0xFF454857),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF1F3FC),
    surfaceContainer = Color(0xFFEBEEF9), surfaceContainerHigh = Color(0xFFE5E8F4), surfaceContainerHighest = Color(0xFFDFE2EF),
    outline = Color(0xFF757889), outlineVariant = Color(0xFFC5C7D6),
    error = Color(0xFFBA1A1A), onError = Color.White, errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
    inverseSurface = Color(0xFF2F313A), inverseOnSurface = Color(0xFFF0F0FA), inversePrimary = Color(0xFFB4C4FF),
)

@Composable
fun HomaticTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val scheme = if (dark) darkScheme else lightScheme
    CompositionLocalProvider(LocalPalette provides if (dark) darkPalette else lightPalette) {
        MaterialTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), content = content)
    }
}

/** Navy (dark) / pale blue (light) gradient with the violet and cyan glows (iOS `AppBackground`). */
@Composable
fun AppBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit = {}) {
    val dark = LocalPalette.current.dark
    val base = if (dark) listOf(Color(0xFF0F1A36), Color(0xFF080D1F)) else listOf(Color(0xFFEDF2FF), Color(0xFFF7F5FF))
    Box(
        modifier.drawBehind {
            drawRect(Brush.verticalGradient(base))
            val density = this
            drawRect(Brush.radialGradient(listOf(Theme.violet.copy(alpha = if (dark) 0.22f else 0.10f), Color.Transparent),
                center = Offset(size.width, 0f), radius = with(density) { 420.dp.toPx() }))
            drawRect(Brush.radialGradient(listOf(Theme.cyan.copy(alpha = if (dark) 0.14f else 0.08f), Color.Transparent),
                center = Offset(0f, size.height), radius = with(density) { 460.dp.toPx() }))
        },
        content = content,
    )
}

/**
 * The dashboard card surface (Material 3 filled card with depth): a solid tonal surface a step above the app
 * background, a soft 2 dp shadow, a 1 dp outline, and an optional state tint on top.
 */
fun Modifier.glass(palette: Palette, shape: Shape = Theme.cardShape, tint: Color? = null): Modifier =
    this.shadow(2.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = if (palette.dark) 0.5f else 0.18f), spotColor = Color.Black.copy(alpha = if (palette.dark) 0.5f else 0.18f))
        .background(palette.cardSurface, shape)
        .then(if (tint != null) Modifier.background(tint.copy(alpha = 0.12f), shape) else Modifier)
        .border(1.dp, palette.cardOutline, shape)

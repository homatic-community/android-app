package com.istvanmakary.homatic.ui.icons

import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.int

/**
 * Home Assistant's own icon set (Material Design Icons webfont, shared with the iOS plugin runtime). Android has no
 * SF Symbols; MDI is what HA itself draws, so `mdi:` names render as configured.
 */
object Mdi {
    @Volatile private var codepoints: Map<String, Int>? = null
    @Volatile private var family: FontFamily? = null

    fun family(context: Context): FontFamily = family ?: FontFamily(Font("mdi/materialdesignicons-webfont.ttf", context.assets)).also { family = it }

    /** "mdi:lightbulb" / "lightbulb" → codepoint; null if unknown. */
    fun codepoint(context: Context, name: String): Int? {
        val map = codepoints ?: load(context).also { codepoints = it }
        return map[name.removePrefix("mdi:")]
    }

    private fun load(context: Context): Map<String, Int> =
        context.assets.open("mdi/mdi-codepoints.json").use { s ->
            parseJson(s.readBytes().decodeToString()).obj.orEmpty().mapNotNull { (k, v) -> v.int?.let { k to it } }.toMap()
        }
}

/** An MDI glyph `size` big; unknown names fall back to `mdi:help-circle-outline`. */
@Composable
fun MdiIcon(name: String, tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val cp = Mdi.codepoint(ctx, name) ?: Mdi.codepoint(ctx, "help-circle-outline") ?: return
    // Glyph size in dp: icons follow the layout, not the font scale (iOS UIScale keeps them too).
    val px = with(LocalDensity.current) { size.toSp() }
    Text(
        String(Character.toChars(cp)),
        modifier = modifier.size(size),
        style = TextStyle(fontFamily = Mdi.family(ctx), fontSize = px, color = tint, textAlign = TextAlign.Center,
            lineHeight = px),
    )
}

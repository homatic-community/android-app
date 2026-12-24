package com.istvanmakary.homatic.ui.icons

import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.format.Icons
import com.istvanmakary.homatic.core.format.MdiCodepoints

/**
 * Home Assistant's own icon set (Material Design Icons webfont, shared with the iOS plugin runtime). Android has no
 * SF Symbols; MDI is what HA itself draws, so `mdi:` names render as configured.
 */
object Mdi {
    @Volatile private var table: MdiCodepoints? = null
    @Volatile private var family: FontFamily? = null

    fun family(context: Context): FontFamily =
        family ?: FontFamily(Font("mdi/materialdesignicons-webfont.ttf", context.assets)).also { family = it }

    fun codepoints(context: Context): MdiCodepoints = table ?: synchronized(this) {
        table ?: context.assets.open("mdi/mdi-codepoints.json").use { MdiCodepoints.parse(it.readBytes().decodeToString()) }.also { table = it }
    }
}

/** An MDI glyph `size` big (unknown names: `help-circle-outline`, like the web). */
@Composable
fun MdiIcon(name: String?, tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    // Glyph size in dp: icons follow the layout, not the font scale.
    val px = with(LocalDensity.current) { size.toSp() }
    Text(
        Mdi.codepoints(ctx).glyph(name),
        modifier = modifier.size(size),
        style = TextStyle(fontFamily = Mdi.family(ctx), fontSize = px, lineHeight = px, color = tint, textAlign = TextAlign.Center),
    )
}

/** The card / entity icon: config `icon`, else the entity's own, else HA's default for its domain and state. */
@Composable
fun EntityIcon(icon: String?, entity: Entity?, tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) =
    MdiIcon(Icons.mdiName(icon, entity), tint, size, modifier)

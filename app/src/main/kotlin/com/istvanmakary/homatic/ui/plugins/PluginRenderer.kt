package com.istvanmakary.homatic.ui.plugins

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.capabilities.PluginCapabilities
import com.istvanmakary.homatic.plugins.host.PluginHost
import com.istvanmakary.homatic.plugins.install.PluginMount
import com.istvanmakary.homatic.plugins.render.PluginConfigPath
import com.istvanmakary.homatic.plugins.render.PluginNode
import com.istvanmakary.homatic.plugins.render.PluginTree
import com.istvanmakary.homatic.ui.cards.CardView
import com.istvanmakary.homatic.ui.cards.EntitiesCardRow
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Palette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.JsonNull

/** Sends a callback (`{"$cb": n}`) back to the plugin. Null: callbacks are off (cached first paint, error state). */
typealias PluginDispatch = (cb: Int, payload: JSON) -> Unit

/**
 * What the renderer needs from the card root beyond callbacks: what the card may read (Image), its config (ChildCard)
 * and whether the user just interacted with it (Modal).
 */
class PluginContext(
    val caps: PluginCapabilities? = null,
    val config: JSON = JsonNull,
    /** True right after a user interaction in this card (a callback was dispatched within the last moments). */
    val recentInteraction: () -> Boolean = { false },
)

val LocalPluginDispatch = staticCompositionLocalOf<PluginDispatch?> { null }
val LocalPluginContext = staticCompositionLocalOf { PluginContext() }

/** Where a node sits: stacks give their children the scope, so `Spacer` and `fillWidth` can share the free room. */
sealed interface PluginParent {
    data object None : PluginParent
    /** `siblingsFill`: another child of the stack has `fillWidth` / `fillHeight`, so a Spacer gets no more than its minimum. */
    /** Inside a [PluginHStack]: children say how they share the width with [hstackRole]. */
    class Row(val siblingsFill: Boolean = false) : PluginParent
    class Col(val scope: ColumnScope, val siblingsFill: Boolean = false) : PluginParent
}

/** Colour tokens of the primitive schema, in the app's palette (iOS `PluginColors`). */
object PluginColors {
    /** A colour token or `#rrggbb[aa]`; null for anything else (and "none"). */
    fun color(token: String?, palette: Palette): Color? = when (token) {
        "primary" -> palette.primary
        "secondary", "off" -> palette.secondary
        "accent" -> Theme.accent
        "on" -> if (palette.dark) Color(0xFFFFD60A) else Color(0xFFFFCC00)
        "success" -> if (palette.dark) Color(0xFF30D158) else Color(0xFF34C759)
        "warning" -> if (palette.dark) Color(0xFFFF9F0A) else Color(0xFFFF9500)
        "error" -> if (palette.dark) Color(0xFFFF453A) else Color(0xFFFF3B30)
        null -> null
        else -> if (token.startsWith("#")) hex(token) else null
    }

    fun color(j: JSON?, palette: Palette): Color? = color(j.string, palette)

    /** `#rrggbb` / `#rrggbbaa`. */
    fun hex(s: String): Color? {
        val h = s.drop(1)
        if (h.length != 6 && h.length != 8) return null
        val v = h.toLongOrNull(16) ?: return null
        val rgba = if (h.length == 6) (v shl 8) or 0xFF else v
        return Color(
            red = ((rgba shr 24) and 0xFF) / 255f, green = ((rgba shr 16) and 0xFF) / 255f,
            blue = ((rgba shr 8) and 0xFF) / 255f, alpha = (rgba and 0xFF) / 255f,
        )
    }

    /** Default series / segment colours, in order. */
    fun series(palette: Palette): List<Color> = listOf(
        Theme.accent, color("warning", palette)!!, color("success", palette)!!,
        if (palette.dark) Color(0xFFBF5AF2) else Color(0xFFAF52DE), if (palette.dark) Color(0xFFFF375F) else Color(0xFFFF2D55),
        if (palette.dark) Color(0xFF40C8E0) else Color(0xFF30B0C7), color("on", palette)!!, color("error", palette)!!,
    )
}

internal fun Map<String, JSON>.cb(k: String): Int? = this[k]["\$cb"].int
internal fun Map<String, JSON>.dp(k: String): Dp? = this[k].double?.toFloat()?.dp
internal val Map<String, JSON>.isDisabled: Boolean get() = this["disabled"].bool == true
internal val Map<String, JSON>.a11y: String? get() = this["accessibilityLabel"].string

/** A plugin tree's top level, laid out like a VStack. */
@Composable
fun PluginTreeView(tree: PluginTree, modifier: Modifier = Modifier) {
    val root by tree.rootFlow.collectAsState()
    Column(modifier, horizontalAlignment = Alignment.Start) {
        for (id in root) key(id) { PluginNodeView(tree, id, PluginParent.Col(this)) }
    }
}

/**
 * One primitive → Compose, driven by the node's own flows: a commit that touches one node recomposes that node only.
 * Plugins can't present anything outside their card except a host sheet (`Modal`, only right after a tap in the card):
 * no links, alerts or overlays.
 */
@Composable
fun PluginNodeView(tree: PluginTree, id: Int, parent: PluginParent = PluginParent.None) {
    val node = tree.node(id) ?: return
    val props by node.propsFlow.collectAsState()
    val kids by node.childrenFlow.collectAsState()
    val dispatch = LocalPluginDispatch.current
    when (node.type) {
        "Modal" -> PluginModal(tree, props, kids, dispatch)
        "Spacer" -> PluginSpacer(props, parent)
        else -> Styled(node.type, props, parent) {
            when (node.type) {
                "VStack" -> Column(
                    horizontalAlignment = hAlign(props), verticalArrangement = Arrangement.spacedBy((props["spacing"].double ?: 0.0).toFloat().dp),
                ) { Children(tree, kids, "fillHeight") { PluginParent.Col(this, it) } }
                "HStack" -> PluginHStack((props["spacing"].double ?: 0.0).toFloat().dp, vAlign(props)) {
                    Children(tree, kids, "fillWidth") { PluginParent.Row(it) }
                }
                "ZStack" -> Box(contentAlignment = align9(props["align"].string)) { Children(tree, kids) { PluginParent.None } }
                "ScrollView" -> PluginScroll(tree, props, kids)
                "Text" -> PluginTextView(props, labelOf(tree, kids))
                "Icon" -> {
                    val size = (props["size"].double ?: 17.0).toFloat().dp
                    MdiIcon(props["name"].string, PluginColors.color(props["color"], LocalPalette.current) ?: LocalPalette.current.primary, size)
                }
                "Button" -> PluginButton(props, labelOf(tree, kids), dispatch)
                "Toggle" -> PluginToggle(props, dispatch)
                "Pressable" -> PluginPressable(props, dispatch) { Column { Children(tree, kids) { PluginParent.Col(this) } } }
                "Swipe" -> PluginSwipe(props, dispatch) { Column { Children(tree, kids) { PluginParent.Col(this) } } }
                "Pager" -> PluginPager(tree, props, kids, dispatch)
                "Slider" -> PluginSlider(props, dispatch)
                "Picker" -> PluginPicker(props, dispatch)
                "DatePicker" -> PluginDatePicker(props, dispatch)
                "TextField" -> PluginTextField(props, dispatch)
                "Progress" -> PluginProgress(props)
                "Path" -> PluginPathView(props)
                "Chart" -> PluginChart(props, dispatch)
                "Image" -> PluginImage(props)
                "RadarMap" -> PluginRadarMap(props)
                "ChildCard" -> PluginChildCard(props)
                else -> {} // validated away; never reached
            }
        }
    }
}

/** `fills`: whether a child has `fillWidth` (in a row) / `fillHeight` (in a column) - read once per children change. */
@Composable
private inline fun Children(tree: PluginTree, kids: List<Int>, fillKey: String? = null, crossinline parent: (Boolean) -> PluginParent) {
    val fills = fillKey != null && kids.any { tree.node(it)?.props?.get(fillKey).bool == true }
    for (id in kids) key(id) { PluginNodeView(tree, id, parent(fills)) }
}

/** Concatenated text children (`Text`, `Button`), live: a text node's value changes without its parent changing. */
@Composable
private fun labelOf(tree: PluginTree, kids: List<Int>): String {
    val initial = remember(tree, kids) { kids.joinToString("") { tree.node(it)?.text ?: "" } }
    val flow = remember(tree, kids) {
        val fs = kids.mapNotNull { tree.node(it)?.propsFlow }
        if (fs.isEmpty()) flowOf("") else combine(fs) { arr -> arr.joinToString("") { it["value"].string ?: "" } }
    }
    return flow.collectAsState(initial).value
}

/**
 * A Spacer only gets what its siblings leave (like the web renderer's fitRows): next to a `fillWidth` / `fillHeight`
 * sibling it keeps its minimum length only.
 */
@Composable
private fun PluginSpacer(p: Map<String, JSON>, parent: PluginParent) {
    val min = (p["minLength"].double ?: 0.0).toFloat().dp
    when (parent) {
        is PluginParent.Row -> Spacer(Modifier.hstackRole(HStackRole.Spacer(with(LocalDensity.current) { min.roundToPx() })))
        is PluginParent.Col -> with(parent.scope) { Spacer(if (parent.siblingsFill) Modifier.height(min) else Modifier.weight(1f).heightIn(min = min)) }
        PluginParent.None -> Spacer(Modifier.size(min))
    }
}

private fun hAlign(p: Map<String, JSON>): Alignment.Horizontal = when (p["align"].string) {
    "center" -> Alignment.CenterHorizontally
    "trailing" -> Alignment.End
    else -> Alignment.Start
}

private fun vAlign(p: Map<String, JSON>): Alignment.Vertical = when (p["align"].string) {
    "top" -> Alignment.Top
    "bottom" -> Alignment.Bottom
    else -> Alignment.CenterVertically
}

internal fun align9(s: String?): Alignment = when (s) {
    "topLeading" -> Alignment.TopStart
    "top" -> Alignment.TopCenter
    "topTrailing" -> Alignment.TopEnd
    "leading" -> Alignment.CenterStart
    "trailing" -> Alignment.CenterEnd
    "bottomLeading" -> Alignment.BottomStart
    "bottom" -> Alignment.BottomCenter
    "bottomTrailing" -> Alignment.BottomEnd
    else -> Alignment.Center
}

private fun textAlignment(p: Map<String, JSON>): String = p["alignment"].string ?: "leading"

/** Where content sits when `fillWidth` / `fillHeight` gives it more room than it needs. */
private fun frameAlignment(type: String, p: Map<String, JSON>): Alignment = when (type) {
    "Text" -> when (textAlignment(p)) { "center" -> Alignment.Center; "trailing" -> Alignment.CenterEnd; else -> Alignment.CenterStart }
    "ZStack" -> align9(p["align"].string)
    "VStack" -> when (p["align"].string) { "center" -> Alignment.TopCenter; "trailing" -> Alignment.TopEnd; else -> Alignment.TopStart }
    "HStack", "ScrollView", "Pressable", "Swipe", "Pager", "ChildCard" -> Alignment.TopStart
    else -> Alignment.Center
}

/**
 * Where content sits in a fixed `width` / `height`, as in the web renderer: a stack's content centred along its axis and
 * placed by `align` across it, a ZStack by `align`, a Text by `alignment`; anything else centred.
 */
private fun fixedFrameAlignment(type: String, p: Map<String, JSON>): Alignment = when (type) {
    "Text", "ZStack" -> frameAlignment(type, p)
    "VStack" -> when (p["align"].string) { "center" -> Alignment.Center; "trailing" -> Alignment.CenterEnd; else -> Alignment.CenterStart }
    "HStack" -> when (p["align"].string) { "top" -> Alignment.TopCenter; "bottom" -> Alignment.BottomCenter; else -> Alignment.Center }
    else -> Alignment.Center
}

/** Fixed modifier order: padding → size → background → border → opacity → offset. */
@Composable
private fun Styled(type: String, p: Map<String, JSON>, parent: PluginParent, content: @Composable BoxScope.() -> Unit) {
    val palette = LocalPalette.current
    val radius = (p["cornerRadius"].double ?: 0.0).toFloat().dp
    val shape = RoundedCornerShape(radius)
    val bg = if (p["background"].string == "none") null else PluginColors.color(p["background"], palette)
    val border = PluginColors.color(p["borderColor"], palette)
    val borderWidth = (p["borderWidth"].double ?: 0.0).toFloat()
    val fillW = p["fillWidth"].bool == true
    val fillH = p["fillHeight"].bool == true
    val w = p.dp("width")
    val h = p.dp("height")
    var m: Modifier = Modifier
    val ox = (p["offsetX"].double ?: 0.0).toFloat()
    val oy = (p["offsetY"].double ?: 0.0).toFloat()
    if (ox != 0f || oy != 0f) m = m.offset(ox.dp, oy.dp)
    val opacity = (p["opacity"].double ?: 1.0).toFloat()
    if (opacity < 1f) m = m.alpha(opacity.coerceIn(0f, 1f))
    if (border != null && borderWidth > 0) m = m.border(borderWidth.dp, border, shape)
    if (bg != null) m = m.background(bg.copy(alpha = bg.alpha * (p["backgroundOpacity"].double ?: 0.15).toFloat().coerceIn(0f, 1f)), shape)
    // Inside a stack a `fill` shares the room left by its siblings (SwiftUI's flexible frame); elsewhere it takes all of it.
    m = when {
        fillW && parent is PluginParent.Row -> m.hstackRole(HStackRole.Fill)
        // Text and nested stacks wrap inside what the fixed siblings leave (SwiftUI's layout priority).
        parent is PluginParent.Row && w == null && type in flexibleInRow -> m.hstackRole(HStackRole.Flexible)
        fillW -> m.fillMaxWidth()
        else -> m
    }
    m = when {
        fillH && parent is PluginParent.Col -> with(parent.scope) { m.weight(1f) }
        fillH -> m.fillMaxHeight()
        else -> m
    }
    val pad = (p["padding"].double ?: 0.0).toFloat().dp
    Box(m, contentAlignment = frameAlignment(type, p)) {
        val inner: @Composable BoxScope.() -> Unit = { Box(Modifier.padding(pad)) { content() } }
        if (w != null || h != null) {
            val size = if (w != null && h != null) Modifier.size(w, h) else if (w != null) Modifier.widthFixed(w) else Modifier.heightFixed(h!!)
            Box(size, contentAlignment = fixedFrameAlignment(type, p), content = inner)
        } else inner()
    }
}

/** Children that wrap / shrink in an `HStack` instead of taking their full natural width first. */
private val flexibleInRow = setOf("Text", "VStack", "HStack", "ZStack")

private fun Modifier.widthFixed(w: Dp) = this.then(Modifier.widthIn(min = w, max = w))
private fun Modifier.heightFixed(h: Dp) = this.then(Modifier.heightIn(min = h, max = h))

/** `Text`: the style names are iOS's text styles; `size` is a fixed size that still follows the font scale. */
@Composable
private fun PluginTextView(p: Map<String, JSON>, label: String) {
    val palette = LocalPalette.current
    val size = p["size"].double
    var style = when {
        size != null -> TextStyle(fontSize = size.toFloat().sp)
        else -> when (p["style"].string) {
            "title" -> TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            "headline" -> Typo.cardTitle
            "subheadline" -> TextStyle(fontSize = 15.sp)
            "caption" -> Typo.caption
            else -> TextStyle(fontSize = 17.sp)
        }
    }
    when (p["weight"].string) {
        "regular" -> style = style.copy(fontWeight = FontWeight.Normal)
        "medium" -> style = style.copy(fontWeight = FontWeight.Medium)
        "semibold" -> style = style.copy(fontWeight = FontWeight.SemiBold)
        "bold" -> style = style.copy(fontWeight = FontWeight.Bold)
    }
    if (p["monospacedDigit"].bool == true) style = style.copy(fontFeatureSettings = "tnum")
    val lines = p["lineLimit"].int
    Text(
        label, style = style, color = PluginColors.color(p["color"], palette) ?: palette.primary,
        textAlign = when (textAlignment(p)) { "center" -> TextAlign.Center; "trailing" -> TextAlign.End; else -> TextAlign.Start },
        maxLines = lines ?: Int.MAX_VALUE, overflow = if (lines != null) TextOverflow.Ellipsis else TextOverflow.Clip,
    )
}

@Composable
private fun PluginButton(p: Map<String, JSON>, label: String, dispatch: PluginDispatch?) {
    val off = p.isDisabled || dispatch == null
    val shape = RoundedCornerShape(if (p["variant"].string == "prominent") 10.dp else 8.dp)
    val variant = p["variant"].string
    val bg = when (variant) { "bordered" -> Theme.accent.copy(alpha = 0.15f); "prominent" -> Theme.accent; else -> Color.Transparent }
    val fg = if (variant == "prominent") Color.White else Theme.accent
    val pad = if (variant == "bordered" || variant == "prominent") PaddingValues(horizontal = 12.dp, vertical = 6.dp) else PaddingValues(0.dp)
    Box(
        Modifier.alpha(if (off) 0.4f else 1f).clip(shape).background(bg)
            .clickable(enabled = !off, ) {
                p.cb("onPress")?.let { dispatch?.invoke(it, JsonObjectEmpty) }
            }
            .semantics { contentDescription = p.a11y ?: label }.padding(pad),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium), color = fg) }
}

internal val JsonObjectEmpty: JSON = kotlinx.serialization.json.JsonObject(emptyMap())

/** Native-owned: the switch flips at once, the plugin hears `onChange` and sends the real value back later. */
@Composable
private fun PluginToggle(p: Map<String, JSON>, dispatch: PluginDispatch?) {
    val value = p["value"].bool ?: false
    var local by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(value) { local = null }
    LaunchedEffect(local) {
        // No confirming value within 5 s (call failed or ignored): fall back to the plugin's value.
        if (local != null) { delay(5_000); local = null }
    }
    Switch(
        checked = local ?: value,
        onCheckedChange = { v ->
            local = v
            p.cb("onChange")?.let { dispatch?.invoke(it, kotlinx.serialization.json.JsonObject(mapOf("value" to kotlinx.serialization.json.JsonPrimitive(v)))) }
        },
        enabled = !p.isDisabled && dispatch != null,
        colors = SwitchDefaults.colors(checkedTrackColor = Theme.accent, checkedThumbColor = Color.White),
        modifier = Modifier.semantics { contentDescription = p.a11y ?: "" },
    )
}

@Composable
private fun PluginScroll(tree: PluginTree, p: Map<String, JSON>, kids: List<Int>) {
    val spacing = (p["spacing"].double ?: 0.0).toFloat().dp
    if (p["axis"].string == "horizontal") {
        PluginHStack(spacing, Alignment.Top, Modifier.horizontalScroll(rememberScrollState())) {
            Children(tree, kids) { PluginParent.Row() }
        }
    } else {
        val max = p["maxHeight"].double?.toFloat()?.dp
        Column(
            (if (max != null) Modifier.heightIn(max = max).verticalScroll(rememberScrollState()) else Modifier),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) { Children(tree, kids) { PluginParent.Col(this) } }
    }
}

/**
 * `ChildCard`: a card config from the plugin's own config, drawn by the app like any dashboard card; with `as: "row"`
 * an entities-card row (entity id, `{entity, …}` or `{type, …}` incl. `custom:` rows), drawn like in an entities card.
 */
@Composable
private fun PluginChildCard(p: Map<String, JSON>) {
    val ctx = LocalPluginContext.current
    val path = p["configPath"].string ?: return
    if (p["as"].string == "row") {
        val row = PluginConfigPath.row(ctx.config, path) ?: return
        // An installed plugin's `custom:` row comes first (plugin rows often carry an `entity` key too).
        val plugin = rememberInstalledPlugin(row["type"].string, PluginMount.row)
        if (plugin != null) PluginCardView(row, plugin, Modifier.padding(vertical = 4.dp), PluginMount.row)
        else EntitiesCardRow(row)
    } else {
        PluginConfigPath.card(ctx.config, path)?.let { CardView(PluginConfigPath.applyOverrides(it, p["overrides"]) { id -> ctx.caps?.canRead(id) == true }) }
    }
}

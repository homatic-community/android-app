package com.istvanmakary.homatic.ui.cards

import com.istvanmakary.homatic.ui.common.toggled
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.ui.camera.CameraFeed
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.cards.TileLogic
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.lovelace.Actions
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.tr
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.entityState
import com.istvanmakary.homatic.ui.icons.EntityIcon
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.images.HAImage
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.color
import com.istvanmakary.homatic.ui.theme.glass
import kotlinx.coroutines.delay

/**
 * Tile family and the classic entity cards (iOS `EntityCards.swift` / `TileFeatures.swift`). Not here: `sensor`
 * (iOS InfoCards, needs the spark chart), `markdown`, `mushroom-template-card` (template rendering).
 */
object EntityCards {
    private val tile: CardRenderer = { c -> TileCard(c) }

    val renderers: Map<String, CardRenderer> = buildMap {
        for (t in listOf(
            "tile", "custom:mushroom-light-card", "custom:mushroom-climate-card", "custom:mushroom-entity-card",
            "custom:mushroom-fan-card", "custom:mushroom-cover-card", "custom:mushroom-lock-card",
            "custom:mushroom-media-player-card", "custom:mushroom-person-card", "custom:mushroom-select-card",
            "custom:mushroom-number-card", "custom:mushroom-alarm-control-panel-card", "custom:mushroom-update-card",
            "entity",
        )) put(t, tile)
        put("custom:bubble-card") { c -> if (c["card_type"].string != "pop-up") TileCard(c) }
        put("button") { c -> ButtonCard(c) }
        put("entity-button") { c -> ButtonCard(c) }
        put("heading") { c -> HeadingCard(c) }
        put("custom:mushroom-title-card") { c -> MushroomTitleCard(c) }
        put("entities") { c -> EntitiesCard(c) }
        put("glance") { c -> GlanceCard(c) }
        put("gauge") { c -> GaugeCard(c) }
        put("weather-forecast") { c -> WeatherCard(c) }
        put("picture-entity") { c -> PictureEntityCard(c) }
        put("picture-glance") { c -> PictureEntityCard(c) }
        put("custom:mini-media-player") { c -> MediaCard(c) }
        put("media-control") { c -> MediaCard(c) }
    }
}

/** A plain tinted-card-free surface: iOS `.card()` (padding 12). */
@Composable
private fun SurfaceCard(modifier: Modifier = Modifier, padding: Dp = 12.dp, content: @Composable () -> Unit) =
    TintedCard(null, modifier, padding, content)

@Composable
private fun toggleDefault(e: Entity?): String = e?.let { if (Actions.isToggleable(it.domain)) "toggle" else "more-info" } ?: "none"

/** Button card: big icon, name, optional state. */
@Composable
fun ButtonCard(config: JSON) {
    val palette = LocalPalette.current
    val id = config["entity"].string
    val e = id?.let { entityState(it).value }
    val color = e?.let { Format.stateColor(it, config["color"].string) }?.color
    val tint = if (e != null && Format.tintsCard(e)) color else null
    val iconSize = TileLogic.buttonIconSize(config).dp
    ActionArea(config, id, Modifier.fillMaxWidth().glass(palette, tint = tint), toggleDefault(e)) {
        Column(
            Modifier.fillMaxWidth().defaultMinSize(minHeight = 40.dp).padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            if (config["show_icon"].bool != false) {
                Box(Modifier.height(iconSize), contentAlignment = Alignment.Center) {
                    PendingIndicator(iconSize) { EntityIcon(config["icon"].string, e, color ?: palette.secondary, iconSize) }
                }
            }
            if (config["show_name"].bool != false) {
                Text(config["name"].string ?: e?.name ?: "", style = Typo.caption, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (config["show_state"].bool == true && e != null) {
                Text(Format.stateText(e), style = Typo.caption, color = palette.secondary)
            }
        }
    }
}

/** An icon filled with the accent gradient (iOS `Theme.accentGradient` foreground style). */
@Composable
private fun GradientIcon(name: String, size: Dp) {
    Box(
        Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
            drawContent()
            drawRect(Theme.accentGradient, blendMode = BlendMode.SrcIn)
        },
    ) { MdiIcon(name, Color.White, size) }
}

/** Heading card: icon + title (or a smaller grey subtitle), navigate chevron, right-aligned entity badges. */
@Composable
fun HeadingCard(config: JSON) {
    val palette = LocalPalette.current
    val subtitle = config["heading_style"].string == "subtitle"
    ActionArea(config, null, Modifier.fillMaxWidth(), "none") {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            config["icon"].string?.let { icon ->
                if (subtitle) MdiIcon(icon, palette.secondary, 21.dp) else GradientIcon(icon, 21.dp)
            }
            Text(config["heading"].string ?: "", style = if (subtitle) Typo.sectionSubtitle else Typo.sectionTitle, color = if (subtitle) palette.secondary else palette.primary)
            if (config["tap_action"]["action"].string == "navigate") MdiIcon("mdi:chevron-right", palette.secondary, 14.dp)
            Spacer(Modifier.weight(1f))
            config["badges"].array.orEmpty().forEach { b -> HeadingBadge(b) }
        }
    }
}

@Composable
private fun HeadingBadge(b: JSON) {
    val palette = LocalPalette.current
    if (!com.istvanmakary.homatic.ui.visibleWhen(b["visibility"])) return
    if (b["type"].string == "button") {
        // A button badge (generated area views: all lights on / off): icon + text, runs its tap_action.
        val tint = b["color"].string?.let { Format.namedColor(it) }?.color ?: palette.secondary
        ActionArea(b, null, Modifier.clip(CircleShape), "none") {
            androidx.compose.material3.Surface(shape = CircleShape, color = androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    b["icon"].string?.let { MdiIcon(it, tint, 16.dp) }
                    b["text"].string?.let { Text(it, style = Typo.caption, color = androidx.compose.material3.MaterialTheme.colorScheme.onSecondaryContainer) }
                }
            }
        }
        return
    }
    val id = b["entity"].string ?: b.string ?: return
    val e = entityState(id).value
    ActionArea(if (b.string != null) jsonOf() else b, id) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (b["show_icon"].bool != false) {
                PendingIndicator(16.dp) { EntityIcon(b["icon"].string, e, Format.badgeColor(e, b["color"].string)?.color ?: palette.secondary, 16.dp) }
            }
            if (b["show_state"].bool != false) Text(Format.stateText(e), style = Typo.caption, color = palette.secondary)
        }
    }
}

/** Mushroom title card: title + subtitle, both rendered as live templates (iOS `TemplateText`; nothing until the first result). */
@Composable
fun MushroomTitleCard(config: JSON) {
    val palette = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        config["title"].string?.let { t -> TemplateText(t) { Text(it, style = Typo.sectionTitle, color = palette.primary) } }
        config["subtitle"].string?.let { s -> TemplateText(s) { Text(it, style = Typo.sectionSubtitle, color = palette.secondary) } }
    }
}

/** Entities card: title, then divider / section / entity rows. */
@Composable
fun EntitiesCard(config: JSON) {
    val palette = LocalPalette.current
    SurfaceCard {
        Column {
            config["title"].string?.let { Text(it, style = Typo.cardTitle, color = palette.primary, modifier = Modifier.padding(bottom = 6.dp)) }
            config["entities"].array.orEmpty().forEach { row -> EntitiesCardRow(row) }
            // A `buttons` footer (scenes on the generated default dashboard): its entities as rows below a divider.
            val footer = config["footer"]["entities"].array.orEmpty()
            if (footer.isNotEmpty()) {
                Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(0.5.dp).background(palette.separator))
                footer.forEach { row -> (row.string ?: row["entity"].string)?.let { EntityRow(it, jsonOf("entity" to it)) } }
            }
        }
    }
}

/** One row of an entities card: divider, section, or an entity row (an entity id or `{entity, ...}`). */
@Composable
fun EntitiesCardRow(row: JSON) {
    val palette = LocalPalette.current
    val type = row["type"].string
    val id = row.string ?: row["entity"].string
    when {
        type == "divider" -> Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(0.5.dp).background(palette.separator))
        type == "section" -> Text(row["label"].string ?: "", style = Typo.caption, color = palette.secondary, modifier = Modifier.padding(top = 8.dp))
        type != null && type.startsWith("custom:") -> {
            // A community plugin's entities-card row, if one is installed for it.
            val plugin = com.istvanmakary.homatic.ui.plugins.rememberInstalledPlugin(type, com.istvanmakary.homatic.plugins.install.PluginMount.row)
            if (plugin != null) com.istvanmakary.homatic.ui.plugins.PluginCardView(row, plugin, placement = com.istvanmakary.homatic.plugins.install.PluginMount.row)
            else if (id != null) EntityRow(id, row) else Text(type, style = Typo.caption, color = palette.secondary)
        }
        id != null -> EntityRow(id, if (row.string == null) row else jsonOf("entity" to id))
    }
}

@Composable
fun EntityRow(id: String, config: JSON) {
    val store = LocalStore.current
    val palette = LocalPalette.current
    val e = entityState(id).value
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val toggles = e.domain in TileLogic.rowToggleDomains && !e.isUnavailable
    ActionArea(config, id, Modifier.fillMaxWidth()) {
        // The toggle's touch area (96 dp wide, the whole 44 dp row height) fills the row without changing its height
        // (iOS: 96 x 48 behind the switch; touch targets can't reach past the row's bounds here).
        Row(Modifier.fillMaxWidth().padding(vertical = if (toggles) 0.dp else 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
                PendingIndicator(20.dp) { EntityIcon(config["icon"].string, e, Format.stateColor(e)?.color ?: palette.secondary, 20.dp) }
            }
            Text(config["name"].string ?: e.name, style = Typo.rowName, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            val attr = config["attribute"].string
            if (toggles) {
                // A near miss beside the switch toggles too, instead of opening the details.
                Box(
                    Modifier.size(width = 96.dp, height = 44.dp)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            haptics.toggled(e.state != "on"); store.toggle(e)
                        },
                    contentAlignment = Alignment.CenterEnd,
                ) { Switch(checked = e.state == "on", onCheckedChange = { store.toggle(e) }) }
            } else if (e.domain in setOf("button", "input_button", "script", "scene") && !e.isUnavailable && attr == null) {
                // Like the frontend's scene / script / button rows: a button instead of the last-triggered time.
                androidx.compose.material3.FilledTonalButton(
                    onClick = { store.toggle(e) },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp),
                ) { Text(tr("Run"), style = Typo.rowValue) }
            } else {
                Text(
                    if (attr != null) Format.attributeText(e, attr) ?: "–" else Format.stateText(e),
                    style = Typo.rowValue, color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Glance card: a row of name / icon / state columns. */
@Composable
fun GlanceCard(config: JSON) {
    val palette = LocalPalette.current
    SurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            config["title"].string?.let { Text(it, style = Typo.cardTitle, color = palette.primary) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                entityList(config["entities"]).forEach { (id, name) ->
                    val e = entityState(id).value
                    ActionArea(jsonOf("tap_action" to config["tap_action"]), id, Modifier.weight(1f)) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(name ?: e.name, style = Typo.caption, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            PendingIndicator(20.dp) { EntityIcon(null, e, Format.stateColor(e)?.color ?: palette.secondary, 20.dp) }
                            if (config["show_state"].bool != false) Text(Format.stateText(e), style = Typo.tileValue, color = palette.secondary, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
}

/** Gauge card: a 270 degree ring filled green to red up to the value, the number inside, name below. */
@Composable
fun GaugeCard(config: JSON) {
    val palette = LocalPalette.current
    val id = config["entity"].string ?: ""
    val e = entityState(id).value
    val minV = config["min"].double ?: 0.0
    val maxV = config["max"].double ?: 100.0
    val v = e.numericState ?: minV
    val fraction = TileLogic.gaugeFraction(v, minV, maxV).toFloat()
    ActionArea(config, id, Modifier.fillMaxWidth().glass(palette)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.height(94.dp), contentAlignment = Alignment.Center) {
                val ring = listOf(Color(0xFF34C759), Color(0xFFFFCC00), Color(0xFFFF3B30))
                val cardColor = if (palette.dark) Color(0xFF1B2339) else Color(0xFFF1F4FB)
                Canvas(Modifier.requiredSize(105.dp)) { // square even though the box is shorter: the arc stays a circle under the dot
                    val w = 9.dp.toPx()
                    val inset = w / 2 + 2.dp.toPx()
                    val arc = Size(size.width - inset * 2, size.height - inset * 2)
                    val tl = Offset(inset, inset)
                    // The whole scale in green - yellow - red, a dot marks the value.
                    drawArc(
                        androidx.compose.ui.graphics.Brush.sweepGradient(
                            0f to ring[2], 0.125f to ring[2], 0.375f to ring[0], 0.625f to ring[1], 0.875f to ring[2], 1f to ring[2], center = center,
                        ),
                        135f, 270f, false, tl, arc, style = Stroke(w, cap = StrokeCap.Round),
                    )
                    val a = Math.toRadians(135.0 + 270.0 * fraction)
                    val r = arc.width / 2
                    val dot = Offset(center.x + (r * Math.cos(a)).toFloat(), center.y + (r * Math.sin(a)).toFloat())
                    val dotColor = if (fraction < 0.5f) androidx.compose.ui.graphics.lerp(ring[0], ring[1], fraction * 2) else androidx.compose.ui.graphics.lerp(ring[1], ring[2], (fraction - 0.5f) * 2)
                    drawCircle(cardColor, w * 0.95f, dot)
                    drawCircle(dotColor, w * 0.6f, dot)
                }
                // Fixed width inside the ring; long text shrinks to half the size (iOS minimumScaleFactor 0.5), then ellipsis.
                androidx.compose.foundation.text.BasicText(
                    Format.numberText(v, e.state),
                    modifier = Modifier.width(66.dp),
                    style = Typo.cardTitle.copy(fontSize = 21.sp, color = palette.primary, textAlign = TextAlign.Center),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 10.5.sp, maxFontSize = 21.sp, stepSize = 0.25.sp),
                )
            }
            Text(config["name"].string ?: e.name, style = Typo.caption, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Weather card: condition icon + word, name, temperature. */
@Composable
fun WeatherCard(config: JSON) {
    val palette = LocalPalette.current
    val id = config["entity"].string ?: ""
    val e = entityState(id).value
    val tint = when (e.state) {
        "sunny" -> Color(0xFFFFC107)
        "clear-night" -> Color(0xFFB39DDB)
        "rainy", "pouring", "snowy-rainy" -> Color(0xFF5AC8FA)
        "lightning", "lightning-rainy" -> Color(0xFFFFCC00)
        else -> palette.secondary
    }
    ActionArea(config, id, Modifier.fillMaxWidth().glass(palette)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            EntityIcon(null, e, tint, 38.dp)
            Column {
                Text(Format.stateWord(e.state), style = Typo.cardTitle, color = palette.primary)
                Text(config["name"].string ?: e.name, style = Typo.caption, color = palette.secondary)
            }
            Spacer(Modifier.weight(1f))
            e.attributes["temperature"].double?.let { t ->
                Text("${Format.numberText(t, e.attributes["temperature"].string ?: "")} °C", style = Typo.bigValue, color = palette.primary)
            }
        }
    }
}

/** Picture-entity / picture-glance: the entity's picture (cameras refresh every 10 s) with the name on a pill. */
@Composable
fun PictureEntityCard(config: JSON) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    val id = config["entity"].string ?: config["camera_image"].string ?: ""
    val e = entityState(id).value
    val shape = RoundedCornerShape(18.dp)
    ActionArea(config, id, Modifier.fillMaxWidth().clip(shape)) {
        Box(Modifier.fillMaxWidth().aspectRatio(TileLogic.aspectRatio(config["aspect_ratio"].string).toFloat()).background(palette.primary.copy(alpha = 0.08f))) {
            // The frame keeps the card's ratio; the image keeps its own and is cropped (cover) or letterboxed (contain).
            // CameraFeed: the picture reloaded every 10 s, with the shared live stream on top for `camera_view: live`.
            if (e.domain == "person" && e.attributes["entity_picture"] == null) {
                // A person without a picture: initials, like the frontend's generated avatar.
                Text(com.istvanmakary.homatic.core.cards.PictureCardsLogic.initials(e.name), color = palette.secondary,
                    fontSize = 34.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
            } else {
                CameraFeed(id, config["fit_mode"].string == "contain", config["camera_view"].string == "live", Modifier.matchParentSize())
            }
            if (config["show_name"].bool != false) {
                Text(
                    config["name"].string ?: e.name, style = Typo.caption, color = palette.primary,
                    modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).glass(palette, CircleShape).padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** Mini media player / media control: icon, title line, play-pause and power buttons. */
@Composable
fun MediaCard(config: JSON) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    val id = config["entity"].string ?: ""
    val e = entityState(id).value
    val on = TileLogic.mediaOn(e)
    val purple = Color(0xFFAF52DE)
    ActionArea(config, id, Modifier.fillMaxWidth().glass(palette, tint = if (on) purple else null)) {
        Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TileIcon(config["icon"].string, e, if (on) purple else null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(config["name"].string ?: e.name, style = Typo.tileName, color = palette.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(TileLogic.mediaSubtitle(e), style = Typo.tileValue, color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (on) RoundButton(if (e.state == "playing") "mdi:pause" else "mdi:play") { store.callService("media_player", "media_play_pause", id) }
            RoundButton("mdi:power") { store.callService("media_player", "toggle", id) }
        }
    }
}

@Composable
private fun RoundButton(icon: String, onClick: () -> Unit) {
    val palette = LocalPalette.current
    Box(
        Modifier.size(34.dp).clip(CircleShape).background(if (palette.dark) Color.Black.copy(alpha = 0.35f) else palette.primary.copy(alpha = 0.08f))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { MdiIcon(icon, Theme.accent, 17.dp) }
}

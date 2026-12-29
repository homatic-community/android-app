package com.istvanmakary.homatic.ui.cards

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.cards.InfoCardsLogic
import com.istvanmakary.homatic.core.cards.PictureCardsLogic
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.format.Format
import com.istvanmakary.homatic.core.format.HAColor
import com.istvanmakary.homatic.core.format.Icons
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.ui.LocalDashboard
import com.istvanmakary.homatic.ui.LocalScreenWidth
import com.istvanmakary.homatic.ui.LocalStillFrames
import com.istvanmakary.homatic.ui.LocalStore
import com.istvanmakary.homatic.ui.entityState
import com.istvanmakary.homatic.ui.camera.rememberBitmap
import com.istvanmakary.homatic.ui.icons.MdiIcon
import com.istvanmakary.homatic.ui.map.MapPin
import com.istvanmakary.homatic.ui.map.MapZone
import com.istvanmakary.homatic.ui.map.OsmMap
import com.istvanmakary.homatic.ui.map.PinView
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import com.istvanmakary.homatic.ui.theme.Typo
import com.istvanmakary.homatic.ui.theme.color
import com.istvanmakary.homatic.ui.theme.glass
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Picture cards (iOS `InfoCards.swift`): picture, picture-elements and the map card. `picture-entity` /
 * `picture-glance` (iOS `PictureEntityCard`) live in [EntityCards]; they show cameras through
 * [com.istvanmakary.homatic.ui.camera.CameraFeed].
 */
object PictureCards {
    val renderers: Map<String, CardRenderer> = mapOf(
        "picture" to { c -> PictureCard(c) },
        "picture-elements" to { c -> PictureElementsCard(c) },
        "map" to { c -> MapCard(c) },
    )
}

private val pictureShape = RoundedCornerShape(18.dp)

/** An entity's state or null when `id` is null (conditional composition is fine here: the call site is stable). */
@Composable
private fun optionalEntity(id: String?): Entity? = if (id != null) entityState(id).value else null

/** picture card: a static image (`image`, or `image_entity`'s picture) with tap / hold actions. */
@Composable
private fun PictureCard(config: JSON) {
    val imageEntity = config["image_entity"].string
    val e = optionalEntity(imageEntity)
    ActionArea(config, imageEntity ?: config["entity"].string, Modifier.clip(pictureShape), defaultTap = "none") {
        RemoteImage(PictureCardsLogic.pictureSource(config, e))
    }
}

/**
 * An image from the HA server (relative path) or the web at its own aspect ratio; a neutral 16:9 box until it loads.
 * `overlay` draws over the image's frame (with the picture for brightness decisions).
 */
@Composable
private fun RemoteImage(path: String?, overlay: @Composable BoxScope.(ImageBitmap?) -> Unit = {}) {
    val palette = LocalPalette.current
    val store = LocalStore.current
    // Not a BoxWithConstraints: parents may ask for intrinsic sizes. Decoded at the screen's width.
    val maxPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }.coerceIn(64, 2048)
    Box(Modifier.fillMaxWidth()) {
        val bitmap = rememberBitmap(path?.let { store.connection.absolute(it) }, maxPx)
        val ratio = bitmap?.let { it.width.toFloat() / it.height } ?: (16f / 9)
        Box(Modifier.fillMaxWidth().aspectRatio(ratio).let { if (bitmap == null) it.background(palette.cardFill) else it }) {
            bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            overlay(bitmap)
        }
    }
}

/**
 * picture-elements: the image with state icons / labels / badges / icons / buttons placed by `style.left` / `style.top`
 * (percent of the image, default centre). `conditional` elements show while their conditions hold.
 */
@Composable
private fun PictureElementsCard(config: JSON) {
    val store = LocalStore.current
    val width = LocalScreenWidth.current
    val camera = optionalEntity(config["camera_image"].string)?.attributes?.get("entity_picture").string
    // Re-flatten when an entity a conditional element watches changes.
    entitiesState(remember(config) { PictureCardsLogic.conditionalEntities(config["elements"]) }).value
    val elements = PictureCardsLogic.flatten(config["elements"], width) { store.entity(it).value }
    Box(Modifier.fillMaxWidth().clip(pictureShape)) {
        RemoteImage(camera ?: config["image"].string) { bitmap ->
            val light = remember(bitmap) { bitmap?.let { isLight(it) } ?: false }
            val transforms = elements.map { PictureCardsLogic.transform(it["style"]) }
            Layout(
                content = {
                    elements.forEachIndexed { i, el ->
                        val t = transforms[i]
                        Box(if (t.sx == 1.0 && t.sy == 1.0) Modifier else Modifier.graphicsLayer { scaleX = t.sx.toFloat(); scaleY = t.sy.toFloat() }) {
                            PictureElement(el, light)
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            ) { measurables, c ->
                val placeables = measurables.mapIndexed { i, m ->
                    // `image` elements take `style.width` (default the card's width) and an optional `style.height`, like iOS.
                    if (elements[i]["type"].string == "image") {
                        val st = elements[i]["style"]
                        val w = PictureCardsLogic.length(st["width"], c.maxWidth.toDp().value.toDouble())?.dp?.roundToPx() ?: c.maxWidth
                        val h = PictureCardsLogic.length(st["height"], c.maxHeight.toDp().value.toDouble())?.dp?.roundToPx()
                        m.measure(if (h != null) Constraints.fixed(w, h) else Constraints.fixedWidth(w))
                    } else m.measure(Constraints(maxWidth = c.maxWidth, maxHeight = c.maxHeight))
                }
                layout(c.maxWidth, c.maxHeight) {
                    placeables.forEachIndexed { i, p ->
                        // HA: the box's top-left on left / top, then the CSS transform (default translate(-50%, -50%)).
                        val st = elements[i]["style"]
                        val t = transforms[i]
                        val x = c.maxWidth * PictureCardsLogic.percent(st["left"], 50.0) + t.tx * p.width + t.dx.dp.toPx()
                        val y = c.maxHeight * PictureCardsLogic.percent(st["top"], 50.0) + t.ty * p.height + t.dy.dp.toPx()
                        p.place(x.roundToInt(), y.roundToInt())
                    }
                }
            }
        }
        config["title"].string?.let { t ->
            Box(Modifier.align(Alignment.BottomStart).padding(8.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 10.dp, vertical = 6.dp)) {
                Text(t, style = Typo.caption, color = Color.White)
            }
        }
    }
}

/** Mean brightness of the picture above one half: decides between light and dark labels over it. */
private fun isLight(img: ImageBitmap): Boolean {
    val small = android.graphics.Bitmap.createScaledBitmap(img.asAndroidBitmap(), 8, 8, true)
    var sum = 0.0
    for (y in 0 until 8) for (x in 0 until 8) {
        val p = small.getPixel(x, y)
        sum += (0.299 * android.graphics.Color.red(p) + 0.587 * android.graphics.Color.green(p) + 0.114 * android.graphics.Color.blue(p)) / 255
    }
    return sum / 64 > 0.5
}


@Composable
private fun PictureElement(el: JSON, lightPicture: Boolean) {
    val store = LocalStore.current
    val palette = LocalPalette.current
    val id = el["entity"].string
    val e = optionalEntity(id)
    val capsuleFill = if (lightPicture) Color.White.copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.5f)
    val capsuleText = if (lightPicture) Color.Black else Color.White
    when (el["type"].string) {
        "image" -> {
            // An overlay picture (state_image per state, else image / the camera still), centred on left / top like HA.
            val camera = optionalEntity(el["camera_image"].string)?.attributes?.get("entity_picture").string
            val path = e?.let { el["state_image"][it.state].string } ?: camera ?: el["image"].string
            val maxPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }.coerceIn(64, 2048)
            val bitmap = rememberBitmap(path?.let { store.connection.absolute(it) }, maxPx)
            val fixedHeight = el["style"]["height"] != null
            val picture: @Composable () -> Unit = {
                bitmap?.let {
                    Image(it, null, (if (fixedHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(it.width.toFloat() / it.height))
                        .alpha(PictureCardsLogic.opacity(el["style"]["opacity"])), contentScale = ContentScale.Fit)
                }
            }
            // Decoration unless it names an entity or an action (iOS allowsHitTesting), so taps reach the elements below.
            if (id != null || el["tap_action"] != null) ActionArea(el, id, defaultTap = if (id == null) "none" else "more-info") { picture() }
            else picture()
        }
        "state-icon" -> ActionArea(el, id) {
            // HA's state-badge box is 40 × 40 with the icon in the middle: a transform without translate offsets by it.
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                PendingIndicator { ShadowIcon(Icons.mdiName(el["icon"].string, e), e?.let { Format.stateColor(it)?.color } ?: Color.White) }
            }
        }
        "state-label" -> if (e != null) {
            val text = el["attribute"].string?.let { Format.attributeText(e, it) } ?: Format.stateText(e)
            ActionArea(el, id) {
                Text((el["prefix"].string ?: "") + text + (el["suffix"].string ?: ""), style = Typo.caption, color = capsuleText,
                    modifier = Modifier.clip(CircleShape).background(capsuleFill).padding(horizontal = 6.dp, vertical = 3.dp))
            }
        }
        "state-badge" -> if (e != null) {
            val text = Format.stateText(e)
            ActionArea(el, id) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(capsuleFill).border(2.dp, Format.stateColor(e)?.color ?: palette.secondary, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Text(text, style = Typo.badgeValue.copy(fontSize = (13f * 5f / max(5, text.length)).coerceAtLeast(8f).sp), color = capsuleText,
                        maxLines = 1, overflow = TextOverflow.Clip)
                }
            }
        }
        "icon" -> ActionArea(el, id, defaultTap = "none") { ShadowIcon(Icons.mdiName(el["icon"].string, null), Color.White) }
        "service-button", "perform-action-button" -> {
            val svc = (el["action"] ?: el["service"]).string ?: ""
            val title = el["title"].string ?: svc
            Text(title, style = Typo.caption, color = Theme.accent,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Theme.accent.copy(alpha = 0.15f))
                    .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                        val parts = svc.split('.', limit = 2)
                        if (parts.size != 2) return@clickable
                        val data = HashMap<String, JSON>()
                        ((el["data"] ?: el["service_data"]) as? kotlinx.serialization.json.JsonObject)?.let { data.putAll(it) }
                        (el["target"] as? kotlinx.serialization.json.JsonObject)?.let { data.putAll(it) }
                        store.perform(parts[0], parts[1], data = data, label = el["title"].string)
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp))
        }
        else -> {}
    }
}

/** A glyph with a soft dark shadow, readable over any picture. */
@Composable
private fun ShadowIcon(name: String, tint: Color) {
    Box {
        MdiIcon(name, Color.Black.copy(alpha = 0.5f), 22.dp, Modifier.offset(0.dp, 1.dp))
        MdiIcon(name, tint, 22.dp)
    }
}

// MARK: - map

/** The card is a panel view's only card, shown full size (iOS `fillsPanel`): the map fills the height instead of a fixed one. */
val LocalFillsPanel = androidx.compose.runtime.compositionLocalOf { false }

/**
 * map card: entities with coordinates (person, device_tracker, zone) as pins on OpenStreetMap tiles (zones as discs of
 * their radius), panned and zoomed inside the card. Without tiles (gallery screenshots, so shots stay offline and
 * deterministic) the pins are laid out on a plain canvas by their relative position.
 */
@Composable
private fun MapCard(config: JSON) {
    val palette = LocalPalette.current
    val ctx = LocalDashboard.current
    val ids = entityList(config["entities"]).map { it.first }
    val states by entitiesState(ids)
    val pins = states.mapNotNull { e ->
        val lat = e.attributes["latitude"].double ?: return@mapNotNull null
        val lon = e.attributes["longitude"].double ?: return@mapNotNull null
        if (e.domain == "zone") null else MapPin(e.id, e.name, Icons.mdiName(null, e), lat, lon)
    }
    val zones = states.mapNotNull { e ->
        val lat = e.attributes["latitude"].double ?: return@mapNotNull null
        val lon = e.attributes["longitude"].double ?: return@mapNotNull null
        if (e.domain == "zone") MapZone(lat, lon, e.attributes["radius"].double ?: 100.0) else null
    }
    val coords = pins.map { it.lat to it.lon } + zones.map { it.lat to it.lon }
    val zoneColor = HAColor.orange.color.copy(alpha = 0.2f)
    val fills = LocalFillsPanel.current
    Column((if (fills) Modifier.fillMaxSize() else Modifier.fillMaxWidth()).glass(palette).clip(Theme.cardShape)) {
        config["title"].string?.let { Text(it, style = Typo.cardTitle, color = palette.primary, modifier = Modifier.padding(12.dp)) }
        if (coords.isEmpty()) {
            Box(Modifier.fillMaxWidth().heightIn(min = 120.dp).then(if (fills) Modifier.weight(1f) else Modifier), contentAlignment = Alignment.Center) {
                Text(com.istvanmakary.homatic.core.tr("No location to show"), style = Typo.caption, color = palette.secondary)
            }
        } else {
            val region = InfoCardsLogic.mapRegion(config, coords)
            val height = config["aspect_ratio"].string?.dropLast(1)?.toDoubleOrNull()?.let { (it * 3.4).dp } ?: 240.dp
            val box = if (fills) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth().height(height)
            if (LocalStillFrames.current) {
                PlainMap(box, region, pins, zones, zoneColor)
            } else {
                Box(box) {
                    OsmMap(region.lat, region.lon, region.latSpan, region.lonSpan, pins, zones, zoneColor, Modifier.fillMaxSize())
                    Text("© OpenStreetMap contributors", fontSize = 10.sp, color = Color.Black.copy(alpha = 0.75f),
                        modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.7f))
                            .clickable(role = androidx.compose.ui.semantics.Role.Button) { ctx.openUrl("https://www.openstreetmap.org/copyright") }
                            .padding(horizontal = 4.dp, vertical = 1.dp))
                }
            }
        }
    }
}

/** Pins and zones on a plain canvas by relative position (no tiles). */
@Composable
private fun PlainMap(modifier: Modifier, region: InfoCardsLogic.MapRegion, pins: List<MapPin>, zones: List<MapZone>, zoneColor: Color) {
    val palette = LocalPalette.current
    BoxWithConstraints(modifier.background(if (palette.dark) Color(0x14FFFFFF) else Color(0x0F000000))) {
        val w = maxWidth
        val h = maxHeight
        val pad = 32.dp
        fun fx(lon: Double) = ((lon - region.lon) / region.lonSpan + 0.5).coerceIn(0.0, 1.0).toFloat()
        fun fy(lat: Double) = (0.5 - (lat - region.lat) / region.latSpan).coerceIn(0.0, 1.0).toFloat()
        zones.forEach { z ->
            val cx = pad / 2 + (w - pad) * fx(z.lon)
            val cy = pad / 2 + (h - pad) * fy(z.lat)
            // Metres → dp at about 111 km per degree of latitude.
            val d = (z.radius * 2 / (region.latSpan * 111_000) * (h.value - pad.value)).coerceAtLeast(24.0).dp
            Box(Modifier.offset(cx - d / 2, cy - d / 2).size(d).background(zoneColor, CircleShape))
        }
        pins.forEach { p ->
            val cx = pad / 2 + (w - pad) * fx(p.lon)
            val cy = pad / 2 + (h - pad) * fy(p.lat)
            Box(Modifier.offset(cx - 16.dp, cy - 16.dp), contentAlignment = Alignment.TopCenter) { PinView(p) }
        }
    }
}

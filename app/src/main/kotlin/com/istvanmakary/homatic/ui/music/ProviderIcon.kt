package com.istvanmakary.homatic.ui.music

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RectF
import android.util.Base64
import android.util.Xml
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.istvanmakary.homatic.core.music.MAItem
import com.istvanmakary.homatic.ui.theme.LocalPalette
import com.istvanmakary.homatic.ui.theme.Theme
import org.xmlpull.v1.XmlPullParser
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/**
 * A provider's logo from MA (`providers/icon`, monochrome variant): its SVG shapes in a unit box, or an embedded bitmap.
 * Drawn in the foreground colour, so it tints like a symbol.
 */
sealed interface MAProviderIcon {
    class Shapes(val shapes: List<Pair<Path, Boolean>>) : MAProviderIcon
    class Image(val bitmap: Bitmap) : MAProviderIcon

    companion object {
        private val cache = ConcurrentHashMap<String, MAProviderIcon>()

        /** `data:image/svg+xml;base64,…` (or utf8 / percent-encoded), PNG / JPEG data URIs as bitmaps. Null when unreadable. */
        fun of(dataURI: String): MAProviderIcon? {
            cache[dataURI]?.let { return it }
            return parse(dataURI)?.also { cache[dataURI] = it }
        }

        private fun parse(s: String): MAProviderIcon? {
            if (!s.startsWith("data:")) return null
            val comma = s.indexOf(',')
            if (comma < 0) return null
            val head = s.substring(5, comma)
            val body = s.substring(comma + 1)
            val data = runCatching {
                if (head.endsWith(";base64")) Base64.decode(body, Base64.DEFAULT) else URLDecoder.decode(body, "UTF-8").toByteArray()
            }.getOrNull() ?: return null
            if (head.startsWith("image/svg")) return MonoSVG.parse(data)
            return BitmapFactory.decodeByteArray(data, 0, data.size)?.let { Image(it) }
        }
    }
}

/** The logo `size` big, in `tint`. */
@Composable
fun ProviderIconView(icon: MAProviderIcon, tint: Color, size: Dp = 12.dp, modifier: Modifier = Modifier) {
    when (icon) {
        is MAProviderIcon.Image -> Image(remember(icon) { icon.bitmap.asImageBitmap() }, null, modifier.size(size), colorFilter = ColorFilter.tint(tint))
        is MAProviderIcon.Shapes -> Canvas(modifier.size(size)) {
            withTransform({ scale(this.size.width, this.size.height, pivot = Offset.Zero) }) {
                for ((p, evenOdd) in icon.shapes) {
                    p.fillType = if (evenOdd) PathFillType.EvenOdd else PathFillType.NonZero
                    drawPath(p, tint)
                }
            }
        }
    }
}

/**
 * Where a track can come from, as provider logos (library items: every provider they map to); while it plays only the one
 * it streams from, in the accent colour.
 */
@Composable
fun SourceIcons(item: MAItem, playingFrom: String? = null) {
    val m = music()
    val domains = playingFrom?.let { listOf(it) } ?: m.sourceDomains(item)
    val icons = m.providerIcons.collectAsState().value
    LaunchedEffect(domains) { m.loadProviderIcons(domains) }
    val tint = if (playingFrom != null) Theme.accent else LocalPalette.current.secondary
    Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(3.dp)) {
        for (d in domains) {
            val icon = icons[d]?.let { MAProviderIcon.of(it) } ?: continue
            ProviderIconView(icon, tint, 12.dp, Modifier.semantics { contentDescription = MAItem.providerName(d) })
        }
    }
}

/**
 * Minimal SVG reader for single-colour logos: path / rect / circle / ellipse / polygon and embedded images, with group
 * transforms; definitions (clip paths, masks, styles) and editor metadata are skipped, colours ignored.
 */
private class MonoSVG {
    private var viewBox: RectF? = null
    private val transforms = ArrayList<Matrix>().apply { add(Matrix()) }
    private var skipDepth = 0
    private var evenOddDefault = false
    private val shapes = ArrayList<Pair<android.graphics.Path, Boolean>>()
    private var image: Bitmap? = null

    companion object {
        private val skipped = setOf("defs", "clipPath", "mask", "style", "metadata", "title", "desc", "linearGradient", "radialGradient",
            "pattern", "symbol", "sodipodi:namedview")

        fun parse(data: ByteArray): MAProviderIcon? {
            val r = MonoSVG()
            runCatching {
                val p = Xml.newPullParser()
                p.setInput(data.inputStream(), null)
                r.run(p)
            }
            r.image?.let { return MAProviderIcon.Image(it) }
            if (r.shapes.isEmpty()) return null
            // viewBox → unit box, aspect kept, centred.
            val box = r.viewBox ?: RectF().also { b ->
                val tmp = RectF()
                r.shapes.forEachIndexed { i, (p, _) -> p.computeBounds(tmp, true); if (i == 0) b.set(tmp) else b.union(tmp) }
            }
            val side = max(box.width(), box.height())
            if (side <= 0f) return null
            val t = Matrix().apply {
                setTranslate(-box.left + (side - box.width()) / 2, -box.top + (side - box.height()) / 2)
                postScale(1 / side, 1 / side)
            }
            return MAProviderIcon.Shapes(r.shapes.map { (p, eo) -> android.graphics.Path(p).also { it.transform(t) }.asComposePath() to eo })
        }

        private fun numbers(s: String): List<Float> =
            s.split(' ', ',', '\t', '\n', '\r').filter { it.isNotEmpty() }.mapNotNull { it.trim('p', 'x').toFloatOrNull() }

        private fun number(s: String?): Float? = s?.let { numbers(it).firstOrNull() }

        private fun style(s: String?): Map<String, String> = (s ?: "").split(';').mapNotNull { part ->
            val kv = part.split(':', limit = 2).map { it.trim() }
            if (kv.size == 2) kv[0] to kv[1] else null
        }.toMap()

        /** `matrix(…) translate(…) scale(…) rotate(…)` – applied right to left, as SVG does. */
        fun transform(s: String): Matrix {
            var t = Matrix()
            for (part in s.replace(")", ")\n").split('\n')) {
                val open = part.indexOf('(')
                if (open < 0) continue
                val fn = part.substring(0, open).trim { it.isWhitespace() || it == ',' }
                val v = numbers(part.substring(open + 1).dropLast(1))
                val m = Matrix()
                when {
                    fn == "matrix" && v.size == 6 -> m.setValues(floatArrayOf(v[0], v[2], v[4], v[1], v[3], v[5], 0f, 0f, 1f))
                    fn == "translate" && v.isNotEmpty() -> m.setTranslate(v[0], v.getOrElse(1) { 0f })
                    fn == "scale" && v.isNotEmpty() -> m.setScale(v[0], v.getOrElse(1) { v[0] })
                    fn == "rotate" && v.isNotEmpty() ->
                        if (v.size == 3) m.setRotate(v[0], v[1], v[2]) else m.setRotate(v[0])
                    else -> continue
                }
                // m first, then what came before.
                val acc = Matrix(t); acc.preConcat(m); t = acc
            }
            return t
        }
    }

    private fun run(p: XmlPullParser) {
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> start(p.name, (0 until p.attributeCount).associate { p.getAttributeName(it) to p.getAttributeValue(it) })
                XmlPullParser.END_TAG -> end()
            }
            event = p.next()
        }
    }

    private fun end() {
        if (skipDepth > 0) { skipDepth--; return }
        if (transforms.size > 1) transforms.removeAt(transforms.lastIndex)
    }

    private fun start(name: String, a: Map<String, String>) {
        if (skipDepth > 0 || name in skipped) { skipDepth++; return }
        val own = a["transform"]?.let(::transform) ?: Matrix()
        val t = Matrix(transforms.last()).also { it.preConcat(own) }
        transforms.add(t)
        val st = style(a["style"])
        val fill = st["fill"] ?: a["fill"]
        val evenOdd = (st["fill-rule"] ?: a["fill-rule"])?.let { it == "evenodd" } ?: evenOddDefault
        if (name == "svg") {
            val vb = a["viewBox"]?.let(::numbers)
            if (vb != null && vb.size == 4) viewBox = RectF(vb[0], vb[1], vb[0] + vb[2], vb[1] + vb[3])
            else {
                val w = number(a["width"]); val h = number(a["height"])
                if (w != null && h != null) viewBox = RectF(0f, 0f, w, h)
            }
            evenOddDefault = evenOdd
            return
        }
        val href = a["xlink:href"] ?: a["href"]
        if (name == "image" && href != null && href.startsWith("data:image/") && href.contains(',')) {
            runCatching {
                val bytes = Base64.decode(href.substringAfter(','), Base64.DEFAULT)
                image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
            return
        }
        if (fill == "none") return
        val n = { k: String -> number(a[k]) ?: 0f }
        val p: android.graphics.Path? = when (name) {
            "path" -> a["d"]?.let { runCatching { PathParser().parsePathString(it).toPath().asAndroidPath() }.getOrNull() }
            "rect" -> android.graphics.Path().also {
                val rx = n("rx"); val ry = if (a["ry"] == null) rx else n("ry")
                it.addRoundRect(RectF(n("x"), n("y"), n("x") + n("width"), n("y") + n("height")), rx, ry, android.graphics.Path.Direction.CW)
            }
            "circle" -> android.graphics.Path().also { it.addOval(RectF(n("cx") - n("r"), n("cy") - n("r"), n("cx") + n("r"), n("cy") + n("r")), android.graphics.Path.Direction.CW) }
            "ellipse" -> android.graphics.Path().also { it.addOval(RectF(n("cx") - n("rx"), n("cy") - n("ry"), n("cx") + n("rx"), n("cy") + n("ry")), android.graphics.Path.Direction.CW) }
            "polygon" -> {
                val v = numbers(a["points"] ?: "")
                val pts = (0 until v.size - 1 step 2).map { v[it] to v[it + 1] }
                if (pts.size > 2) android.graphics.Path().also { q -> q.moveTo(pts[0].first, pts[0].second); pts.drop(1).forEach { q.lineTo(it.first, it.second) }; q.close() } else null
            }
            else -> null
        }
        if (p != null) shapes += android.graphics.Path(p).also { it.transform(t) } to evenOdd
    }
}

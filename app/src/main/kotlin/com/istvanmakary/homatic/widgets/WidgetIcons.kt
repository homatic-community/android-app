package com.istvanmakary.homatic.widgets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.LruCache
import com.istvanmakary.homatic.ui.icons.Mdi

/**
 * Widgets, tiles and notifications can't use the MDI webfont as text, so the glyph is drawn into a small bitmap
 * (a disc in the state colour with the glyph on it, like the iOS widget icon).
 */
object WidgetIcons {
    private val cache = LruCache<String, Bitmap>(48)
    @Volatile private var typeface: Typeface? = null

    private fun face(context: Context): Typeface =
        typeface ?: Typeface.createFromAsset(context.assets, "mdi/materialdesignicons-webfont.ttf").also { typeface = it }

    /** A disc of `color` at `discAlpha` with the glyph in `color` on it. `sizePx` square. */
    fun disc(context: Context, mdi: String?, color: Int, sizePx: Int, discAlpha: Float = 0.18f, glyphColor: Int = color): Bitmap {
        val key = "d:$mdi:$color:$sizePx:$discAlpha:$glyphColor"
        cache.get(key)?.let { return it }
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        p.alpha = (255 * discAlpha).toInt()
        c.drawCircle(sizePx / 2f, sizePx / 2f, sizePx / 2f, p)
        drawGlyph(context, c, mdi, glyphColor, sizePx, sizePx * 0.58f)
        cache.put(key, bmp)
        return bmp
    }

    /** The bare glyph, `sizePx` square (small status marks, notification and Quick Settings tile icons). */
    fun glyph(context: Context, mdi: String?, color: Int, sizePx: Int): Bitmap {
        val key = "g:$mdi:$color:$sizePx"
        cache.get(key)?.let { return it }
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        drawGlyph(context, Canvas(bmp), mdi, color, sizePx, sizePx * 0.92f)
        cache.put(key, bmp)
        return bmp
    }

    private fun drawGlyph(context: Context, c: Canvas, mdi: String?, color: Int, box: Int, textSize: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.typeface = face(context)
        p.color = color
        p.textSize = textSize
        p.textAlign = Paint.Align.CENTER
        val text = Mdi.codepoints(context).glyph(mdi)
        val b = android.graphics.Rect()
        p.getTextBounds(text, 0, text.length, b)
        // Centred horizontally by its advance, vertically on the glyph's ink.
        c.drawText(text, box / 2f, box / 2f - b.exactCenterY(), p)
    }

    /** sRGB int of a state colour, or the muted grey that reads on both the light and the dark widget. */
    const val MUTED: Int = 0xFF8E8E93.toInt()
}

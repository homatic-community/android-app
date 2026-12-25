package com.istvanmakary.homatic.core.mock

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.sin

/**
 * Offline stand-ins for server pictures (camera stills, floor plans, person photos), drawn without `java.awt` /
 * Android graphics so `:core` stays pure JVM: a tiny raster canvas and PNG writer. Written once into [dir].
 * Same scenes as the iOS `MockBackend` images, minus the text labels.
 */
object MockImages {
    /** Where the pictures are written (the app points this at its cache directory). */
    @Volatile var dir: File = File(System.getProperty("java.io.tmpdir") ?: ".")

    private class Canvas(val w: Int, val h: Int) {
        val rgb = ByteArray(w * h * 3)

        fun pixel(x: Int, y: Int, c: Int) {
            if (x !in 0 until w || y !in 0 until h) return
            val i = (y * w + x) * 3
            rgb[i] = (c shr 16).toByte(); rgb[i + 1] = (c shr 8).toByte(); rgb[i + 2] = c.toByte()
        }

        fun fill(c: Int) { for (y in 0 until h) for (x in 0 until w) pixel(x, y, c) }
        fun rect(x: Int, y: Int, rw: Int, rh: Int, c: Int) { for (yy in y until y + rh) for (xx in x until x + rw) pixel(xx, yy, c) }
        fun stroke(x: Int, y: Int, rw: Int, rh: Int, lw: Int, c: Int) {
            val o = lw / 2
            rect(x - o, y - o, rw + lw, lw, c); rect(x - o, y + rh - o, rw + lw, lw, c)
            rect(x - o, y - o, lw, rh + lw, c); rect(x + rw - o, y - o, lw, rh + lw, c)
        }
        fun ellipse(x: Int, y: Int, rw: Int, rh: Int, c: Int) {
            val cx = x + rw / 2.0; val cy = y + rh / 2.0
            for (yy in y until y + rh) for (xx in x until x + rw) {
                val dx = (xx + 0.5 - cx) / (rw / 2.0); val dy = (yy + 0.5 - cy) / (rh / 2.0)
                if (dx * dx + dy * dy <= 1) pixel(xx, yy, c)
            }
        }
        fun gradient(c0: Int, c1: Int, t: (Int, Int) -> Double) {
            for (y in 0 until h) for (x in 0 until w) pixel(x, y, mix(c0, c1, t(x, y).coerceIn(0.0, 1.0)))
        }
    }

    private fun rgb(r: Double, g: Double, b: Double) = ((r * 255).toInt() shl 16) or ((g * 255).toInt() shl 8) or (b * 255).toInt()
    private fun mix(a: Int, b: Int, t: Double): Int {
        fun ch(s: Int) = ((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * t).toInt()
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun png(c: Canvas): ByteArray {
        val raw = ByteArray((c.w * 3 + 1) * c.h)
        for (y in 0 until c.h) System.arraycopy(c.rgb, y * c.w * 3, raw, y * (c.w * 3 + 1) + 1, c.w * 3)
        val def = Deflater().apply { setInput(raw); finish() }
        val z = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!def.finished()) z.write(buf, 0, def.deflate(buf))
        def.end()
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        fun chunk(type: String, data: ByteArray) {
            val d = DataOutputStream(out)
            d.writeInt(data.size)
            val body = type.toByteArray(Charsets.US_ASCII) + data
            d.write(body)
            d.writeInt(CRC32().apply { update(body) }.value.toInt())
        }
        val ihdr = ByteArrayOutputStream().also { DataOutputStream(it).apply { writeInt(c.w); writeInt(c.h); write(byteArrayOf(8, 2, 0, 0, 0)) } }
        chunk("IHDR", ihdr.toByteArray()); chunk("IDAT", z.toByteArray()); chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun once(name: String, w: Int, h: Int, draw: (Canvas) -> Unit): String {
        val f = File(dir, name)
        if (!f.exists()) runCatching { f.writeBytes(png(Canvas(w, h).also(draw))) }
        return "file://" + f.absolutePath
    }

    /** A simple flat: living room, kitchen, bathroom, hall, bedroom: walls and doors. */
    val floorPlan: String by lazy {
        once("mock-floorplan-v1.png", 800, 450) { c ->
            val paper = rgb(0.93, 0.92, 0.89)
            c.fill(paper)
            val rooms = listOf(
                listOf(30, 30, 380, 250, rgb(0.98, 0.95, 0.86)), listOf(410, 30, 200, 170, rgb(0.90, 0.95, 0.90)),
                listOf(610, 30, 160, 170, rgb(0.88, 0.93, 0.98)), listOf(30, 280, 380, 140, rgb(0.95, 0.93, 0.90)),
                listOf(410, 200, 360, 220, rgb(0.95, 0.90, 0.95)),
            )
            for (r in rooms) c.rect(r[0], r[1], r[2], r[3], r[4])
            val wall = rgb(0.25, 0.25, 0.25)
            c.stroke(30, 30, 740, 390, 8, wall)
            for (r in rooms.drop(1)) c.stroke(r[0], r[1], r[2], r[3], 5, wall)
            // Doors: gaps in the walls.
            c.rect(150, 277, 60, 7, paper); c.rect(407, 90, 7, 50, paper); c.rect(520, 197, 60, 7, paper)
            c.rect(407, 300, 7, 50, paper); c.rect(60, 417, 70, 7, paper)
        }
    }

    /** Sky, sun, two hills: reads as "a photo" without being one. */
    val landscape: String by lazy {
        once("mock-landscape-v1.png", 800, 450) { c ->
            c.gradient(rgb(0.42, 0.65, 0.95), rgb(0.85, 0.92, 1.0)) { _, y -> y / 450.0 }
            c.ellipse(580, 60, 110, 110, rgb(1.0, 0.85, 0.35))
            for ((color, top, phase) in listOf(Triple(rgb(0.45, 0.70, 0.40), 260.0, 0.0), Triple(rgb(0.30, 0.55, 0.30), 320.0, 2.0))) {
                for (x in 0 until 800) { val y0 = (top + 35 * sin(x / 140.0 + phase)).toInt(); c.rect(x, y0, 1, 450 - y0, color) }
            }
        }
    }

    /** Gradient with a pale disc: the default picture. */
    val placeholder: String by lazy {
        once("mock-picture.png", 640, 360) { c ->
            c.gradient(rgb(0.20, 0.32, 0.55), rgb(0.55, 0.40, 0.75)) { x, y -> (x / 640.0 + y / 360.0) / 2 }
            c.ellipse(250, 110, 140, 140, rgb(0.72, 0.70, 0.86))
        }
    }

    /** The frame a live camera streams (PNG): a night scene with a lit door and a red dot and a bold "LIVE" tag (blocky glyphs: core has no fonts). */
    val liveFrame: ByteArray by lazy {
        png(Canvas(640, 360).also { c ->
            c.gradient(rgb(0.05, 0.08, 0.16), rgb(0.16, 0.22, 0.30)) { _, y -> y / 360.0 }
            c.rect(280, 150, 80, 110, rgb(0.95, 0.85, 0.45))
            c.ellipse(24, 24, 16, 16, rgb(1.0, 0.23, 0.19))
            val w = rgb(1.0, 1.0, 1.0)
            val top = 25; val h = 15; val t = 3
            c.rect(48, top, t, h, w); c.rect(48, top + h - t, 11, t, w)                       // L
            c.rect(66, top, t, h, w)                                                          // I
            for (i in 0 until h) { val d = i * 6 / 14; c.rect(75 + d, top + i, t, 1, w); c.rect(87 - d, top + i, t, 1, w) } // V
            c.rect(95, top, t, h, w); c.rect(95, top, 11, t, w); c.rect(95, top + 6, 9, t, w); c.rect(95, top + h - t, 11, t, w) // E
        })
    }

    /** Offline stand-in for a server picture: a floor plan for plan-like paths, a landscape for other `/local` images, else the gradient. */
    fun forPath(path: String): String {
        val p = path.lowercase()
        if (listOf("alaprajz", "floor", "plan").any { it in p }) return floorPlan
        if (p.startsWith("/local/") || p.startsWith("/media/")) return landscape
        return placeholder
    }
}

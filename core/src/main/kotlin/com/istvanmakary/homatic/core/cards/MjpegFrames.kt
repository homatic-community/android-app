package com.istvanmakary.homatic.core.cards

/**
 * Picks complete JPEGs (SOI `FF D8 FF` … EOI `FF D9`) out of a `multipart/x-mixed-replace` byte stream, ignoring the
 * boundary and part headers around them. [feed] returns only the newest frame of each chunk, so a slow decoder drops
 * frames instead of falling behind (iOS `MJPEGReader`).
 */
class MjpegFrames(private val maxBuffer: Int = 8 shl 20) {
    private var buf = ByteArray(64 * 1024)
    private var size = 0

    /** Appends the first `n` bytes of `data`; the newest complete frame in the buffer, if any. */
    fun feed(data: ByteArray, n: Int = data.size): ByteArray? {
        if (size + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + n))
        System.arraycopy(data, 0, buf, size, n)
        size += n
        var newest: ByteArray? = null
        var consumed = 0
        while (true) {
            val start = find(0xFF, 0xD8, 0xFF, from = consumed)
            if (start < 0) break
            val end = find(0xFF, 0xD9, -1, from = start + 3)
            if (end < 0) { consumed = start; break }
            newest = buf.copyOfRange(start, end + 2)
            consumed = end + 2
        }
        if (consumed > 0) {
            System.arraycopy(buf, consumed, buf, 0, size - consumed)
            size -= consumed
        }
        if (size > maxBuffer) size = 0
        return newest
    }

    private fun find(a: Int, b: Int, c: Int, from: Int): Int {
        val len = if (c < 0) 2 else 3
        var i = from
        while (i + len <= size) {
            if (buf[i].toInt() and 0xFF == a && buf[i + 1].toInt() and 0xFF == b && (c < 0 || buf[i + 2].toInt() and 0xFF == c)) return i
            i++
        }
        return -1
    }
}

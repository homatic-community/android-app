package com.istvanmakary.homatic.core.cards

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MjpegFramesTest {
    private fun jpeg(vararg body: Int) =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) + body.map { it.toByte() }.toByteArray() + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
    private val header = "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: 6\r\n\r\n".toByteArray()

    @Test fun picksTheNewestCompleteFrameOfAChunk() {
        val b = jpeg(3, 4, 5)
        assertArrayEquals(b, MjpegFrames().feed(header + jpeg(1, 2) + header + b))
    }

    @Test fun joinsFramesSplitAcrossChunks() {
        val a = jpeg(1, 2, 3, 4)
        val bytes = header + a
        val f = MjpegFrames()
        assertNull(f.feed(bytes.copyOfRange(0, 20)))
        assertNull(f.feed(bytes.copyOfRange(20, bytes.size - 1)))
        assertArrayEquals(a, f.feed(bytes.copyOfRange(bytes.size - 1, bytes.size)))
        assertNull(f.feed(header))
    }

    @Test fun dropsAnOversizedBuffer() {
        val f = MjpegFrames(maxBuffer = 100)
        assertNull(f.feed(ByteArray(300) { 7 }))
        assertArrayEquals(jpeg(9), f.feed(jpeg(9)))
    }
}

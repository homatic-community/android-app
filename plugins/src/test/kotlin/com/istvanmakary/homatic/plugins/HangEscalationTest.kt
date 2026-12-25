package com.istvanmakary.homatic.plugins

import com.istvanmakary.homatic.plugins.install.TarGzReader
import com.istvanmakary.homatic.plugins.runtime.PluginJSContext
import com.istvanmakary.homatic.plugins.runtime.PluginRuntime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class HangEscalationTest {
    @Test fun threeInterruptedJobsTurnEveryPluginOff() {
        val rt = PluginRuntime()
        assertFalse(rt.allDisabled)
        for (i in 1..PluginRuntime.MAX_INTERRUPTED) {
            assertFalse(rt.allDisabled)
            rt.enqueue("p$i@1#a") { throw PluginJSContext.Hung("p$i@1#a") }
            rt.sync("other@1#a") { }
        }
        assertTrue(rt.allDisabled)
        assertEquals(3, rt.interruptedJobs)
        // Nothing runs any more, not even an unrelated plugin's job.
        var ran = false
        rt.enqueue("other@1#a") { ran = true }
        Thread.sleep(100)
        assertFalse(ran)
    }
}

class TarGzTrailingDataTest {
    private fun gz(b: ByteArray) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    @Test fun rejectsAnythingAfterTheFirstMember() {
        val tar = ByteArray(1024)
        assertEquals(1024, TarGzReader.gunzip(gz(tar), 1 shl 20).size)
        assertThrows(TarGzReader.Error::class.java) { TarGzReader.gunzip(gz(tar) + gz(tar), 1 shl 20) }
        assertThrows(TarGzReader.Error::class.java) { TarGzReader.gunzip(gz(tar) + byteArrayOf(1, 2, 3), 1 shl 20) }
    }
}

package com.istvanmakary.homatic.core.telemetry

import com.istvanmakary.homatic.core.telemetry.ExitReports.Kind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** `MetricReportsTests.swift` + the exit shaping that replaces MetricKit's counts. */
class ExitReportsTest {
    private val header = ExitReports.header(Kind.diagnostics, 1000, 2000, "1 hang \"x\"")

    @Test fun wrapsThePayloadAsItIs() {
        val j = Json.parseToJsonElement(String(ExitReports.wrap(header, """{"a":[1,2]}""".toByteArray()))).jsonObject
        assertEquals("diagnostics", j["kind"]!!.jsonPrimitive.content)
        assertEquals("1 hang \"x\"", j["summary"]!!.jsonPrimitive.content)
        assertEquals(2, j["payload"]!!.jsonObject["a"]!!.jsonArray.size)
    }

    @Test fun emptyPayloadIsAnEmptyObject() {
        val j = Json.parseToJsonElement(String(ExitReports.wrap(header, ByteArray(0)))).jsonObject
        assertTrue(j["payload"]!!.jsonObject.isEmpty())
    }

    /** Stack trace trees nest deeply: wrapping must not walk them, so a tiny stack is enough. */
    @Test fun deepPayloadOnASmallStack() {
        val depth = 5_000
        val payload = ("""{"subFrames":[""".repeat(depth) + "]}".repeat(depth)).toByteArray()
        var size = -1
        val t = Thread(null, { size = ExitReports.wrap(header, payload).size }, "small", 64 * 1024)
        t.start(); t.join()
        assertEquals(header.size - 1 + ",\"payload\":".length + payload.size + 1, size)
    }

    @Test fun storeKeepsTheNewestAndListsFromHeaders(@TempDir dir: File) {
        val store = ExitReports.Store(File(dir, "reports"), keep = 2)
        store.save(Kind.metrics, """{"x":1}""".toByteArray(), 0, 1_000_000, "a")
        store.save(Kind.diagnostics, ByteArray(0), 0, 3_000_000, "c")
        store.save(Kind.metrics, ByteArray(0), 0, 2_000_000, "b")
        val r = store.reports()
        assertEquals(listOf("c", "b"), r.map { it.summary })
        assertEquals(Kind.diagnostics, r[0].kind)
        assertEquals(3_000_000L, r[0].endMs)
        assertEquals(4, File(dir, "reports").listFiles()!!.size) // 2 reports + 2 headers
        store.deleteAll()
        assertEquals(0, store.reports().size)
    }

    private fun exit(reason: ExitReason) = ExitRecord(1, reason, 100, null, 0, 0)

    @Test fun reasonsByNumber() {
        assertEquals(ExitReason.Anr, ExitReason.of(6))
        assertEquals(ExitReason.CrashNative, ExitReason.of(5))
        assertEquals(ExitReason.Unknown, ExitReason.of(99))
    }

    @Test fun summariesAndSignalParameters() {
        val r = listOf(ExitReason.Crash, ExitReason.Anr, ExitReason.Anr, ExitReason.LowMemory, ExitReason.UserRequested, ExitReason.ExitSelf).map(::exit)
        assertEquals("0.1.0 · exits: 4 abnormal, 1 memory, 2 ANR", ExitSummary.metrics("0.1.0", r))
        assertEquals("1 crash, 2 hang, 1 memory", ExitSummary.diagnostics(r))
        assertEquals(mapOf("abnormal" to "4", "memory" to "1", "watchdog" to "2"), ExitSummary.exitsSignal(r))
        assertEquals("2", ExitSummary.diagnosticsSignal(r)["hang"])
        assertEquals("–", ExitSummary.diagnostics(listOf(exit(ExitReason.ExitSelf))))
        assertTrue(ExitSummary.isDiagnostic(exit(ExitReason.Crash)) && !ExitSummary.isDiagnostic(exit(ExitReason.UserStopped)))
    }

    @Test fun payloadHoldsExitsAndLogs() {
        val j = Json.parseToJsonElement(String(ExitSummary.payload(listOf(exit(ExitReason.Crash)), listOf("log"), listOf("trace")))).jsonObject
        assertEquals("crash", j["exits"]!!.jsonArray[0].jsonObject["reason"]!!.jsonPrimitive.content)
        assertEquals("log", j["crashLogs"]!!.jsonArray[0].jsonPrimitive.content)
    }

    @Test fun crashLogHasNoMessageButTheFrames() {
        val e = IllegalStateException("http://10.0.0.2:8123/api", RuntimeException("secret.example.org"))
        val text = CrashLog.format(1_800_000_000_000, "0.1.0", "main", e, listOf("12:00 connecting"))
        assertTrue(text.contains("exception: java.lang.IllegalStateException"))
        assertTrue(text.contains("caused by: java.lang.RuntimeException"))
        assertTrue(text.contains("at com.istvanmakary.homatic.core.telemetry.ExitReportsTest"))
        assertTrue(!text.contains("10.0.0.2") && !text.contains("secret.example.org"))
        assertTrue(text.contains("connecting"))
    }
}

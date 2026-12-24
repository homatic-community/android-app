package com.istvanmakary.homatic.plugins.runtime

import com.istvanmakary.homatic.core.Clock
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.File
import java.time.Instant

/** The QuickJS host boundary: shim, validation, load checks, watchdog, memory cap (iOS PluginRuntimeTests' host parts). */
class PluginJSContextTest {
    private val resources = File(System.getProperty("homatic.pluginResources"))
    private val schemaText = File(resources, "primitives.schema.json").readText()
    private val proto = SchemaLimits.parse(schemaText).first
    private val limits = SchemaLimits.parse(schemaText).second
    private val prelude = File(resources, "homatic-runtime.js").readText()

    class Recorder : PluginHostSink {
        val events = mutableListOf<String>()
        override fun jsCommit(rootID: Int, ops: String) { events += "commit $rootID $ops" }
        override fun jsRequest(rootID: Int, requestID: Int, kind: String, payload: String) { events += "request $rootID $requestID $kind $payload" }
        override fun jsSetTimeout(timerID: Int, ms: Double) { events += "timeout $timerID $ms" }
        override fun jsClearTimeout(timerID: Int) { events += "clear $timerID" }
        override fun jsLog(level: String, message: String) { events += "log $level $message" }
    }

    /** A plugin bundle written by hand against the runtime globals (iOS `PluginRuntimeTests.bundle`). */
    private fun bundle(body: String, prelude: String = "") = """
        (function () {
          var h = __homatic.modules["react"].createElement;
          var R = __homatic.modules["react"];
          var sdk = __homatic.modules["@homatic/sdk"];
          $prelude
          __homatic.define(function Card() { $body });
        })();
    """.trimIndent()

    private val init = """{"config":{"type":"custom:t-card"},"entities":{},"theme":{"colorScheme":"dark"},"locale":{"language":"en","uses24h":true},"layout":{"width":358,"viewportWidth":390,"viewportHeight":844},"storage":{},"epoch":1}"""

    @AfterEach fun unpin() { Clock.pinned = Instant.parse("2026-12-01T09:41:00Z") }

    @Test fun mountsAndCommits() {
        val r = Recorder()
        PluginJSContext("t@1#a", r, limits).use { c ->
            c.load(prelude, bundle("return h(sdk.Text, null, 'hello');"), proto)
            assertNull(c.call("mount", listOf(1, init)))
            val commit = r.events.firstOrNull { it.startsWith("commit 1 ") }
            assertNotNull(commit, r.events.toString())
            assertTrue(commit!!.contains("\"Text\"") && commit.contains("hello"), commit)
        }
    }

    @Test fun hostObjectIsFrozen() {
        PluginJSContext("frozen@1#a", Recorder(), limits).use { c ->
            c.load(prelude, bundle("return h(sdk.Text, null, 'x');"), proto)
            val out = c.evaluate("""
                (function () {
                  var out = [];
                  try { __host.commit = function () {}; } catch (e) { out.push('assign-threw'); }
                  try { __host = {}; } catch (e) { out.push('global-threw'); }
                  try { delete globalThis.__host; } catch (e) {}
                  out.push(Object.isFrozen(__host));
                  out.push(typeof globalThis.__host.commit);
                  out.push(Object.getOwnPropertyDescriptor(globalThis, '__host').writable);
                  out.push(typeof __hostInit);
                  out.push(typeof fetch + typeof XMLHttpRequest + typeof window + typeof document);
                  return out.join(',');
                })()
            """.trimIndent())
            // Identical to the iOS expectation (writes to the frozen, non-writable host are ignored in sloppy code).
            assertEquals("true,function,false,undefined,undefinedundefinedundefinedundefined", out)
        }
    }

    @Test fun recordsAreValidatedBeforeTheSink() {
        val r = Recorder()
        val big = "x".repeat(limits.maxRequestBytes + 1)
        PluginJSContextTest.feed(r, limits, buildString {
            append(rec('c', "1", "[]"))           // ok
            append(rec('c', "1.5", "[]"))         // non-integer root
            append(rec('c', "1e+21", "[]"))       // out of range
            append(rec('r', "1", "2", "entities", "{}")) // ok
            append(rec('r', "1", "3", "k".repeat(33), "{}")) // kind too long
            append(rec('r', "1", "4", "entities", big))      // payload too big
            append(rec('t', "7", "Infinity"))     // not finite
            append(rec('t', "8", "99999999999"))  // clamped to a day
            append(rec('x', "8"))
            append(rec('l', "info", "m".repeat(1200)))
        })
        assertEquals(listOf("commit 1 []", "request 1 2 entities {}", "timeout 8 8.64E7", "clear 8", "log info " + "m".repeat(1000)), r.events)
    }

    @Test fun malformedFramingStopsParsing() {
        val r = Recorder()
        feed(r, limits, rec('c', "1", "[]") + "c99:short" + rec('c', "2", "[]"))
        assertEquals(listOf("commit 1 []"), r.events)
    }

    @Test fun protocolAndDefinitionAreChecked() {
        PluginJSContext("p@1#a", Recorder(), limits).use { c ->
            assertThrows<PluginJSContext.LoadError.ProtocolMismatch> { c.load(prelude, bundle("return null;"), proto + 1) }
        }
        PluginJSContext("n@1#a", Recorder(), limits).use { c ->
            assertThrows<PluginJSContext.LoadError.NotDefined> { c.load(prelude, "/* defines nothing */", proto) }
        }
        PluginJSContext("e@1#a", Recorder(), limits).use { c ->
            val e = assertThrows<PluginJSContext.LoadError.Exception> { c.load(prelude, "throw new Error('boom')", proto) }
            assertTrue(e.text.contains("boom"))
        }
    }

    @Test fun watchdogDisablesOnlyTheHungPlugin() {
        val rt = PluginRuntime()
        val hungOwners = mutableListOf<String>()
        rt.onHung = { hungOwners += it }
        val ok = Recorder()
        val hang = rt.sync("hang@1#a") { PluginJSContext("hang@1#a", Recorder(), limits).also { it.load(prelude, bundle(
            "var t = Date.now(); while (Date.now() - t < 1500) {} return h(sdk.Text, null, 'never');"), proto) } }!!
        val fine = rt.sync("fine@1#a") { PluginJSContext("fine@1#a", ok, limits).also { it.load(prelude, bundle("return h(sdk.Text, null, 'fine');"), proto) } }!!
        rt.enqueue("hang@1#a") { hang.call("mount", listOf(1, init)) }
        rt.sync("fine@1#a") { fine.call("mount", listOf(1, init)) }
        assertEquals(listOf("hang@1#a"), hungOwners)
        assertTrue(rt.isHung("hang@1#a"))
        assertTrue(ok.events.any { it.startsWith("commit 1 ") && it.contains("fine") }, ok.events.toString())
        // A hung owner's later jobs never run.
        var ran = false
        rt.enqueue("hang@1#a") { ran = true }
        rt.sync("fine@1#a") { }
        assertTrue(!ran)
    }

    @Test fun memoryCapStopsARunawayPlugin() {
        PluginJSContext("mem@1#a", Recorder(), limits, memoryLimitBytes = 8L * 1024 * 1024).use { c ->
            c.load(prelude, bundle("return null;"), proto)
            val err = c.call("mount", listOf(1, init)).let { null } ?: runCatching {
                c.evaluate("var a = []; for (;;) a.push(new Array(100000).fill(1));")
            }.exceptionOrNull()
            assertNotNull(err)
        }
    }

    @Test fun pinnedClockReachesThePlugin() {
        Clock.pinned = Instant.parse("2026-12-01T09:41:00Z")
        PluginJSContext("clk@1#a", Recorder(), limits).use { c ->
            assertEquals(Instant.parse("2026-12-01T09:41:00Z").toEpochMilli().toDouble(), (c.evaluate("Date.now()") as Number).toDouble())
            assertEquals("2026-12-01T09:41:00.000Z", c.evaluate("new Date().toISOString()"))
            assertEquals("1970-01-01T00:00:00.000Z", c.evaluate("new Date(0).toISOString()"))
        }
    }

    companion object {
        fun rec(kind: Char, vararg fields: String) = kind + fields.joinToString("") { "${it.length}:$it" }
        fun feed(sink: PluginHostSink, limits: SchemaLimits, out: String) = PluginJSContext.parseRecords(out, limits, sink)
    }
}

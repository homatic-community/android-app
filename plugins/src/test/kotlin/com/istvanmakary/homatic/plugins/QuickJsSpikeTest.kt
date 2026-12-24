package com.istvanmakary.homatic.plugins

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Phase 5 spike: QuickJS (quickjs-kt) as the plugin VM. Cold start with the runtime prelude + ultra-card (228 KB, the
 * worst case), memory cap, CPU timeout, microtasks, and the drained `__host` shim.
 * `HOMATIC_SPIKE_BUNDLE=<plugin.bundle.js>` runs the ultra-card part.
 */
class QuickJsSpikeTest {
    private val resources = File(System.getProperty("homatic.pluginResources"))
    private val prelude by lazy { File(resources, "homatic-runtime.js").readText() }

    /** `__host` without native callbacks: records queue in a closure, framed as `<len>:<text>`; the host drains them. */
    private val shim = """
        (function () {
          var out = "";
          function f(s) { return s.length + ":" + s; }
          var host = {
            commit: function (r, o) { if (typeof r === "number" && typeof o === "string") out += "c" + f("" + r) + f(o); },
            request: function (r, i, k, p) {
              if (typeof r === "number" && typeof i === "number" && typeof k === "string" && typeof p === "string")
                out += "r" + f("" + r) + f("" + i) + f(k) + f(p);
            },
            setTimeout: function (i, ms) { if (typeof i === "number" && typeof ms === "number") out += "t" + f("" + i) + f("" + ms); },
            clearTimeout: function (i) { if (typeof i === "number") out += "x" + f("" + i); },
            log: function (l, m) { if (typeof l === "string" && typeof m === "string") out += "l" + f(l) + f(m); }
          };
          Object.freeze(host);
          Object.defineProperty(globalThis, "__host", { value: host, writable: false, configurable: false, enumerable: false });
          Object.defineProperty(globalThis, "__homaticDrain", { value: function () { var s = out; out = ""; return s; },
            writable: false, configurable: false, enumerable: false });
        })();
    """.trimIndent()

    private fun <T> engine(memoryMb: Long = 64, timeoutMs: Long = 250, block: suspend (QuickJs) -> T): T = runBlocking {
        val js = QuickJs.create(Dispatchers.Unconfined)
        try {
            js.memoryLimit = memoryMb * 1024 * 1024
            js.maxStackSize = 512 * 1024
            js.evaluationTimeoutMillis = timeoutMs
            js.evaluate<Any?>(shim, "homatic://host.js")
            block(js)
        } finally { js.close() }
    }

    @Test fun shimIsFrozenAndDrains() = engine { js ->
        js.evaluate<Any?>("""__host.log("info", "a\u0000b:c"); try { __host = null } catch (e) {} __host.commit(1, "[]"); try { __host.log = null } catch (e) {}""")
        assertEquals("l4:info5:a\u0000b:cc1:12:[]", js.evaluate<String>("__homaticDrain()"))
        assertEquals("", js.evaluate<String>("__homaticDrain()"))
        // Microtasks run within the call that queued them (like JSC on iOS).
        js.evaluate<Any?>("""Promise.resolve().then(function () { __host.log("info", "micro") })""")
        assertEquals("l4:info5:micro", js.evaluate<String>("__homaticDrain()"))
    }

    @Test fun memoryCap() = engine(memoryMb = 16) { js ->
        val e = runCatching { js.evaluate<Any?>("var a = []; for (;;) a.push(new Array(100000).fill(1));") }.exceptionOrNull()
        println("memory cap: $e")
        assertTrue(e is QuickJsException || e is OutOfMemoryError)
        js.evaluate<Any?>("a = null")
        js.gc()
        assertEquals(2L, (js.evaluate<Any?>("1 + 1") as Number).toLong())
    }

    @Test fun cpuTimeout() = engine(timeoutMs = 250) { js ->
        val t0 = System.nanoTime()
        val e = runCatching { js.evaluate<Any?>("for (;;) {}") }.exceptionOrNull()
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("interrupted after $ms ms: $e")
        assertTrue(e != null && ms in 200..1500)
        assertEquals(3L, (js.evaluate<Any?>("1 + 2") as Number).toLong())
    }

    @Test fun preludeColdStart() {
        val t0 = System.nanoTime()
        val bc = engine { js ->
            js.evaluate<Any?>(prelude, "homatic://runtime/homatic-runtime.js")
            println("prelude (${prelude.length / 1024} KB) cold start: ${"%.1f".format((System.nanoTime() - t0) / 1e6)} ms, " +
                "protocol ${js.evaluate<Any?>("__homatic.protocol")}, memory ${js.memoryUsage.memoryUsedSize / 1024} KB")
            js.compile(prelude, "homatic://runtime/homatic-runtime.js", false)
        }
        println("prelude bytecode: ${bc.size / 1024} KB")
        val t1 = System.nanoTime()
        engine { js -> js.evaluate<Any?>(bc); println("prelude from bytecode: ${"%.1f".format((System.nanoTime() - t1) / 1e6)} ms") }
    }

    @Test fun ultraCard() {
        val path = System.getProperty("homatic.spikeBundle")
        assumeTrue(path != null && File(path).exists(), "HOMATIC_SPIKE_BUNDLE not set")
        val bundle = File(path!!).readText()
        repeat(3) { run ->
            val t0 = System.nanoTime()
            engine { js ->
                js.evaluate<Any?>(prelude, "homatic://runtime/homatic-runtime.js")
                val t1 = System.nanoTime()
                js.evaluate<Any?>(bundle, "homatic://plugin/ultra-card/plugin.bundle.js")
                val t2 = System.nanoTime()
                assertEquals(true, js.evaluate<Any?>("__homatic.isDefined()"))
                val init = """{"config":{"type":"custom:ultra-card","layout":{"rows":[{"id":"h","column_layout":"1-col","columns":[{"id":"c","modules":[{"id":"t","type":"text","text":"Living room"}]}]}]}},"entities":{},"theme":{"colorScheme":"dark"},"locale":{"language":"hu","uses24h":true},"layout":{"width":358,"viewportWidth":390,"viewportHeight":844},"storage":{},"epoch":1}"""
                js.evaluate<Any?>("__homatic.mount(1, ${JsonPrimitive(init)})")
                val out = js.evaluate<String>("__homaticDrain()")
                val t3 = System.nanoTime()
                println("run $run: prelude ${(t1 - t0) / 1_000_000} ms, bundle ${(t2 - t1) / 1_000_000} ms, mount→drain ${(t3 - t2) / 1_000_000} ms, " +
                    "out ${out.length} chars (${out.take(160)}), memory ${js.memoryUsage.memoryUsedSize / 1024} KB")
            }
        }
    }
}

package com.istvanmakary.homatic.plugins.runtime

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsInterruptedException
import com.istvanmakary.homatic.core.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive

/** What the JS side sends out, in order. Arguments are already type- and size-checked (iOS `PluginHostSink`). */
interface PluginHostSink {
    fun jsCommit(rootID: Int, ops: String)
    fun jsRequest(rootID: Int, requestID: Int, kind: String, payload: String)
    fun jsSetTimeout(timerID: Int, ms: Double)
    fun jsClearTimeout(timerID: Int)
    fun jsLog(level: String, message: String)
}

/**
 * One plugin's QuickJS context (all of that plugin's card roots live in it). Only used on the JS thread
 * ([PluginRuntime]); not thread-safe on its own.
 *
 * The only thing JS can reach is `__host` (five functions, frozen, non-writable, non-configurable). It has no native
 * callbacks at all: each function appends a length-framed record to a closure string, and [call] drains it after
 * every call and checks every field here – types, integer ranges, byte sizes – before it reaches the sink, exactly
 * like `PluginJSContext.swift`. Only `typeof` and `+` on primitives run in the shim, so a plugin can't hook it through
 * prototypes or globals.
 *
 * Unlike JSC on iOS, QuickJS enforces a memory cap and interrupts a job that runs past the watchdog limit, so a hung
 * plugin is stopped in place instead of leaking its thread.
 */
class PluginJSContext(
    val owner: String,
    private val sink: PluginHostSink,
    private val limits: SchemaLimits,
    memoryLimitBytes: Long = 32L * 1024 * 1024,
) : AutoCloseable {
    sealed class LoadError(message: String) : Exception(message) {
        class ProtocolMismatch(val got: Int) : LoadError("protocol mismatch: $got")
        class Exception(val text: String) : LoadError(text)
        class NotDefined : LoadError("plugin did not define itself")
    }

    /** The job ran past the watchdog limit and was interrupted: the plugin is disabled. */
    class Hung(val owner: String) : kotlin.Exception("plugin $owner blocked the JS thread")

    private val js: QuickJs = QuickJs.create(Dispatchers.Unconfined).apply {
        memoryLimit = memoryLimitBytes
        maxStackSize = 1024L * 1024
        evaluationTimeoutMillis = limits.watchdogMs.toLong()
    }

    init {
        eval(SHIM, "homatic://host/shim.js")
        // Gallery / tests pin the native clock (HA_NOW); the plugin's clock (useNow, `new Date()`) must agree.
        Clock.pinned?.let { pinned -> eval(pinnedDate(pinned.toEpochMilli()), "homatic://host/clock.js") }
    }

    /** Evaluates the runtime prelude and the plugin bundle; checks the protocol and that the plugin defined itself. */
    fun load(prelude: String, bundle: String, expectedProtocol: Int) {
        try { eval(prelude, "homatic://runtime/homatic-runtime.js") } catch (e: Hung) { throw e } catch (e: Throwable) { throw LoadError.Exception(text(e)) }
        val proto = (runCatching { eval("__homatic.protocol") }.getOrNull() as? Number)?.toInt() ?: -1
        if (proto != expectedProtocol) throw LoadError.ProtocolMismatch(proto)
        try { eval(bundle, "homatic://plugin/${owner.substringBefore('@')}/plugin.bundle.js") } catch (e: Hung) { throw e } catch (e: Throwable) { throw LoadError.Exception(text(e)) }
        drain()
        if (runCatching { eval("__homatic.isDefined()") }.getOrNull() != true) throw LoadError.NotDefined()
    }

    /**
     * `__homatic.<method>(...args)` with string / number / boolean args, then the queued host records go to the sink.
     * Returns the exception text, if any. Throws [Hung] when interrupted by the watchdog.
     */
    fun call(method: String, args: List<Any>): String? {
        require(METHOD.matches(method)) { "bad method $method" }
        val script = buildString {
            append("__homatic.").append(method).append('(')
            args.forEachIndexed { i, a ->
                if (i > 0) append(',')
                append(when (a) {
                    is String -> JsonPrimitive(a).toString()
                    is Int, is Long -> a.toString()
                    is Double -> if (a.isFinite()) a.toString() else "0"
                    is Boolean -> a.toString()
                    else -> error("unsupported arg ${a::class}")
                })
            }
            append(')')
        }
        val err = try { eval(script, "homatic://host/call.js"); null } catch (e: Hung) { throw e } catch (e: Throwable) { text(e) }
        drain()
        return err
    }

    /** A string-returning runtime method (`stats`). */
    fun string(method: String): String? = runCatching { eval("__homatic.$method()") as? String }.getOrNull()

    /** Tests: evaluates `script` in the plugin's global scope. */
    fun evaluate(script: String): Any? = eval(script, "homatic://test.js").also { drain() }

    val memoryUsed: Long get() = js.memoryUsage.memoryUsedSize

    override fun close() = js.close()

    private fun eval(code: String, file: String = "homatic://host/eval.js"): Any? = try {
        runBlocking { js.evaluate<Any?>(code, file) }
    } catch (e: QuickJsInterruptedException) {
        throw Hung(owner)
    }

    private fun text(e: Throwable): String = (e.message ?: e::class.simpleName ?: "exception").take(1000)

    /** Reads the queued records (`c|r|t|x|l` + `<len>:<text>` fields) and hands the valid ones to the sink. */
    private fun drain() {
        val out = runCatching { eval("__homaticDrain()") as? String }.getOrNull() ?: return
        if (out.isNotEmpty()) parseRecords(out, limits, sink)
    }

    companion object {
        private val METHOD = Regex("[A-Za-z][A-Za-z0-9]{0,31}")

        /** Parses and validates drained records; malformed input stops parsing (nothing after it is trusted). */
        fun parseRecords(out: String, limits: SchemaLimits, sink: PluginHostSink) {
            var i = 0
            fun field(): String? {
                val colon = out.indexOf(':', i)
                if (colon < 0 || colon - i > 9) return null
                val len = out.substring(i, colon).toIntOrNull() ?: return null
                if (len < 0 || colon + 1 + len > out.length) return null
                val s = out.substring(colon + 1, colon + 1 + len)
                i = colon + 1 + len
                return s
            }
            while (i < out.length) {
                val kind = out[i++]
                val n = when (kind) { 'c' -> 2; 'r' -> 4; 't' -> 2; 'x' -> 1; 'l' -> 2; else -> return }
                val f = List(n) { field() ?: return }
                when (kind) {
                    'c' -> { val root = int(f[0]) ?: continue; val ops = str(f[1], limits.maxBatchBytes) ?: continue; sink.jsCommit(root, ops) }
                    'r' -> {
                        val root = int(f[0]) ?: continue; val id = int(f[1]) ?: continue
                        val k = str(f[2], 32) ?: continue; val p = str(f[3], limits.maxRequestBytes) ?: continue
                        sink.jsRequest(root, id, k, p)
                    }
                    't' -> {
                        val id = int(f[0]) ?: continue
                        val ms = f[1].toDoubleOrNull()?.takeIf { it.isFinite() } ?: continue
                        sink.jsSetTimeout(id, ms.coerceIn(0.0, 86_400_000.0))
                    }
                    'x' -> int(f[0])?.let(sink::jsClearTimeout)
                    'l' -> { val level = str(f[0], 16) ?: continue; sink.jsLog(level, f[1].take(1000)) }
                }
            }
        }

        /** A JS number's text that is a whole number 0 ≤ n < 1e9 (Swift: finite, rounded, in range). */
        private fun int(s: String): Int? {
            if (s.isEmpty() || s.length > 9 || !s.all { it in '0'..'9' }) return null
            return s.toIntOrNull()
        }

        private fun str(s: String, maxBytes: Int): String? = s.takeIf { it.length <= maxBytes && it.encodeToByteArray().size <= maxBytes }

        private val SHIM = """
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

        /** `new Date()` / `Date.now()` at the pinned instant; `new Date(x)` and `Date(…)` unchanged (iOS does the same). */
        private fun pinnedDate(t: Long) = """
            (function () {
              const t = $t, D = Date;
              function P(...a) { return new.target ? (a.length ? new D(...a) : new D(t)) : D(); }
              Object.setPrototypeOf(P, D); P.prototype = D.prototype; P.now = () => t;
              Object.defineProperty(D.prototype, "constructor", { value: P });
              globalThis.Date = P;
            })();
        """.trimIndent()
    }
}

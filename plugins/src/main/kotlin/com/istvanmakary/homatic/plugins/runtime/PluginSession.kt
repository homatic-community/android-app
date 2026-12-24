package com.istvanmakary.homatic.plugins.runtime

import com.istvanmakary.homatic.core.AppLog
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.capabilities.PluginManifest
import com.istvanmakary.homatic.plugins.capabilities.PluginStorage
import com.istvanmakary.homatic.plugins.compact
import com.istvanmakary.homatic.plugins.host.PluginHost
import com.istvanmakary.homatic.plugins.install.InstalledPlugin
import com.istvanmakary.homatic.plugins.render.PluginText
import com.istvanmakary.homatic.plugins.render.PrimitiveSchema
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * One plugin's running context on one HA server: its JS context (on the shared JS thread), card roots, timers,
 * storage, and every request the plugin makes – each checked against the calling root's capabilities.
 *
 * Threading: JS runs on `PluginRuntime.shared`'s thread; everything the JS side sends out ([PluginHostSink]) hops to the
 * store's confined dispatcher (`store.connection.scope`), where sessions, roots and subscriptions live (the iOS
 * `@MainActor`). Public entry points called from the UI hop there themselves.
 */
class PluginSession(
    val plugin: InstalledPlugin,
    val manifest: PluginManifest,
    host: PluginHost,
    storageDirectory: File,
) : PluginHostSink {
    sealed interface State {
        data object Loading : State
        data object Ready : State
        data class Failed(val reason: String) : State
    }

    val owner = "${plugin.id}@${plugin.version}#${UUID.randomUUID().toString().take(8)}"
    private val _state = MutableStateFlow<State>(State.Loading)
    val state: StateFlow<State> = _state.asStateFlow()
    val roots = ConcurrentHashMap<Int, PluginRoot>()
    @Volatile private var js: PluginJSContext? = null
    @Volatile private var dropped = false
    private val timers = ConcurrentHashMap<Int, Job>()
    val storage = PluginStorage(storageDirectory, manifest.storageCap)
    /** Weak: the shared runtime can outlive the store (and its host) while a request is still in flight. */
    private val hostRef = WeakReference(host)
    val host: PluginHost? get() = hostRef.get()
    private val scope get() = host?.scope
    private val nextRoot = AtomicInteger(1)
    @Volatile private var idleTeardown: Job? = null
    private val limits = PrimitiveSchema.bundled.limits
    private var logCount = 0
    private var logWindow = System.nanoTime()

    /** Creates the context and evaluates prelude + bundle on the JS thread. `bundle` was sha-checked by the host. */
    fun start(prelude: String, bundle: String) {
        val owner = owner
        val protocol = PrimitiveSchema.bundled.protocolVersion
        PluginRuntime.shared.enqueue(owner) {
            val ctx = PluginJSContext(owner, this, limits)
            var failure: String? = null
            try {
                ctx.load(prelude, bundle, protocol)
            } catch (e: PluginJSContext.Hung) {
                throw e
            } catch (e: PluginJSContext.LoadError) {
                failure = e.message ?: e::class.simpleName
                ctx.close()
            }
            scope?.launch {
                if (dropped) {
                    // dropped while loading
                    if (failure == null) PluginRuntime.shared.enqueue(owner) { ctx.close() }
                } else if (failure != null) {
                    fail("load: $failure")
                } else {
                    js = ctx
                    _state.value = State.Ready
                    roots.values.forEach { it.didLoad() }
                }
            }
        }
    }

    fun fail(reason: String) {
        AppLog.metrics.error("plugin ${plugin.id} failed: $reason")
        _state.value = State.Failed(reason)
        roots.values.forEach { it.sessionFailed() }
        dropContext()
    }

    // MARK: - Roots

    fun makeRoot(config: JSON, cache: PluginTreeCache?, mountEntity: String? = null): PluginRoot {
        idleTeardown?.cancel()
        val id = nextRoot.getAndIncrement()
        val r = PluginRoot(id, this, config, cache, mountEntity)
        roots[id] = r
        scope?.launch { r.attach() }
        return r
    }

    fun remove(root: PluginRoot) {
        if (roots.remove(root.id) == null) return
        call("unmount", listOf(root.id))
        if (roots.isEmpty()) scheduleIdleTeardown()
    }

    /** No cards for 60 s: the context goes (memory scales with plugins on screen). */
    private fun scheduleIdleTeardown() {
        idleTeardown?.cancel()
        idleTeardown = scope?.launch {
            delay(idleTeardownMs)
            if (roots.isEmpty()) host?.endSession(this@PluginSession)
        }
    }

    fun dropContext() {
        dropped = true
        timers.values.forEach { it.cancel() }
        timers.clear()
        js?.let { ctx ->
            js = null
            // released on the JS thread, where it was used
            PluginRuntime.shared.enqueue(owner) { ctx.close() }
        }
    }

    /** Calls `__homatic.<method>` on the JS thread. Exceptions fail the root (or the plugin, without a root). */
    fun call(method: String, args: List<Any>, root: Int? = null) {
        val ctx = js ?: return
        PluginRuntime.shared.enqueue(owner) {
            val e = ctx.call(method, args)
            if (e != null) scope?.launch {
                val r = root?.let { roots[it] }
                if (r != null) r.fail("exception: $e") else fail("exception in $method: $e")
            }
        }
    }

    val isLoaded: Boolean get() = js != null

    /** Tests: runs `script` in the plugin's context and returns its string result. */
    suspend fun evaluateForTests(script: String): String? {
        val ctx = js ?: return null
        val done = CompletableDeferred<String?>()
        PluginRuntime.shared.enqueue(owner) { done.complete(runCatching { ctx.evaluate(script)?.toString() }.getOrNull()) }
        return done.await()
    }

    suspend fun statsForTests(): JSON? {
        val ctx = js ?: return null
        val done = CompletableDeferred<JSON?>()
        PluginRuntime.shared.enqueue(owner) { done.complete(ctx.string("stats")?.let { runCatching { parseJson(it) }.getOrNull() }) }
        return done.await()
    }

    val timerCount: Int get() = timers.size

    // MARK: - From JS (hops to the store's dispatcher, args checked)

    override fun jsCommit(rootID: Int, ops: String) {
        scope?.launch { roots[rootID]?.commit(ops) } // not this context's root: ignored
    }

    override fun jsRequest(rootID: Int, requestID: Int, kind: String, payload: String) {
        scope?.launch {
            val r = roots[rootID]
            if (r == null) {
                if (requestID > 0) resolve(requestID, Result.failure(PluginError.Denied("foreign root")))
                return@launch
            }
            val p = runCatching { parseJson(payload) }.getOrNull()
            if (p == null) { resolve(requestID, Result.failure(PluginError.Invalid("payload"))); return@launch }
            if (kind == "error") { r.fail(PluginText.sanitize(p["message"].string ?: "error", 300)); return@launch }
            if (!r.allowRequest()) { resolve(requestID, Result.failure(PluginError.Limit("rate"))); return@launch }
            inFlight.incrementAndGet()
            try {
                resolve(requestID, r.handle(kind, p))
            } finally {
                inFlight.decrementAndGet()
            }
        }
    }

    fun resolve(id: Int, r: Result<JSON>) {
        if (id <= 0) return
        r.onSuccess { v -> call("resolve", listOf(id, true, v.compact())) }
        r.onFailure { e ->
            val pe = e as? PluginError ?: PluginError.Failed("error")
            AppLog.metrics.debug("plugin ${plugin.id} request denied: ${pe.detail}")
            call("resolve", listOf(id, false, "{\"code\":\"${pe.code}\"}"))
        }
    }

    override fun jsSetTimeout(timerID: Int, ms: Double) {
        scope?.launch {
            if (timers.size >= limits.maxTimers && timers[timerID] == null) return@launch
            timers[timerID]?.cancel()
            lateinit var job: Job
            job = launch {
                delay(ms.toLong())
                if (timers.remove(timerID, job)) call("fire", listOf(timerID))
            }
            timers[timerID] = job
        }
    }

    override fun jsClearTimeout(timerID: Int) {
        scope?.launch { timers.remove(timerID)?.cancel() }
    }

    /** console → AppLog, rate-limited (20 lines / 10 s); debug verbosity only when `PluginHost.debugLogging`. */
    override fun jsLog(level: String, message: String) {
        scope?.launch {
            val now = System.nanoTime()
            if (now - logWindow > 10_000_000_000L) { logWindow = now; logCount = 0 }
            logCount++
            if (logCount > 20) return@launch
            // plugin text can carry entity states: only the fact goes to the shared diagnostics log, the text only in debug builds
            if (PluginHost.debugLogging) AppLog.metrics.debug("[${plugin.id}] $level: $message")
            else if (level == "error") AppLog.metrics.error("[${plugin.id}] console.error")
        }
    }

    companion object {
        /** Requests being answered right now, across every session (screenshot stories wait until it's 0). */
        val inFlight = AtomicInteger()
        /** How long a session without cards keeps its context. */
        @Volatile var idleTeardownMs = 60_000L
    }
}

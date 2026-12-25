package com.istvanmakary.homatic.plugins.runtime

import com.istvanmakary.homatic.core.AppLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The app-wide JS executor: one dedicated thread for every plugin context, jobs in order (iOS `PluginRuntime` +
 * `JSThread`). A job that runs past the watchdog limit is interrupted by QuickJS ([PluginJSContext.Hung]); its owner
 * is disabled for the session and its queued jobs are dropped – the thread itself stays healthy, so other plugins
 * keep running (iOS has to abandon the thread instead). After [MAX_INTERRUPTED] such jobs every plugin is off until
 * the app restarts ([allDisabled]), as on iOS after three abandoned threads.
 */
class PluginRuntime {
    private class Job(val owner: String, val run: () -> Unit)

    private val queue = LinkedBlockingQueue<Job>()
    private val hung = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val interrupted = AtomicInteger()
    private val busy = AtomicInteger()
    /** Called (on the JS thread) when an owner hung; the host disables it and tells the user. */
    @Volatile var onHung: (String) -> Unit = {}
    private val hungListeners = java.util.concurrent.CopyOnWriteArrayList<(String) -> Unit>()

    /** Like [onHung], for several hosts at once (one `PluginHost` per HA server); close the result to stop listening. */
    fun addHungListener(listener: (String) -> Unit): AutoCloseable {
        hungListeners += listener
        return AutoCloseable { hungListeners -= listener }
    }

    private val thread = Thread(null, ::loop, "homatic.js", 8L shl 20).apply { isDaemon = true; start() }

    fun isHung(owner: String) = owner in hung

    /** Jobs QuickJS had to interrupt this session (iOS: abandoned threads). */
    val interruptedJobs: Int get() = interrupted.get()

    /** After [MAX_INTERRUPTED] hangs in a session every plugin stays off until the app is relaunched (iOS `allDisabled`). */
    val allDisabled: Boolean get() = interrupted.get() >= MAX_INTERRUPTED

    /** Nothing running and nothing queued (screenshot stories wait for it). */
    val isIdle: Boolean get() = busy.get() == 0 && queue.isEmpty()

    /** Runs `job` on the JS thread after the jobs queued before it. Dropped if `owner` hung. */
    fun enqueue(owner: String, job: () -> Unit) {
        if (owner in hung || allDisabled) return
        busy.incrementAndGet()
        queue.put(Job(owner, job))
    }

    /** Runs `job` on the JS thread and waits for its result (tests, context creation). */
    fun <T> sync(owner: String, timeoutMs: Long = 5_000, job: () -> T): T? {
        if (Thread.currentThread() === thread) return job()
        val done = CountDownLatch(1)
        var result: T? = null
        enqueue(owner) { try { result = job() } finally { done.countDown() } }
        return if (done.await(timeoutMs, TimeUnit.MILLISECONDS)) result else null
    }

    private fun loop() {
        while (true) {
            val job = queue.take()
            try {
                if (job.owner !in hung && !allDisabled) job.run()
            } catch (e: PluginJSContext.Hung) {
                hung += e.owner
                val count = interrupted.incrementAndGet()
                AppLog.metrics.error("plugin ${e.owner.substringBefore('#')} blocked the JS thread: disabled ($count interrupted)")
                runCatching { onHung(e.owner) }
                hungListeners.forEach { l -> runCatching { l(e.owner) } }
            } catch (e: Throwable) {
                AppLog.metrics.error("plugin job for ${job.owner.substringBefore('#')} failed: ${e::class.simpleName}")
            } finally {
                busy.decrementAndGet()
            }
        }
    }

    /**
     * Tests: a clean runtime – queued jobs of earlier tests are dropped and the running one is waited for, so a plugin
     * that hung in a previous test can't hang again (and count towards [allDisabled]) during the next one.
     */
    fun resetForTests() {
        interrupted.set(0)
        val dropped = ArrayList<Job>()
        queue.drainTo(dropped)
        busy.addAndGet(-dropped.size)
        sync("reset") { } // the job running now (if any) finishes or is interrupted first
        hung.clear()
        interrupted.set(0)
    }

    companion object {
        const val MAX_INTERRUPTED = 3

        val shared by lazy { PluginRuntime() }
    }
}

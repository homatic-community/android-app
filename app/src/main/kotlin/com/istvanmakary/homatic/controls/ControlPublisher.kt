package com.istvanmakary.homatic.controls

import java.util.ArrayDeque
import java.util.concurrent.Flow

/**
 * A minimal single-subscriber [Flow.Publisher] for the Device Controls panel. `SubmissionPublisher` would do, but it only
 * exists from API 33 and controls run from API 30. Items wait in a queue until the subscriber requests them.
 */
@androidx.annotation.RequiresApi(30)
class ControlPublisher<T : Any> : Flow.Publisher<T> {
    private val queue = ArrayDeque<T>()
    private var subscriber: Flow.Subscriber<in T>? = null
    private var demand = 0L
    private var closed = false
    private var done = false

    override fun subscribe(s: Flow.Subscriber<in T>) {
        synchronized(this) {
            if (subscriber != null) { s.onError(IllegalStateException("one subscriber only")); return }
            subscriber = s
        }
        s.onSubscribe(object : Flow.Subscription {
            override fun request(n: Long) {
                if (n <= 0) return
                synchronized(this@ControlPublisher) { demand = if (Long.MAX_VALUE - demand < n) Long.MAX_VALUE else demand + n }
                drain()
            }

            override fun cancel() = synchronized(this@ControlPublisher) { done = true; queue.clear(); subscriber = null }
        })
        drain()
    }

    fun submit(item: T) {
        synchronized(this) { if (closed || done) return; queue.add(item) }
        drain()
    }

    fun close() {
        synchronized(this) { closed = true }
        drain()
    }

    private fun drain() {
        while (true) {
            val (s, item, complete) = synchronized(this) {
                val s = subscriber ?: return
                if (done) return
                when {
                    demand > 0 && queue.isNotEmpty() -> { demand--; Triple(s, queue.poll(), false) }
                    closed && queue.isEmpty() -> { done = true; Triple(s, null, true) }
                    else -> return
                }
            }
            if (complete) { s.onComplete(); return }
            s.onNext(item!!)
        }
    }
}

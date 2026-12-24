package com.istvanmakary.homatic.core

import java.time.Instant

/**
 * "Now" for rendering and data windows. Debug builds and tests can pin it (`HA_NOW`, ISO 8601), so story screenshots
 * come out the same on every run. The app sets [pinned] only in the debug build.
 */
object Clock {
    @Volatile var pinned: Instant? = System.getenv("HA_NOW")?.let { runCatching { Instant.parse(it) }.getOrNull() }

    fun now(): Instant = pinned ?: Instant.now()
    fun nowMillis(): Long = now().toEpochMilli()
}

/** Wall clock for timeouts and backoff: never pinned. */
internal fun monoMillis(): Long = System.nanoTime() / 1_000_000

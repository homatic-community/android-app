package com.istvanmakary.homatic.core

import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

/**
 * In-process ring buffer with the iOS categories (connection, dashboard, actions, push, metrics, doorbell), shown on the Diagnostics
 * page and shared from there. Never log tokens or full URLs (camera / media URLs carry tokens): hosts only.
 */
object AppLog {
    data class Line(val id: Int, val date: Instant, val category: String, val level: String, val text: String)

    enum class Category { connection, dashboard, actions, push, metrics, doorbell }

    /** Extra sink (logcat in the app). */
    @Volatile var sink: ((Line) -> Unit)? = null

    private const val CAPACITY = 2000
    private val lines = ArrayDeque<Line>(CAPACITY)
    private val ids = AtomicInteger()

    val connection = Logger(Category.connection)
    val dashboard = Logger(Category.dashboard)
    val actions = Logger(Category.actions)
    val push = Logger(Category.push)
    val metrics = Logger(Category.metrics)
    val doorbell = Logger(Category.doorbell)

    class Logger internal constructor(private val category: Category) {
        fun notice(text: String) = add(category, "notice", text)
        fun info(text: String) = add(category, "info", text)
        fun error(text: String) = add(category, "error", text)
        fun debug(text: String) = add(category, "debug", text)
    }

    private fun add(category: Category, level: String, text: String) {
        val line = Line(ids.incrementAndGet(), Instant.now(), category.name, level, text)
        synchronized(lines) {
            if (lines.size == CAPACITY) lines.removeFirst()
            lines.addLast(line)
        }
        sink?.invoke(line)
    }

    fun recent(limit: Int = CAPACITY): List<Line> = synchronized(lines) { lines.toList().takeLast(limit) }

    fun export(lines: List<Line>, header: String): String {
        val f = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(java.time.ZoneId.systemDefault())
        return header + "\n" + lines.joinToString("\n") {
            "${f.format(it.date)} [${it.category}] ${if (it.level == "notice") "" else it.level + ": "}${it.text}"
        }
    }
}

/** Product analytics hook (TelemetryDeck in the app); no-op in :core tests. Same signal names as iOS. */
object Telemetry {
    fun interface Sink { fun signal(name: String, params: Map<String, String>, value: Double?) }

    @Volatile var sink: Sink? = null
    private val sentOnce = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun signal(name: String, params: Map<String, String> = emptyMap(), value: Double? = null) {
        sink?.signal(name, params, value)
    }

    /** Once per process per `key` (e.g. one "Connection.connected" per route). */
    fun once(name: String, key: String, params: Map<String, String> = emptyMap(), value: Double? = null) {
        if (sentOnce.add(key)) signal(name, params, value)
    }

    /** 0, 1-9, 10-99, 100-499, 500-999, 1000+: counts that don't fingerprint a home (iOS `Telemetry.bucket`). */
    fun bucket(n: Int): String = when {
        n <= 0 -> "0"
        n < 10 -> "1-9"
        n < 100 -> "10-99"
        n < 500 -> "100-499"
        n < 1000 -> "500-999"
        else -> "1000+"
    }

    /**
     * For log lines: the error kind plus the host only. Exception messages from the network stack carry `ip:port` or
     * URLs (iOS logs localizedDescription, which has none), so they never reach the log; HA's own errors (no URLs) do.
     */
    fun describe(t: Throwable, host: String? = null): String = when (t) {
        is HAError -> t.message ?: t.kind
        is HAAuth.Failure -> "auth"
        else -> logKind(t) + (host?.let { " ($it)" } ?: "")
    }

    private fun logKind(t: Throwable): String = when (t) {
        is java.net.SocketTimeoutException -> "timeout"
        is java.net.UnknownHostException -> "dns"
        is java.net.ConnectException -> "refused"
        is javax.net.ssl.SSLException -> "tls"
        is java.io.IOException -> "io"
        else -> kind(t)
    }

    /**
     * Short error kind for signals: never the message (it can carry hosts). iOS `Telemetry.kind`'s vocabulary, so one
     * dashboard reads both: network errors as the URLError code iOS reports for the same failure, the app's own errors
     * as their type name (the sealed parent, like a Swift error enum), anything else "other".
     */
    fun kind(t: Throwable): String = when (t) {
        is HAError -> t.kind
        is com.istvanmakary.homatic.core.lovelace.DashboardStrategy.Unsupported -> "unsupportedStrategy"
        is java.net.SocketTimeoutException -> "url.-1001"
        is java.net.UnknownHostException -> "url.-1003"
        is java.net.ConnectException, is java.net.NoRouteToHostException -> "url.-1004"
        is javax.net.ssl.SSLException -> "url.-1200"
        is java.io.IOException -> if (t.javaClass.name.startsWith(OWN)) ownType(t) else "url.-1005"
        else -> if (t.javaClass.name.startsWith(OWN)) ownType(t) else "other"
    }

    private const val OWN = "com.istvanmakary.homatic."

    /** The outermost own exception class below Exception (HAAuth.Failure.Http → "Failure"); release keeps the names. */
    private fun ownType(t: Throwable): String {
        var c: Class<*> = t.javaClass
        while (c.superclass?.name?.startsWith(OWN) == true) c = c.superclass
        return c.simpleName.ifEmpty { "other" }
    }
}

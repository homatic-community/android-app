package com.istvanmakary.homatic.core.telemetry

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.UUID

/**
 * The Android counterpart of iOS `MetricReports` (MetricKit): what `ApplicationExitInfo` and the app's own crash log
 * say, kept on the device only – the last [Store.keep] reports as JSON files – and shown / shared from Diagnostics.
 * `metrics` = exit summary (the daily metrics), `diagnostics` = crashes / ANRs with their stack traces.
 */
object ExitReports {
    enum class Kind { metrics, diagnostics }

    class Report(val file: File, val kind: Kind, val beginMs: Long, val endMs: Long, val summary: String)

    /**
     * `{header…, "payload": <payload bytes>}` without parsing the payload (stack traces nest deep: parsing and
     * re-serialising them overflowed small stacks on iOS).
     */
    fun wrap(header: ByteArray, payload: ByteArray): ByteArray {
        val tail = "\"payload\":".toByteArray()
        val body = if (payload.isEmpty()) "{}".toByteArray() else payload
        val out = java.io.ByteArrayOutputStream(header.size + tail.size + body.size + 2)
        out.write(header, 0, header.size - 1) // without the closing }
        out.write(','.code)
        out.write(tail)
        out.write(body)
        out.write('}'.code)
        return out.toByteArray()
    }

    fun header(kind: Kind, beginMs: Long, endMs: Long, summary: String): ByteArray =
        JsonObject(sortedMapOf<String, kotlinx.serialization.json.JsonElement>(
            "kind" to JsonPrimitive(kind.name), "begin" to JsonPrimitive(beginMs / 1000.0), "end" to JsonPrimitive(endMs / 1000.0),
            "summary" to JsonPrimitive(summary))).toString().toByteArray()

    /** The kept reports in one directory (`<kind>-<end>-<id>.json` + a small `.header` file the list reads). */
    class Store(private val dir: File, private val keep: Int = 30) {
        fun save(kind: Kind, payload: ByteArray, beginMs: Long, endMs: Long, summary: String): File {
            dir.mkdirs()
            val h = header(kind, beginMs, endMs, summary)
            val file = File(dir, "${kind.name}-${endMs / 1000}-${UUID.randomUUID().toString().take(6)}.json")
            atomicWrite(file, wrap(h, payload))
            atomicWrite(headerFile(file), h)
            reports().drop(keep).forEach { delete(it.file) }
            return file
        }

        /** Kept reports, newest first. */
        fun reports(): List<Report> = (dir.listFiles() ?: emptyArray()).filter { it.extension == "json" }.mapNotNull { f ->
            val data = runCatching { headerFile(f).takeIf { it.exists() }?.readText() ?: f.readText() }.getOrNull() ?: return@mapNotNull null
            val j = runCatching { Json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return@mapNotNull null
            val kind = j["kind"]?.jsonPrimitive?.content?.let { k -> Kind.entries.firstOrNull { it.name == k } } ?: return@mapNotNull null
            val begin = j["begin"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val end = j["end"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            Report(f, kind, (begin * 1000).toLong(), (end * 1000).toLong(), j["summary"]?.jsonPrimitive?.content ?: "")
        }.sortedByDescending { it.endMs }

        fun deleteAll() { dir.deleteRecursively() }
        fun delete(file: File) { file.delete(); headerFile(file).delete() }

        private fun headerFile(report: File) = File(report.parentFile, report.nameWithoutExtension + ".header")

        private fun atomicWrite(file: File, bytes: ByteArray) {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) { file.writeBytes(bytes); tmp.delete() }
        }
    }
}

/** `ApplicationExitInfo.REASON_*` by their (stable) numbers, so the shaping runs in plain JVM tests. */
enum class ExitReason(val code: Int, val label: String, val abnormal: Boolean = false) {
    Unknown(0, "unknown"), ExitSelf(1, "exit self"), Signaled(2, "signaled", abnormal = true),
    LowMemory(3, "low memory", abnormal = true), Crash(4, "crash", abnormal = true),
    CrashNative(5, "native crash", abnormal = true), Anr(6, "ANR", abnormal = true),
    InitializationFailure(7, "initialization failure", abnormal = true), PermissionChange(8, "permission change"),
    ExcessiveResourceUsage(9, "excessive resource usage", abnormal = true), UserRequested(10, "user requested"),
    UserStopped(11, "user stopped"), DependencyDied(12, "dependency died"), Other(13, "other"), Freezer(14, "freezer"),
    PackageStateChange(15, "package state change"), PackageUpdated(16, "package updated");

    companion object {
        fun of(code: Int): ExitReason = entries.firstOrNull { it.code == code } ?: Unknown
    }
}

/** One `ApplicationExitInfo` (no PID, no process name: only what the reports show). */
data class ExitRecord(val timestampMs: Long, val reason: ExitReason, val importance: Int, val description: String?, val pssKb: Long, val rssKb: Long)

/** Summaries and signal parameters from the exits (iOS `MetricReports.didReceive`). */
object ExitSummary {
    /** "0.1.0 · exits: 3 abnormal, 1 memory, 1 ANR" */
    fun metrics(version: String, records: List<ExitRecord>): String =
        "$version · exits: ${abnormal(records)} abnormal, ${memory(records)} memory, ${anr(records)} ANR"

    fun abnormal(r: List<ExitRecord>) = r.count { it.reason.abnormal }
    fun memory(r: List<ExitRecord>) = r.count { it.reason == ExitReason.LowMemory }
    fun anr(r: List<ExitRecord>) = r.count { it.reason == ExitReason.Anr }

    /** Counts per diagnostic kind, like MetricKit's: crash (Java + native), hang (ANR), memory, CPU (excessive use). */
    fun diagnosticCounts(r: List<ExitRecord>): List<Pair<String, Int>> = listOf(
        "crash" to r.count { it.reason == ExitReason.Crash || it.reason == ExitReason.CrashNative },
        "hang" to anr(r),
        "memory" to memory(r),
        "CPU" to r.count { it.reason == ExitReason.ExcessiveResourceUsage },
    )

    /** "1 crash, 2 hang", or "–" when nothing happened. */
    fun diagnostics(r: List<ExitRecord>): String =
        diagnosticCounts(r).filter { it.second > 0 }.joinToString(", ") { "${it.second} ${it.first}" }.ifEmpty { "–" }

    fun isDiagnostic(r: ExitRecord) = diagnosticCounts(listOf(r)).any { it.second > 0 }

    /** Parameters of the `MetricKit.exits` signal (same names as iOS). */
    fun exitsSignal(r: List<ExitRecord>) = mapOf("abnormal" to abnormal(r).toString(), "memory" to memory(r).toString(), "watchdog" to anr(r).toString())

    /** Parameters of the `MetricKit.diagnostics` signal: counts only, the stacks stay in the file. */
    fun diagnosticsSignal(r: List<ExitRecord>) = diagnosticCounts(r).associate { it.first to it.second.toString() }

    /** The shared file's payload: the exit records and the own crash logs / ANR traces. */
    fun payload(records: List<ExitRecord>, crashes: List<String>, traces: List<String> = emptyList()): ByteArray = JsonObject(mapOf(
        "exits" to JsonArray(records.map { e ->
            JsonObject(mapOf(
                "time" to JsonPrimitive(e.timestampMs / 1000.0), "reason" to JsonPrimitive(e.reason.label),
                "importance" to JsonPrimitive(e.importance), "description" to JsonPrimitive(e.description ?: ""),
                "pssKb" to JsonPrimitive(e.pssKb), "rssKb" to JsonPrimitive(e.rssKb)))
        }),
        "crashLogs" to JsonArray(crashes.map(::JsonPrimitive)),
        "anrTraces" to JsonArray(traces.map(::JsonPrimitive)),
    )).toString().toByteArray()
}

/** The text of the own uncaught-exception log (`filesDir/diagnostics/crash-<ms>.txt`). Never the message: it can hold hosts. */
object CrashLog {
    fun format(timeMs: Long, version: String, thread: String, error: Throwable, recent: List<String> = emptyList(), maxFrames: Int = 60): String = buildString {
        appendLine("Homatic $version")
        appendLine("time: ${java.time.Instant.ofEpochMilli(timeMs)}")
        appendLine("thread: $thread")
        var t: Throwable? = error
        var depth = 0
        while (t != null && depth < 5) {
            appendLine(if (depth == 0) "exception: ${t::class.java.name}" else "caused by: ${t::class.java.name}")
            t.stackTrace.take(maxFrames).forEach { appendLine("    at $it") }
            val c = t.cause; t = if (c === t) null else c
            depth++
        }
        if (recent.isNotEmpty()) { appendLine("log:"); recent.forEach { appendLine("  $it") } }
    }

    fun fileName(timeMs: Long) = "crash-$timeMs.txt"
}

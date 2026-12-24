package com.istvanmakary.homatic.plugins.runtime

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson

/** The protocol limits from `primitives.schema.json` (the pinned SDK schema); defaults match the iOS `Limits`. */
data class SchemaLimits(
    val maxNodes: Int = 500,
    val maxOpsPerBatch: Int = 2000,
    val maxPropBytes: Int = 2048,
    val maxTextLength: Int = 1000,
    val maxDepth: Int = 32,
    val maxBatchBytes: Int = 262_144,
    val maxTimers: Int = 256,
    val maxRequestsPerSecond: Int = 10,
    val maxSubscriptions: Int = 8,
    val maxRequestBytes: Int = 16_384,
    val maxBundleBytes: Int = 262_144,
    val maxPackageBytes: Int = 1_048_576,
    val watchdogMs: Int = 250,
    /** Every limit in the schema, by name (history, charts, templates…), for the request handlers. */
    val all: Map<String, Int> = emptyMap(),
) {
    operator fun get(name: String): Int? = all[name]

    companion object {
        fun from(schema: JSON): SchemaLimits {
            val m = schema["limits"].obj.orEmpty().mapNotNull { (k, v) -> v.int?.let { k to it } }.toMap()
            val d = SchemaLimits()
            return SchemaLimits(
                maxNodes = m["maxNodes"] ?: d.maxNodes, maxOpsPerBatch = m["maxOpsPerBatch"] ?: d.maxOpsPerBatch,
                maxPropBytes = m["maxPropBytes"] ?: d.maxPropBytes, maxTextLength = m["maxTextLength"] ?: d.maxTextLength,
                maxDepth = m["maxDepth"] ?: d.maxDepth, maxBatchBytes = m["maxBatchBytes"] ?: d.maxBatchBytes,
                maxTimers = m["maxTimers"] ?: d.maxTimers, maxRequestsPerSecond = m["maxRequestsPerSecond"] ?: d.maxRequestsPerSecond,
                maxSubscriptions = m["maxSubscriptions"] ?: d.maxSubscriptions, maxRequestBytes = m["maxRequestBytes"] ?: d.maxRequestBytes,
                maxBundleBytes = m["maxBundleBytes"] ?: d.maxBundleBytes, maxPackageBytes = m["maxPackageBytes"] ?: d.maxPackageBytes,
                watchdogMs = m["watchdogMs"] ?: d.watchdogMs, all = m,
            )
        }

        fun protocol(schema: JSON): Int = schema["protocol"].int ?: 1

        fun parse(text: String): Pair<Int, SchemaLimits> = parseJson(text).let { protocol(it) to from(it) }
    }
}

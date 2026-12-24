package com.istvanmakary.homatic.core.telemetry

import com.istvanmakary.homatic.core.Telemetry
import com.istvanmakary.homatic.core.lovelace.KnownCardTypes

/** What may leave the app in a signal (iOS `Telemetry.cardType` / `bucket`). */
object TelemetryShape {
    /**
     * A card type to report: core types and public community cards (HACS, homatic-plugins) as they are; any other
     * `custom:` type – maybe a card written for one home – as `custom:(other)`; none as `(missing)`.
     */
    fun cardType(type: String): String {
        if (type.isEmpty()) return "(missing)"
        if (!type.startsWith("custom:")) return type
        return if (type.removePrefix("custom:").lowercase() in KnownCardTypes.names) type else "custom:(other)"
    }

    /** 0, 1–9, 10–99, 100–499, 500–999, 1000+: counts that don't fingerprint a home. */
    fun bucket(n: Int): String = when {
        n == 0 -> "0"
        n in 1..9 -> "1-9"
        n in 10..99 -> "10-99"
        n in 100..499 -> "100-499"
        n in 500..999 -> "500-999"
        else -> "1000+"
    }
}

/** `Telemetry.cardType(type)` / `Telemetry.bucket(n)` as on iOS. */
fun Telemetry.cardType(type: String) = TelemetryShape.cardType(type)
fun Telemetry.bucket(n: Int) = TelemetryShape.bucket(n)

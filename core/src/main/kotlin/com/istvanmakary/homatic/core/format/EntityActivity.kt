package com.istvanmakary.homatic.core.format

import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.Entity
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.swiftDouble
import java.time.Duration
import java.time.Instant

/**
 * "Follow in a Live Activity": one entity on the lock screen. The content state a follow notification / ongoing
 * notification shows, built from the entity (iOS `EntityActivityAttributes.ContentState`).
 */
data class EntityActivityState(
    val stateText: String,
    /** Name of the current program / track etc., if the entity has one. */
    val detail: String?,
    /** 0…1: position, percentage, battery, brightness. */
    val progress: Double?,
    /** The end of the current run (timer, washing machine's remaining time). */
    val endDate: Instant?,
    val active: Boolean,
    val symbol: String,
) {
    companion object {
        fun of(e: Entity, now: Instant = Clock.now()): EntityActivityState = EntityActivityState(
            stateText = Format.tileSecondary(e),
            detail = listOf("media_title", "program", "job_state", "status").asSequence()
                .mapNotNull { e.attributes[it].string }.firstOrNull { it.isNotEmpty() && it != e.state },
            progress = progress(e),
            endDate = endDate(e, now),
            active = Format.isActive(e),
            symbol = Icons.mdiName(null, e),
        )

        private fun progress(e: Entity): Double? {
            val a = e.attributes
            for (k in listOf("progress", "percentage", "current_position", "battery_level")) {
                a[k].double?.let { return (it / 100).coerceIn(0.0, 1.0) }
            }
            if (e.domain == "light" && e.state == "on") a["brightness"].double?.let { return (it / 255).coerceIn(0.0, 1.0) }
            if (e.unit == "%") e.numericState?.let { return (it / 100).coerceIn(0.0, 1.0) }
            return null
        }

        private fun endDate(e: Entity, now: Instant): Instant? {
            val a = e.attributes
            a["finishes_at"].string?.let { s -> Iso8601.parse(s)?.let { return it } }
            if (e.deviceClass == "timestamp") Iso8601.parse(e.state)?.let { if (it > now) return it }
            val r = a["remaining_time"] ?: a["remaining"] ?: return null
            r.double?.let { minutes -> return if (minutes > 0) plus(now, minutes * 60) else null }
            // "1:23:45" / "23:45"
            val parts = (r.string ?: "").split(':').filter { it.isNotEmpty() }.mapNotNull { swiftDouble(it) }
            if (parts.size !in 2..3) return null
            val seconds = parts.fold(0.0) { acc, x -> acc * 60 + x } * (if (parts.size == 2) 60 else 1)
            return if (seconds > 0) plus(now, seconds) else null
        }

        private fun plus(now: Instant, seconds: Double): Instant = now.plus(Duration.ofNanos((seconds * 1e9).toLong()))
    }
}

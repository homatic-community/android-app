package com.istvanmakary.homatic.core.feedback

/** The few preferences the schedule keeps (SharedPreferences in the app, a map in tests; iOS `UserDefaults`). */
interface ScheduleStore {
    fun long(key: String): Long?
    fun string(key: String): String?
    fun int(key: String): Int
    fun putLong(key: String, value: Long)
    fun putString(key: String, value: String)
    fun putInt(key: String, value: Int)
    fun remove(key: String)
}

class MemoryScheduleStore : ScheduleStore {
    private val map = HashMap<String, Any>()
    override fun long(key: String) = map[key] as? Long
    override fun string(key: String) = map[key] as? String
    override fun int(key: String) = map[key] as? Int ?: 0
    override fun putLong(key: String, value: Long) { map[key] = value }
    override fun putString(key: String, value: String) { map[key] = value }
    override fun putInt(key: String, value: Int) { map[key] = value }
    override fun remove(key: String) { map.remove(key) }
}

/**
 * When the feedback banner offers itself: 2 days after the setup, then 2 days after each new minor version.
 * At most once per version – a tap or ✕ ends it, unanswered it shows twice. Profile → Feedback works any time.
 * Times are epoch milliseconds (iOS `Date`).
 */
object FeedbackSchedule {
    enum class Trigger(val raw: String) {
        AutoSetup("auto_setup"), AutoVersion("auto_version"), Profile("profile");
    }

    const val SETUP_AT = "feedback_setup_at"
    const val VERSION = "feedback_version"
    const val VERSION_AT = "feedback_version_at"
    const val OFFERED = "feedback_offered_version"
    const val SHOWN = "feedback_shown_count"
    const val DELAY_MS = 2L * 24 * 3600 * 1000
    const val MAX_SHOWS = 2

    /** "0.2.3" → "0.2": patch builds don't ask again. */
    fun minor(version: String): String = version.split('.').filter { it.isNotEmpty() }.take(2).joinToString(".")

    /** Every launch: notes a new version's first day. Already set-up users (no setup date yet) start counting now. */
    fun launch(d: ScheduleStore, onboarded: Boolean, version: String, now: Long) {
        if (d.string(VERSION) != version) {
            d.putString(VERSION, version)
            d.putLong(VERSION_AT, now)
            d.putInt(SHOWN, 0)
        }
        if (onboarded && d.long(SETUP_AT) == null) d.putLong(SETUP_AT, now)
    }

    /** The onboarding has just been finished. */
    fun setupFinished(d: ScheduleStore, now: Long) = d.putLong(SETUP_AT, now)

    /** Signed out: the next setup counts again. */
    fun reset(d: ScheduleStore) = d.remove(SETUP_AT)

    /** The banner to offer now, if any. [forceDue]: debug builds, to see it (iOS `HA_FEEDBACK_DUE`). */
    fun due(d: ScheduleStore, version: String, now: Long, forceDue: Boolean = false): Trigger? {
        if (forceDue) return Trigger.AutoSetup
        val setupAt = d.long(SETUP_AT) ?: return null
        val versionAt = d.long(VERSION_AT) ?: return null
        if (d.string(OFFERED) == version || now - maxOf(setupAt, versionAt) < DELAY_MS) return null
        return if (d.string(OFFERED) == null) Trigger.AutoSetup else Trigger.AutoVersion
    }

    /** The banner appeared; after [MAX_SHOWS] unanswered ones the version counts as offered. */
    fun shown(d: ScheduleStore, version: String) {
        val n = d.int(SHOWN) + 1
        d.putInt(SHOWN, n)
        if (n >= MAX_SHOWS) d.putString(OFFERED, version)
    }

    /** Tapped or dismissed: not again for this version. */
    fun answered(d: ScheduleStore, version: String) = d.putString(OFFERED, version)
}

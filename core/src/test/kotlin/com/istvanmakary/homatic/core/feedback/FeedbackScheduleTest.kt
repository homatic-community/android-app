package com.istvanmakary.homatic.core.feedback

import com.istvanmakary.homatic.core.feedback.FeedbackSchedule.Trigger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** `FeedbackScheduleTests.swift`. */
class FeedbackScheduleTest {
    private val t0 = 1_800_000_000_000L
    private fun days(n: Double) = t0 + (n * 24 * 3600 * 1000).toLong()
    private fun d() = MemoryScheduleStore()

    @Test fun minorDropsPatch() {
        assertEquals("0.2", FeedbackSchedule.minor("0.2.3"))
        assertEquals("1.0", FeedbackSchedule.minor("1.0"))
    }

    @Test fun dueTwoDaysAfterSetup() {
        val d = d()
        FeedbackSchedule.launch(d, onboarded = false, version = "0.2", now = t0)
        FeedbackSchedule.setupFinished(d, t0)
        assertNull(FeedbackSchedule.due(d, "0.2", days(1.9)))
        assertEquals(Trigger.AutoSetup, FeedbackSchedule.due(d, "0.2", days(2.0)))
    }

    @Test fun notBeforeOnboarding() {
        val d = d()
        FeedbackSchedule.launch(d, onboarded = false, version = "0.2", now = t0)
        assertNull(FeedbackSchedule.due(d, "0.2", days(5.0)))
    }

    @Test fun existingUsersCountFromTheUpdate() {
        val d = d()
        FeedbackSchedule.launch(d, onboarded = true, version = "0.2", now = t0)
        assertNull(FeedbackSchedule.due(d, "0.2", days(1.0)))
        assertEquals(Trigger.AutoSetup, FeedbackSchedule.due(d, "0.2", days(2.0)))
    }

    @Test fun answeredOncePerVersionThenAgainAfterUpdate() {
        val d = d()
        FeedbackSchedule.launch(d, onboarded = true, version = "0.2", now = t0)
        FeedbackSchedule.answered(d, "0.2")
        assertNull(FeedbackSchedule.due(d, "0.2", days(10.0)))
        FeedbackSchedule.launch(d, onboarded = true, version = "0.3", now = days(10.0))
        assertNull(FeedbackSchedule.due(d, "0.3", days(11.0)))
        assertEquals(Trigger.AutoVersion, FeedbackSchedule.due(d, "0.3", days(12.0)))
    }

    @Test fun unansweredShowsTwice() {
        val d = d()
        FeedbackSchedule.launch(d, onboarded = true, version = "0.2", now = t0)
        FeedbackSchedule.shown(d, "0.2")
        assertNotNull(FeedbackSchedule.due(d, "0.2", days(3.0)))
        FeedbackSchedule.shown(d, "0.2")
        assertNull(FeedbackSchedule.due(d, "0.2", days(3.0)))
    }

    @Test fun signOutRestartsTheSetupClock() {
        val d = d()
        FeedbackSchedule.launch(d, onboarded = true, version = "0.2", now = t0)
        FeedbackSchedule.reset(d)
        assertNull(FeedbackSchedule.due(d, "0.2", days(5.0)))
        FeedbackSchedule.setupFinished(d, days(5.0))
        assertEquals(Trigger.AutoSetup, FeedbackSchedule.due(d, "0.2", days(7.0)))
    }

    @Test fun forcedDueForDebugBuilds() {
        assertEquals(Trigger.AutoSetup, FeedbackSchedule.due(d(), "0.2", t0, forceDue = true))
    }

    @Test fun triggersMatchTheWorkersSet() {
        assertEquals(listOf("auto_setup", "auto_version", "profile"), Trigger.entries.map { it.raw })
    }
}

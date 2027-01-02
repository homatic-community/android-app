package com.istvanmakary.homatic.core.doorbell

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The call flow of [DoorbellCenter] on virtual time: dedupe, the ring's end, timeout, answering, the intercom buttons. */
@OptIn(ExperimentalCoroutinesApi::class)
class DoorbellCenterTest {
    private val hikvision = DoorbellConfig("Bejárat", "sensor.main_door_call_state", ringValue = "ringing", camera = "camera.kapu",
        unlock = "switch.main_door_door_relay_0", answer = "button.indoor_answer_call", hangup = "button.indoor_hangup_call", hangUpOnAnswer = true)

    private class FakeMedia(canTalk: Boolean) : DoorbellMedia {
        val starts = mutableListOf<Boolean>()
        var stopped = false
        var mic = false
        var sound = false
        override val status = MutableStateFlow(DoorbellMedia.Status(canTalk = canTalk))
        override suspend fun start(config: DoorbellConfig, talk: Boolean) { starts += talk; status.value = status.value.copy(state = DoorbellMedia.State.Live) }
        override fun setTalking(on: Boolean) { mic = on }
        override fun setAudible(on: Boolean) { sound = on }
        override fun stop() { stopped = true }
    }

    private class Fake : DoorbellPlatform {
        override var inForeground = true
        var ringing = 0
        var stopped = 0
        val services = mutableListOf<String>()
        val missed = mutableListOf<String>()
        val audio = mutableListOf<Pair<Boolean, Boolean>>()
        var signal: String? = "ringing"
        var canTalk = true
        val media = mutableListOf<FakeMedia>()
        override fun startRinging(call: DoorbellCall) { ringing++ }
        override fun stopRinging(call: DoorbellCall) { stopped++ }
        override fun callAudio(active: Boolean, speaker: Boolean) { audio += active to speaker }
        override suspend fun requestMicrophone() = true
        override fun newMedia(): DoorbellMedia = FakeMedia(canTalk).also { media += it }
        override suspend fun notifyMissed(call: DoorbellCall) { missed += call.id }
        override suspend fun callService(domain: String, service: String, entityID: String) { services += "$domain.$service $entityID" }
        override suspend fun signalState(entityID: String) = signal
    }

    private fun TestScope.center(p: Fake) = DoorbellCenter(backgroundScope, p)

    @Test fun theSameRingFromBothSourcesIsOneCall() = runTest {
        val p = Fake()
        val c = center(p)
        c.ring(hikvision, "1767261346")
        val call = c.call.value!!
        c.ring(hikvision, "1767261346", push = true)
        assertSame(call, c.call.value)
        // Another ring while it's up (the visitor again): the call stays.
        c.ring(hikvision, "1767261350")
        assertSame(call, c.call.value)
        assertEquals(1, p.ringing)
        assertFalse(call.viaNotification)
    }

    @Test fun aPushWithTheAppClosedRingsThroughTheNotification() = runTest {
        val p = Fake().apply { inForeground = false }
        val c = center(p)
        c.ring(hikvision, "1", push = true)
        assertTrue(c.call.value!!.viaNotification)
    }

    @Test fun answeredElsewhereEndsARingingCall() = runTest {
        val p = Fake()
        val c = center(p)
        c.ring(hikvision, "1")
        val call = c.call.value!!
        c.signalChanged("ringing", hikvision.signal)
        assertEquals(DoorbellCall.Phase.Ringing, call.phase)
        // Another doorbell's signal going idle doesn't end this one's call.
        c.signalChanged("idle", "sensor.back_door_call_state")
        assertEquals(DoorbellCall.Phase.Ringing, call.phase)
        c.signalChanged("dismissed", hikvision.signal)
        assertEquals(DoorbellCall.Phase.Ended, call.phase)
        assertTrue(p.media.single().stopped)
        advanceTimeBy(1_000)
        assertNull(c.call.value)
        assertTrue(p.missed.isEmpty())
    }

    @Test fun inTheBackgroundTheSignalIsPolled() = runTest {
        val p = Fake().apply { inForeground = false }
        val c = center(p)
        c.ring(hikvision, "1", push = true)
        val call = c.call.value!!
        advanceTimeBy(2_500)
        assertEquals(DoorbellCall.Phase.Ringing, call.phase)
        p.signal = "idle"
        advanceTimeBy(2_000)
        assertEquals(DoorbellCall.Phase.Ended, call.phase)
    }

    @Test fun unansweredRingsTimeOutAsMissed() = runTest {
        val p = Fake()
        val c = center(p)
        c.ring(hikvision, "1767261346")
        val call = c.call.value!!
        advanceTimeBy(44_000)
        assertEquals(DoorbellCall.Phase.Ringing, call.phase)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(DoorbellCall.Phase.Ended, call.phase)
        assertEquals(listOf("1767261346"), p.missed)
    }

    @Test fun theDoorbellsOwnTimeoutWins() = runTest {
        val p = Fake()
        val c = center(p)
        c.ring(hikvision.copy(timeout = 90), "1767261346")
        val call = c.call.value!!
        advanceTimeBy(60_000)
        assertEquals(DoorbellCall.Phase.Ringing, call.phase)
        advanceTimeBy(31_000)
        runCurrent()
        assertEquals(DoorbellCall.Phase.Ended, call.phase)
    }

    @Test fun answerPressesAnswerThenReleasesAndTalks() = runTest {
        val p = Fake()
        val c = center(p)
        c.ring(hikvision, "1")
        runCurrent()
        val call = c.call.value!!
        c.answer()
        runCurrent()
        assertEquals(DoorbellCall.Phase.Active, call.phase)
        assertEquals(listOf("button.press button.indoor_answer_call"), p.services)
        assertTrue(call.state.value.micConnecting) // waits for the door station to leave the ring
        p.signal = "idle"
        advanceTimeBy(1_100)
        assertEquals(listOf("button.press button.indoor_answer_call", "button.press button.indoor_hangup_call"), p.services)
        advanceUntilIdle()
        assertFalse(call.state.value.micConnecting)
        // The ringing connection was replaced by one with the microphone, which is on.
        assertEquals(listOf(false), p.media[0].starts)
        assertTrue(p.media[0].stopped)
        assertEquals(listOf(true), p.media[1].starts)
        assertSame(p.media[1], call.state.value.media)
        assertTrue(p.media[1].mic)
        assertTrue(p.media[1].sound)
        assertEquals(true to true, p.audio.last()) // speaker on by default
        // Hanging up: the intercom was released already, nothing more to press.
        c.hangUp()
        assertEquals(2, p.services.size)
        assertEquals(false to false, p.audio.last())
    }

    @Test fun withoutHangUpOnAnswerTheHangUpButtonEndsTheCall() = runTest {
        val p = Fake().apply { canTalk = false }
        val c = center(p)
        c.ring(hikvision.copy(hangUpOnAnswer = null, go2rtcStream = null), "1")
        runCurrent()
        c.answer()
        advanceUntilIdle()
        assertEquals(1, p.media.size) // no talk path: the ringing connection stays, now audible
        assertTrue(p.media[0].sound)
        c.hangUp()
        runCurrent()
        assertEquals(listOf("button.press button.indoor_answer_call", "button.press button.indoor_hangup_call"), p.services)
    }

    @Test fun testRingsNeverPressTheIntercom() = runTest {
        val p = Fake()
        val c = center(p)
        c.ring(hikvision, "test-abc")
        runCurrent()
        c.answer()
        advanceUntilIdle()
        c.hangUp()
        advanceUntilIdle()
        assertTrue(p.services.isEmpty())
    }

    @Test fun unlockOpensAndEndsTheCall() = runTest {
        val p = Fake()
        val c = center(p)
        c.ring(hikvision, "1")
        val call = c.call.value!!
        c.unlockDoor()
        runCurrent()
        assertEquals(DoorbellCall.Unlock.Done, call.state.value.unlock)
        assertEquals(listOf("homeassistant.turn_on switch.main_door_door_relay_0"), p.services)
        advanceTimeBy(4_100)
        assertEquals(DoorbellCall.Phase.Ended, call.phase)
    }

    @Test fun muteAndSpeaker() = runTest {
        val p = Fake()
        val c = center(p)
        c.ring(hikvision.copy(hangUpOnAnswer = null), "test-1")
        runCurrent()
        c.answer()
        advanceUntilIdle()
        val call = c.call.value!!
        c.setMuted(true)
        assertTrue(call.state.value.muted)
        assertFalse(p.media.last().mic)
        c.setSpeaker(false)
        assertEquals(true to false, p.audio.last())
    }

    @Test fun declineDismissesAfterAMoment() = runTest {
        val p = Fake()
        val c = center(p)
        c.ring(hikvision, "1")
        c.decline()
        assertEquals(DoorbellCall.Phase.Ended, c.call.value!!.phase)
        assertEquals(1, p.stopped)
        advanceTimeBy(900)
        assertNull(c.call.value)
        // The same ring again (the push after the socket): still the same one, not a new call.
        c.ring(hikvision, "1", push = true)
        assertNull(c.call.value)
    }

}

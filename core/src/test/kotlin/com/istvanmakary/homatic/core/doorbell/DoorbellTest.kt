package com.istvanmakary.homatic.core.doorbell

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

/** Doorbell calls: guessing the setup, what counts as a ring, the automation the app writes, the push payload (iOS `DoorbellTests`). */
class DoorbellTest {
    /** The Hikvision Doorbell add-on's entities (as on the real server), plus noise. */
    private val hikvision = listOf("sensor.main_door_call_state", "button.main_door_answer_call_2", "button.main_door_hangup_call_2",
        "button.main_door_reject_call_2", "switch.main_door_door_relay_0", "switch.main_door_door_relay_1",
        "event.main_door_ring", "camera.192_168_2_151", "sensor.kinti_homerseklet")

    private val none: (String) -> Map<String, JSON> = { emptyMap() }

    @Test fun detectsHikvision() {
        val c = DoorbellConfig.detect(hikvision, { id ->
            if (id == "switch.main_door_door_relay_0") mapOf("friendly_name" to json("Bejárati ajtó")) else emptyMap()
        }, { null })!!
        assertEquals("sensor.main_door_call_state", c.signal)
        assertEquals("ringing", c.ringValue)
        assertEquals("button.main_door_answer_call_2", c.answer)
        assertEquals("button.main_door_hangup_call_2", c.hangup)
        assertEquals("switch.main_door_door_relay_0", c.unlock)
        assertEquals("Bejárati ajtó", c.name)
        assertNull(c.camera) // the add-on has no camera of its own: picked in the settings
    }

    @Test fun hikvisionWithIndoorStationAnswersAndReleasesOnIt() {
        // Sorted like HA's entity list: the indoor station's call state comes first.
        val ids = (hikvision + listOf("button.indoor_reject_call", "button.indoor_answer_call", "button.indoor_hangup_call",
            "button.indoor_broadcast_on", "sensor.indoor_call_state", "switch.indoor_door_1_relay")).sorted()
        val c = DoorbellConfig.detect(ids, none, { null })!!
        assertEquals("sensor.main_door_call_state", c.signal)
        assertEquals("switch.main_door_door_relay_0", c.unlock)
        assertEquals("button.indoor_answer_call", c.answer)
        assertEquals("button.indoor_hangup_call", c.hangup)
        assertEquals(true, c.hangUpOnAnswer)
        assertEquals(c, DoorbellConfig.fromPayload(c.payload))
    }

    @Test fun savedSetupWithoutTheNewFieldStillLoads() {
        val c = DoorbellConfig.fromPayload(parseJson("""{"name":"Kapu","signal":"sensor.main_door_call_state","answer":"button.a"}"""))!!
        assertNull(c.hangUpOnAnswer)
        assertEquals("button.a", c.answer)
    }

    @Test fun redetectKeepsTheUsersPicks() {
        val saved = DoorbellConfig("Kapu", "sensor.main_door_call_state", camera = "camera.kapu",
            answer = "button.main_door_answer_call_2", go2rtcStream = "kapu")
        val detected = DoorbellConfig("Bejárati ajtó", "sensor.main_door_call_state", answer = "button.indoor_reject_call")
        val n = saved.redetected(detected)
        assertEquals("button.indoor_reject_call", n.answer)
        assertEquals("camera.kapu", n.camera)
        assertEquals("kapu", n.go2rtcStream)
        assertEquals("Kapu", n.name)
    }

    @Test fun detectsADoorbellEventWithItsDevice() {
        val ids = listOf("event.front_doorbell", "camera.front", "lock.front", "camera.garden", "event.other")
        val devices = mapOf("event.front_doorbell" to "d1", "camera.front" to "d1", "lock.front" to "d1", "camera.garden" to "d2")
        val c = DoorbellConfig.detect(ids, { id ->
            if (id == "event.front_doorbell") mapOf("device_class" to json("doorbell"), "friendly_name" to json("Front door")) else emptyMap()
        }, { devices[it] })!!
        assertEquals("event.front_doorbell", c.signal)
        assertEquals("Front door", c.name)
        assertEquals("camera.front", c.camera)
        assertEquals("lock.front", c.unlock)
        assertEquals(DoorbellConfig.SignalKind.Event, c.signalKind)
        assertFalse(c.hasEndSignal)
        assertEquals("lock" to "unlock", c.unlockService)
    }

    @Test fun nothingToDetect() {
        assertNull(DoorbellConfig.detect(listOf("sensor.a", "event.b"), none, { null }))
    }

    @Test fun ringsAndEnds() {
        val sensor = DoorbellConfig("Kapu", "sensor.main_door_call_state", ringValue = "ringing")
        assertTrue(sensor.isRing("ringing", "idle"))
        assertFalse(sensor.isRing("ringing", "ringing"))
        assertFalse(sensor.isRing("idle", "ringing"))
        assertTrue(sensor.isOver("dismissed"))
        assertFalse(sensor.isOver("ringing"))
        assertFalse(sensor.isOver("unavailable")) // a dropout isn't the end of the ring

        val event = DoorbellConfig("Kapu", "event.front_doorbell")
        assertTrue(event.isRing("2027-01-01T10:00:01+00:00", "2026-12-31T15:16:46+00:00"))
        assertFalse(event.isRing("2027-01-01T10:00:01+00:00", "unavailable")) // back after a reconnect
        assertFalse(event.isRing("unavailable", "2027-01-01T10:00:01+00:00"))
        assertFalse(event.isRing("2027-01-01T10:00:01+00:00", null))

        val binary = DoorbellConfig("Kapu", "binary_sensor.bell")
        assertTrue(binary.isRing("on", "off"))
        assertTrue(binary.isOver("off"))
        assertTrue(binary.hasEndSignal)
    }

    @Test fun unlockServices() {
        fun service(id: String) = DoorbellConfig("", "event.x", unlock = id).unlockService?.let { "${it.first}.${it.second}" }
        assertEquals("homeassistant.turn_on", service("switch.main_door_door_relay_0"))
        assertEquals("button.press", service("button.open"))
        assertEquals("input_button.press", service("input_button.open"))
        assertEquals("script.turn_on", service("script.open_gate"))
        assertEquals("lock.unlock", service("lock.front"))
        assertNull(DoorbellConfig("", "event.x").unlockService)
    }

    @Test fun payloadRoundTrip() {
        val c = DoorbellConfig("Bejárat", "sensor.main_door_call_state", ringValue = "ringing", camera = "camera.kapu",
            unlock = "switch.main_door_door_relay_0", answer = "button.a", hangup = "button.h", go2rtcStream = "kapu")
        assertEquals(c, DoorbellConfig.fromPayload(c.payload))
        // The iOS keys (both apps read each other's pushes and automations).
        assertEquals(setOf("name", "signal", "ring_value", "camera", "unlock", "answer", "hangup", "go2rtc_stream"), c.payload.keys)
    }

    @Test fun pushPayload() {
        val data = """{"homatic_call":{"id":"1767261346","name":"Bejárat","signal":"event.front_doorbell","camera":"camera.front"},"ttl":0}"""
        val (c, id) = DoorbellPush.call(mapOf("message" to "Csengetnek", "title" to "Bejárat", "data" to data))!!
        assertEquals("1767261346", id)
        assertEquals("Bejárat", c.name)
        assertEquals("camera.front", c.camera)
        // HA renders the id template to a number.
        assertEquals("1767261346", DoorbellPush.call(mapOf("message" to "x", "data" to """{"homatic_call":{"id":1767261346,"signal":"event.x"}}"""))!!.second)
        assertNull(DoorbellPush.call(mapOf("message" to "x", "data" to """{"actions":[]}""")))
        assertNull(DoorbellPush.call(mapOf("message" to "x")))
        // No usable setup: not a call (the normal notification shows).
        assertNull(DoorbellPush.call(mapOf("message" to "x", "data" to """{"homatic_call":{"name":"x"}}""")))
    }

    @Test fun automationRingsTheDevices() {
        val c = DoorbellConfig("Bejárat", "sensor.main_door_call_state", ringValue = "ringing", camera = "camera.kapu")
        val a = DoorbellAutomation.build(c, listOf("mobile_app_lilla_iphone_homatic", "mobile_app_istvan_iphone_homatic"), message = "Csengetnek")
        assertEquals("homatic_doorbell_sensor_main_door_call_state", a["id"].string)
        assertEquals("Homatic – Bejárat", a["alias"].string)
        assertEquals("single", a["mode"].string)
        assertEquals(0, a["conditions"].array?.size)
        assertEquals("state", a["triggers"][0]["trigger"].string)
        assertEquals("sensor.main_door_call_state", a["triggers"][0]["entity_id"].string)
        assertEquals("ringing", a["triggers"][0]["to"].string)
        assertEquals(listOf("mobile_app_istvan_iphone_homatic", "mobile_app_lilla_iphone_homatic"), DoorbellAutomation.services(a))
        val action = a["actions"][0]
        assertEquals("true", action["continue_on_error"].toString())
        val call = action["data"]["data"]["homatic_call"]
        assertEquals(DoorbellAutomation.ID_TEMPLATE, call["id"].string)
        assertEquals("camera.kapu", call["camera"].string)
        assertEquals(0, action["data"]["data"]["ttl"].int)
        assertEquals("Bejárat", action["data"]["title"].string)
        assertEquals("Csengetnek", action["data"]["message"].string)
    }

    @Test fun binaryAutomationRingsOnOn() {
        val a = DoorbellAutomation.build(DoorbellConfig("Kapu", "binary_sensor.bell"), listOf("x"))
        assertEquals("on", a["triggers"][0]["to"].string)
    }

    @Test fun eventAutomationSkipsReconnects() {
        val a = DoorbellAutomation.build(DoorbellConfig("Kapu", "event.front_doorbell"), listOf("x"))
        assertEquals(2, a["triggers"][0]["not_from"].array?.size)
        assertEquals(2, a["triggers"][0]["not_to"].array?.size)
        assertNull(a["triggers"][0]["to"])
    }

    @Test fun automationIDsAreSlugs() {
        assertEquals("homatic_doorbell_event_kapu_csengo", DoorbellAutomation.id(DoorbellConfig("", "event.kapu-csengo")))
    }

    @Test fun ringIDMatchesTheAutomation() {
        // `{{ as_timestamp(trigger.to_state.last_changed) | int }}`: whole seconds.
        assertEquals("1767261346", DoorbellAutomation.ringID(Instant.ofEpochMilli(1_767_261_346_515)))
    }

    @Test fun testRingsAreMarked() {
        val c = DoorbellConfig("Kapu", "sensor.x")
        assertTrue(DoorbellCall("test-${java.util.UUID.randomUUID()}", c, viaNotification = false).isTest)
        assertFalse(DoorbellCall("1767261346", c, viaNotification = false).isTest)
    }

    @Test fun iceServers() {
        val s = DoorbellIceServer.parse(parseJson("""[{"urls":"stun:a:3478"},{"urls":["turn:b","turns:b"],"username":"u","credential":"p"},{"urls":[]}]"""))
        assertEquals(listOf(DoorbellIceServer(listOf("stun:a:3478")), DoorbellIceServer(listOf("turn:b", "turns:b"), "u", "p")), s)
    }

    @Test fun go2rtcIngressURL() {
        val u = Go2RTCSignaling.ingressURL("https://x.ui.nabu.casa".toHttpUrl(), "/api/hassio_ingress/abc123/", "kapu")
        assertEquals("https://x.ui.nabu.casa/api/hassio_ingress/abc123/api/ws?src=kapu", u.toString())
        assertNotNull(u)
    }

    @Test fun webRTCCameraProxyURL() {
        val u = Go2RTCSignaling.proxyURL("https://x.ui.nabu.casa/".toHttpUrl(), "kapu", "/api/webrtc/ws?url=kapu&authSig=abc.def")
        assertEquals("https://x.ui.nabu.casa/api/webrtc/ws?url=kapu&authSig=abc.def", u.toString())
        assertEquals(null, Go2RTCSignaling.proxyURL("https://x.ui.nabu.casa".toHttpUrl(), "kapu", "/api/webrtc/ws?url=kapu"))
    }
}

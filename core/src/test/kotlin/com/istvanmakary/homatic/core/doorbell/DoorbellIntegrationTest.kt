package com.istvanmakary.homatic.core.doorbell

import com.istvanmakary.homatic.core.HAError
import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The Homatic integration's doorbells and devices (iOS `DoorbellTests`, integration part). */
class DoorbellIntegrationTest {
    private val integrationResult = parseJson("""
        {"doorbells": [{"id": "01SUB", "name": "Bejárati ajtó", "signal": "sensor.main_door_call_state", "ring_value": "ringing",
                        "camera": "camera.192_168_2_151", "unlock": "switch.main_door_door_relay_0",
                        "answer": "button.indoor_answer_call", "hangup": "button.indoor_hangup_call", "hangup_on_answer": true,
                        "go2rtc_stream": "kapu", "timeout": 60}],
         "device": {"id": "01DEV", "name": "Lilla’s iPhone Homatic", "service": "mobile_app_lillas_iphone_homatic", "ring": true}}
    """)

    private class MemoryStorage : DoorbellIntegration.Storage {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String?) { if (value != null) map[key] = value else map.remove(key) }
    }

    @Test fun integrationDoorbellsParse() {
        val r = DoorbellRemote.fromResult(integrationResult)!!
        val c = r.doorbells.first()
        assertEquals("01SUB", c.id)
        assertEquals("kapu", c.go2rtcStream)
        assertEquals(true, c.hangUpOnAnswer)
        assertEquals(60, c.timeout)
        assertEquals(DoorbellRemote.Device("01DEV", "Lilla’s iPhone Homatic", "mobile_app_lillas_iphone_homatic", true), r.device)
        assertNull(DoorbellRemote.fromResult(parseJson("""{"doorbells": [], "device": null}"""))!!.device)
        assertNull(DoorbellRemote.fromResult(JsonNull))
        // Kept for the next launch in the result's own shape, the doorbell's id with it.
        assertEquals(r, DoorbellRemote.fromResult(parseJson(r.toJson().toString())))
    }

    @Test fun timeoutTravelsInThePush() {
        val c = DoorbellConfig("Kapu", "event.front_doorbell", timeout = 90)
        assertEquals(90, DoorbellConfig.fromPayload(c.payload)?.timeout)
        // A push's "id" is the ring's, not the doorbell's.
        val p = JsonObject(c.payload + ("id" to json("1767261346")))
        assertNull(DoorbellConfig.fromPayload(p)?.id)
        val (config, ring) = DoorbellPush.call(mapOf("data" to JsonObject(mapOf("homatic_call" to p)).toString()))!!
        assertEquals(90, config.timeout)
        assertEquals("1767261346", ring)
    }

    @Test fun fetchTellsIntegrationFromNone() = runTest {
        var sent: JSON? = null
        val ok = DoorbellIntegration.fetch({ m -> sent = m; integrationResult }, webhookID = "hook")
        assertEquals("homatic/doorbells", sent["type"].string)
        assertEquals("hook", sent["webhook_id"].string)
        assertTrue(ok is DoorbellIntegration.Fetched.Integration)
        assertEquals(1, (ok as DoorbellIntegration.Fetched.Integration).remote.doorbells.size)
        DoorbellIntegration.fetch({ m -> sent = m; integrationResult }, webhookID = null)
        assertNull(sent["webhook_id"])
        assertEquals(DoorbellIntegration.Fetched.None, DoorbellIntegration.fetch({ throw HAError.UnknownCommand("Unknown command.") }, null))
        // Anything else (a reconnect, not loaded yet) keeps what was known.
        assertEquals(DoorbellIntegration.Fetched.Failed, DoorbellIntegration.fetch({ throw HAError.Server("not_loaded") }, null))
        assertEquals(DoorbellIntegration.Fetched.Failed, DoorbellIntegration.fetch({ throw HAError.Timeout() }, null))
    }

    @Test fun integrationBeatsTheLocalSetup() = runTest {
        val server = "unit-test-doorbell"
        val storage = MemoryStorage()
        val local = { s: String -> if (s == server) DoorbellConfig("Helyi", "event.local") else null }
        val i = DoorbellIntegration(storage, local)
        assertEquals(listOf("event.local"), i.configs(server).map { it.signal })
        i.set(DoorbellRemote(listOf(DoorbellConfig("HA", "sensor.main_door_call_state"))), server)
        assertEquals(listOf("HA"), i.configs(server).map { it.name })
        // Kept for the next launch.
        assertEquals(listOf("HA"), DoorbellIntegration(storage, local).configs(server).map { it.name })
        // A failed refresh keeps it, unknown_command drops it.
        i.refresh(server, { throw HAError.Timeout() }, null)
        assertEquals(listOf("HA"), i.configs(server).map { it.name })
        i.refresh(server, { throw HAError.UnknownCommand("Unknown command.") }, null)
        assertEquals(listOf("event.local"), i.configs(server).map { it.signal })
        assertTrue(storage.map.isEmpty())
    }

    @Test fun ringSwitchUpdatesTheOwnDevice() = runTest {
        val i = DoorbellIntegration(MemoryStorage()) { null }
        i.set(DoorbellRemote.fromResult(integrationResult), "s")
        var sent: JSON? = null
        i.setRing("s", "01DEV", false) { m -> sent = m; JsonNull }
        assertEquals("homatic/doorbell/ring", sent["type"].string)
        assertEquals("01DEV", sent["device"].string)
        assertEquals(false, i.remote("s")!!.device!!.ring)
    }

    @Test fun homaticDevicesParse() {
        val list = HomaticDevice.list(parseJson("""{"devices": [
            {"id": "a", "name": "Isti’s iPhone Homatic", "service": "mobile_app_istis_iphone_homatic", "user": "Isti", "ring": true, "problems": []},
            {"id": "b", "name": "Lilla’s iPhone Homatic", "service": "s", "ring": false, "problems": ["no_voip", "old_app"]}
        ]}"""))
        assertEquals(listOf("Isti’s iPhone", "Lilla’s iPhone"), list.map { it.name })
        assertTrue(list[0].ring && list[0].user == "Isti")
        assertNotNull(list[1])
        assertEquals(listOf("no_voip", "old_app"), list[1].problems)
    }
}

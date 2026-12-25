package com.istvanmakary.homatic.core.push

import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.string
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The FCM data message the relay sends (`auth-page/worker.js` `fcmMessage`) → what the notification shows and sends back. */
class PushContentTest {
    private fun push(data: String, title: String? = "Kapu") =
        PushContent.from(buildMap { put("message", "Nyitva"); title?.let { put("title", it) }; put("data", data) })!!

    @Test fun needsAMessage() {
        assertNull(PushContent.from(mapOf("title" to "x")))
        val p = PushContent.from(mapOf("message" to "m", "data" to "not json"))!!
        assertEquals(emptyMap<String, Any>(), p.data)
        assertNull(p.title)
    }

    @Test fun actionsLikeTheCompanionApp() {
        val p = push("""{"actions":[{"action":"OPEN","title":"Nyit","authenticationRequired":true},
            {"action":"REPLY","title":"Válasz","behavior":"textInput"},{"title":"no id"},
            {"action":"GO","title":"Kamera","uri":"homatic://entity/camera.driveway","destructive":true}]}""")
        assertEquals(listOf("OPEN", "REPLY", "GO"), p.actions.map { it.id })
        assertTrue(p.actions[0].authenticationRequired)
        assertTrue(p.actions[1].textInput)
        assertTrue(p.actions[2].destructive)
        assertEquals("homatic://entity/camera.driveway", p.uri("GO"))
        assertNull(p.uri("OPEN"))
    }

    @Test fun image() {
        assertEquals(PushContent.Image.Ha("api/camera_proxy/camera.x"), push("""{"image":"/api/camera_proxy/camera.x"}""").image)
        assertEquals(PushContent.Image.Ha("media/local/a.jpg"), push("""{"attachment":{"url":"/media/local/a.jpg"}}""").image)
        assertEquals(PushContent.Image.External("https://example.com/a.jpg"), push("""{"image":"https://example.com/a.jpg"}""").image)
        assertNull(push("""{"image":"http://example.com/a.jpg"}""").image) // no cleartext
        assertNull(push("""{"image":"file:///etc/passwd"}""").image)
        assertEquals(PushContent.Image.Ha("api/camera_proxy/camera.driveway"), push("""{"entity_id":"camera.driveway"}""").image)
        assertNull(push("""{"entity_id":"light.x"}""").image)
    }

    @Test fun tapLink() {
        assertEquals("homatic://entity/lock.kapu", push("""{"url":"homatic://entity/lock.kapu"}""").link)
        // The Companion app's dashboard paths aren't Homatic links: the entity wins, else nothing.
        assertEquals("homatic://entity/lock.kapu", push("""{"url":"/lovelace/security","entity_id":"lock.kapu"}""").link)
        assertNull(push("""{"url":"/lovelace/security"}""").link)
    }

    @Test fun actionEventCarriesActionDataReplyAndTag() {
        val p = push("""{"tag":"gate","action_data":{"entity_id":"lock.kapu"}}""")
        val e = p.actionEvent("REPLY", "ok")
        assertEquals("fire_event", e["type"].string)
        assertEquals("mobile_app_notification_action", e["data"]["event_type"].string)
        val d = e["data"]["event_data"]
        assertEquals("REPLY", d["action"].string)
        assertEquals("ok", d["reply_text"].string)
        assertEquals("gate", d["tag"].string)
        assertEquals("lock.kapu", d["entity_id"].string)
        assertEquals("gate", p.tag)
    }

    @Test fun roundTripThroughIntentData() {
        val p = push("""{"tag":"t","actions":[{"action":"A","title":"B"}]}""")
        val back = PushContent.from(p.toFcmData())!!
        assertEquals(p.message, back.message)
        assertEquals(p.title, back.title)
        assertEquals(p.data, back.data)
    }

    @Test fun registrationData() {
        assertEquals("fcm:abc", PushContent.token("abc"))
        assertEquals(mapOf("push_url" to "https://auth.homatic.app/push", "push_token" to "fcm:abc"), PushContent.appData("fcm:abc"))
        assertEquals(emptyMap<String, String>(), PushContent.appData(null))
    }
}

package com.istvanmakary.homatic.core.cards

import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.support.entity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PictureCardsLogicTest {
    @Test fun aspectRatios() {
        assertEquals(16.0 / 9, PictureCardsLogic.ratio(jsonOf()), 1e-9)
        assertEquals(1.0, PictureCardsLogic.ratio(jsonOf("aspect_ratio" to "1:1")), 1e-9)
        assertEquals(16.0 / 9, PictureCardsLogic.ratio(jsonOf("aspect_ratio" to "16x9")), 1e-9)
        assertEquals(2.0, PictureCardsLogic.ratio(jsonOf("aspect_ratio" to "50%")), 1e-9)
        assertEquals(16.0 / 9, PictureCardsLogic.ratio(jsonOf("aspect_ratio" to "weird")), 1e-9)
    }

    @Test fun percentDefaultsToCentre() {
        assertEquals(0.25, PictureCardsLogic.percent(json("25%"), 50.0), 1e-9)
        assertEquals(0.5, PictureCardsLogic.percent(null, 50.0), 1e-9)
        assertEquals(0.5, PictureCardsLogic.percent(json("12px"), 50.0), 1e-9)
    }

    @Test fun imageLengthIsPercentOfCardOrPx() {
        assertEquals(300.0, PictureCardsLogic.length(json("100%"), 300.0)!!, 1e-9)
        assertEquals(75.0, PictureCardsLogic.length(json("25 %"), 300.0)!!, 1e-9)
        assertEquals(40.0, PictureCardsLogic.length(json("40px"), 300.0)!!, 1e-9)
        assertEquals(40.0, PictureCardsLogic.length(json(40), 300.0)!!, 1e-9)
        assertNull(PictureCardsLogic.length(null, 300.0))
        assertNull(PictureCardsLogic.length(json("auto"), 300.0))
    }

    @Test fun imageOpacity() {
        assertEquals(0.6f, PictureCardsLogic.opacity(json("0.6")), 1e-6f)
        assertEquals(0.3f, PictureCardsLogic.opacity(json(0.3)), 1e-6f)
        assertEquals(1f, PictureCardsLogic.opacity(null), 1e-6f)
    }

    @Test fun pictureSourcePrefersEntityPicture() {
        val e = entity("image.x", "idle", mapOf("entity_picture" to "/api/image/1"))
        assertEquals("/api/image/1", PictureCardsLogic.pictureSource(jsonOf("image" to "/local/a.jpg"), e))
        assertEquals("/local/a.jpg", PictureCardsLogic.pictureSource(jsonOf("image" to "/local/a.jpg"), null))
        assertEquals("/media/b.jpg", PictureCardsLogic.pictureSource(jsonOf("image" to jsonOf("media_content_id" to "/media/b.jpg")), null))
    }

    @Test fun flattensHoldingConditionalElements() {
        val on = entity("light.a", "on")
        val els = json(listOf(
            jsonOf("type" to "icon"),
            jsonOf("type" to "conditional", "conditions" to listOf(jsonOf("entity" to "light.a", "state" to "on")),
                "elements" to listOf(jsonOf("type" to "state-icon", "entity" to "light.a"))),
            jsonOf("type" to "conditional", "conditions" to listOf(jsonOf("entity" to "light.a", "state" to "off")),
                "elements" to listOf(jsonOf("type" to "state-label"))),
        ))
        val flat = PictureCardsLogic.flatten(els, 390.0) { on }
        assertEquals(listOf("icon", "state-icon"), flat.map { ((it as JsonObject)["type"] as JsonPrimitive).content })
        assertEquals(listOf("light.a"), PictureCardsLogic.conditionalEntities(els))
    }
}

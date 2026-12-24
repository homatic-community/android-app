package com.istvanmakary.homatic.core.format

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class DeepLinkTest {
    @Test fun roundTrip() {
        val url = DeepLink.entity("light.nappali_lampa")!!
        assertEquals("homatic://entity/light.nappali_lampa", url)
        assertEquals("light.nappali_lampa", DeepLink.entityID(url))
    }

    @ParameterizedTest
    @ValueSource(strings = [
        "https://entity/light.x", "homatic://other/light.x", "homatic://entity/nodot",
        "homatic://entity/a.b.c", "homatic://entity/light.x%3Bdrop",
    ])
    fun rejects(s: String) {
        assertNull(DeepLink.entityID(s))
    }
}

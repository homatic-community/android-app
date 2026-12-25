package com.istvanmakary.homatic.core.exposure

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ShortcutVariantsTest {
    @Test fun variantsPerDomain() {
        assertEquals(listOf("toggle", "on", "off"), ShortcutVariants.of("light"))
        assertEquals(listOf("toggle", "on", "off"), ShortcutVariants.of("lock"))
        assertEquals(listOf("toggle"), ShortcutVariants.of("scene"))
        assertEquals(emptyList<String>(), ShortcutVariants.of("sensor"))
    }

    @Test fun idsRoundTrip() {
        assertEquals("entity:light.x", ShortcutVariants.shortcutID("light.x", "toggle"))
        assertEquals("entity:light.x:off", ShortcutVariants.shortcutID("light.x", "off"))
        assertEquals("light.x" to "toggle", ShortcutVariants.parse("entity:light.x"))
        assertEquals("lock.door" to "on", ShortcutVariants.parse("entity:lock.door:on"))
        assertNull(ShortcutVariants.parse("other:light.x"))
        assertNull(ShortcutVariants.parse("entity:light.x:bogus"))
    }
}

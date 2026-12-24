package com.istvanmakary.homatic.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File
import java.util.TimeZone

class HomaticTest {
    @Test fun pinnedEnvironment() {
        assertEquals("Europe/Budapest", TimeZone.getDefault().id)
        assertEquals("2026-12-01T09:41:00Z", System.getenv("HA_NOW"))
        assert(File(System.getProperty("homatic.fixtures"), "demo.json").exists())
    }
}

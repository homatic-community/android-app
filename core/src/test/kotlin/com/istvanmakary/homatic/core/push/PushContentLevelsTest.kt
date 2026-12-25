package com.istvanmakary.homatic.core.push

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** subtitle / group / interruption-level / ttl: the keys the relay's APNs path maps (`apnsRequest`), read for FCM too. */
class PushContentLevelsTest {
    private fun push(data: String) = PushContent.from(mapOf("message" to "m", "data" to data))!!

    @Test fun mapsTheOptionalFields() {
        val p = push("""{"subtitle":"Ajtó","group":"house","ttl":120,"push":{"interruption-level":"time-sensitive"}}""")
        assertEquals("Ajtó", p.subtitle)
        assertEquals("house", p.group)
        assertEquals(120, p.ttlSeconds)
        assertEquals(PushContent.Interruption.TimeSensitive, p.interruption)
    }

    @Test fun levels() {
        fun level(s: String) = push("""{"push":{"interruption-level":"$s"}}""").interruption
        assertEquals(PushContent.Interruption.Passive, level("passive"))
        assertEquals(PushContent.Interruption.Active, level("active"))
        // critical needs an entitlement iOS doesn't have either: treated as none
        assertNull(level("critical"))
        assertNull(push("{}").interruption)
    }

    @Test fun absentOrInvalidValuesAreNone() {
        val p = push("""{"subtitle":"","group":"","ttl":0}""")
        assertNull(p.subtitle); assertNull(p.group); assertNull(p.ttlSeconds)
        assertNull(push("""{"ttl":-5}""").ttlSeconds)
        assertEquals(2_419_200, push("""{"ttl":99999999}""").ttlSeconds)
    }
}

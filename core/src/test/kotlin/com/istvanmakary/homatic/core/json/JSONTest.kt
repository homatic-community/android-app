package com.istvanmakary.homatic.core.json

import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.displayString
import com.istvanmakary.homatic.core.double
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.int
import com.istvanmakary.homatic.core.isNull
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.core.swiftDouble
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Port of `JSONTests.swift`: the helpers mirror the iOS `JSON` enum. */
class JSONTest {
    @Test fun decodesEveryKind() {
        val j = parseJson("""{"a":null,"b":true,"c":1.5,"d":"x","e":[1,"2"],"f":{"g":3}}""")
        assertEquals(JsonNull, j["a"])
        assertEquals(true, j["b"].bool)
        assertEquals(1.5, j["c"].double)
        assertEquals("x", j["d"].string)
        assertEquals(2, j["e"].array?.size)
        assertEquals(1.0, j["e"][0].double)
        assertEquals("2", j["e"][1].string)
        assertEquals(3, j["f"]["g"].int)
    }

    @Test fun roundTripsAndWritesIntegersWithoutFraction() {
        val j = jsonOf("n" to 3, "f" to 2.5, "s" to "x", "l" to listOf(true, null))
        assertEquals(j, parseJson(j.toString()))
        assertEquals("42", json(42).toString())
        assertEquals("42", json(42.0).toString())
        assertEquals("2.5", json(2.5).toString())
    }

    @Test fun subscriptsAreSafe() {
        val j = jsonOf("list" to listOf(1, 2))
        assertNull(j["missing"])
        assertEquals(2, j["list"][1].int)
        assertNull(j["list"][5])
        assertNull(JsonPrimitive("x")["k"])
        assertNull(JsonPrimitive("x")[0])
        assertNull((null as JsonObject?)["k"])
    }

    @Test fun scalarAccessors() {
        assertEquals("3", json(3).string)
        assertEquals("3.25", json(3.25).string)
        assertEquals("false", JsonPrimitive(false).string)
        assertNull(JsonNull.string)
        assertEquals(21.5, JsonPrimitive("21.5").double)
        assertNull(JsonPrimitive("abc").double)
        assertNull(JsonPrimitive(true).double)
        assertEquals(7, json(7.9).int)
        assertEquals(true, JsonPrimitive("true").bool)
        assertEquals(false, JsonPrimitive("false").bool)
        assertNull(JsonPrimitive("yes").bool)
        assertTrue(JsonNull.isNull)
        assertEquals(emptyMap<String, Any>(), JsonObject(emptyMap()).obj)
        assertNull(json(1).array)
    }

    @Test fun displayString() {
        assertEquals("–", JsonNull.displayString)
        assertEquals("a, 1", JsonArray(listOf(JsonPrimitive("a"), json(1))).displayString)
        assertEquals("{…}", jsonOf("k" to 1).displayString)
        assertEquals("true", JsonPrimitive(true).displayString)
    }

    @Test fun swiftDoubleParsesLikeSwift() {
        assertEquals(12.5, swiftDouble("12.5"))
        assertEquals(1000.0, swiftDouble("1e3"))
        assertNull(swiftDouble("12 kWh"))
        assertNull(swiftDouble(" 5"))
        assertNull(swiftDouble("1d"))
        assertNull(swiftDouble(""))
        assertEquals(Double.POSITIVE_INFINITY, swiftDouble("inf"))
        assertTrue(swiftDouble("nan")!!.isNaN())
        assertEquals(16.0, swiftDouble("0x10"))
        assertEquals(1.5, swiftDouble("0x1.8"))
        assertEquals(16.0, swiftDouble("0x1p4"))
    }
}

package com.istvanmakary.homatic.plugins

import com.istvanmakary.homatic.core.JSON
import com.istvanmakary.homatic.core.array
import com.istvanmakary.homatic.core.bool
import com.istvanmakary.homatic.core.get
import com.istvanmakary.homatic.core.json
import com.istvanmakary.homatic.core.jsonOf
import com.istvanmakary.homatic.core.obj
import com.istvanmakary.homatic.core.parseJson
import com.istvanmakary.homatic.core.string
import com.istvanmakary.homatic.plugins.host.PluginHost
import com.istvanmakary.homatic.plugins.registry.PluginSignature
import com.istvanmakary.homatic.plugins.render.PluginConfigPath
import com.istvanmakary.homatic.plugins.render.PluginTree
import com.istvanmakary.homatic.plugins.render.PrimitiveSchema
import com.istvanmakary.homatic.plugins.render.maxChartPoints
import com.istvanmakary.homatic.plugins.render.maxImageBytes
import com.istvanmakary.homatic.plugins.render.maxPathBytes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.io.File

/** The node tree, the primitive schema and the config-path grammar (iOS `PluginTreeTests`). */
class PluginTreeTest {
    @BeforeEach fun setUp() = preparePluginTest()

    private fun create(id: Int, type: String, props: Map<String, Any?> = emptyMap()): JSON =
        jsonOf("op" to "create", "id" to id, "type" to type, "props" to props)
    private fun append(parent: Int, child: Int): JSON = jsonOf("op" to "append", "parent" to parent, "child" to child)
    private fun text(id: Int, v: String): JSON = create(id, "#text", mapOf("value" to v))

    @Test fun appliesAValidBatch() {
        val t = PluginTree()
        t.apply(listOf(jsonOf("op" to "root"), text(1, "Hello"), create(2, "Text", mapOf("style" to "title")), append(2, 1),
            create(3, "Icon", mapOf("name" to "mdi:x")), create(4, "VStack", mapOf("spacing" to 8)), append(4, 2), append(4, 3), append(0, 4)))
        assertEquals(listOf(4), t.root)
        assertEquals(listOf(2, 3), t.node(4)?.children)
        assertEquals("Hello", t.node(1)?.text)
        t.apply(listOf(jsonOf("op" to "update", "id" to 2, "props" to mapOf("color" to "accent"))))
        assertEquals("accent", t.node(2)?.props?.get("color").string)
        t.apply(listOf(jsonOf("op" to "text", "id" to 1, "value" to "Bye")))
        assertEquals("Bye", t.node(1)?.text)
        t.apply(listOf(jsonOf("op" to "remove", "parent" to 4, "child" to 2)))
        assertEquals(listOf(3), t.node(4)?.children)
        assertTrue(t.node(1) == null && t.node(2) == null) // subtree dropped
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidBatches")
    fun rejectsInvalidOps(name: String, ops: List<JSON>) {
        val t = PluginTree()
        t.apply(listOf(jsonOf("op" to "root"), create(50, "Spacer"), append(0, 50)))
        val before = t.snapshot()
        assertThrows<PluginTree.Failure>(name) { t.apply(ops) }
        assertTrue(jsonEquals(before, t.snapshot()), "$name: an invalid batch changes nothing")
    }

    @Test fun limits() {
        val t = PluginTree()
        val many = (1..501).map { create(it, "Spacer") }
        assertThrows<PluginTree.Failure> { t.apply(many) }
        val big = "x".repeat(3000)
        assertThrows<PluginTree.Failure> { t.apply(listOf(create(1, "Button", mapOf("accessibilityLabel" to big)))) }
    }

    @Test fun untrustedTextIsSanitized() {
        val t = PluginTree()
        t.apply(listOf(text(1, "a‮b\u0007c\nd" + "z".repeat(2000)), create(2, "Text"), append(2, 1), append(0, 2)))
        val s = t.node(1)!!.text
        assertTrue(s.startsWith("abc\nd"))
        assertEquals(1000, com.istvanmakary.homatic.plugins.render.PluginText.count(s))
    }

    @Test fun snapshotRoundTrips() {
        val t = PluginTree()
        t.apply(listOf(text(1, "Hi"), create(2, "Text"), append(2, 1), create(3, "HStack", mapOf("spacing" to 4)), append(3, 2), append(0, 3)))
        val u = PluginTree()
        u.restore(t.snapshot())
        assertTrue(jsonEquals(t.snapshot(), u.snapshot()))
        assertEquals(listOf(3), u.root)
    }

    @Test fun schemaMatchesTheSDK() {
        val s = PrimitiveSchema.bundled
        assertEquals(1, s.protocolVersion)
        assertEquals(setOf("VStack", "HStack", "Text", "Icon", "Button", "Toggle", "Spacer", "ZStack", "ScrollView", "Pressable", "Swipe", "Pager", "Slider", "Picker",
            "DatePicker", "TextField", "Progress", "Path", "Chart", "Image", "RadarMap", "Modal", "ChildCard"), s.primitives.keys)
        assertEquals(250, s.limits.watchdogMs)
        assertTrue(s.limits.maxChartPoints == 2000 && s.limits.maxPathBytes == 8192 && s.limits.maxImageBytes == 2_097_152)
        assertTrue("accent" in s.colorTokens)
    }

    /** `fixtures/schema-parity.json` holds props run through @homatic/testing's `checkProps`; the app must accept and reject exactly the same. */
    @Test fun schemaParityWithTheSDK() {
        val j = parseJson(File(Fixtures.dir, "schema-parity.json").readText())
        val vectors = j["vectors"].array!!
        assertTrue(vectors.size > 50)
        for (v in vectors) {
            val type = v["type"].string ?: ""
            val props = v["props"].obj.orEmpty()
            val why = PrimitiveSchema.bundled.check(type, props)
            assertEquals(v["ok"].bool == true, why == null, "$type: app says ${why ?: "ok"}, SDK says ${v["why"].string ?: "ok"}")
        }
    }

    @Test fun dataPropsSkipTheSizeLimitAndKeepTheirText() {
        val t = PluginTree()
        val d = "M0 0" + "L1 1".repeat(1500)
        t.apply(listOf(create(1, "Path", mapOf("d" to d)), append(0, 1)))
        assertEquals(d, t.node(1)?.props?.get("d").string) // not cut to maxTextLength
    }

    @Test fun childCardConfigPath() {
        val cfg = jsonOf("type" to "custom:x", "cards" to listOf(mapOf("type" to "tile", "entity" to "light.a"), mapOf("no" to "type")),
            "card" to mapOf("type" to "entities"), "__proto__" to mapOf("type" to "tile"))
        assertEquals("light.a", PluginConfigPath.card(cfg, "cards[0]")["entity"].string)
        assertEquals("entities", PluginConfigPath.card(cfg, "card")["type"].string)
        assertNull(PluginConfigPath.card(cfg, "cards[1]")) // no type: not a card
        assertNull(PluginConfigPath.card(cfg, "cards[5]"))
        assertNull(PluginConfigPath.card(cfg, "__proto__"))
        assertNull(PluginConfigPath.card(cfg, "cards.0"))
    }

    @Test fun runtimeIsThePinnedOne() {
        val lock = parseJson(File(Fixtures.resources.parentFile, "runtime.lock.json").readText())
        val runtime = File(Fixtures.resources, "homatic-runtime.js").readBytes()
        assertEquals(lock["runtimeSha256"].string, PluginSignature.sha256Hex(runtime))
        assertEquals(lock["primitivesSha256"].string, PluginSignature.sha256Hex(File(Fixtures.resources, "primitives.schema.json").readBytes()))
        assertEquals("v${PluginHost.runtimeVersion}", lock["version"].string)
    }

    companion object {
        private fun c(id: Int, type: String, props: Map<String, Any?> = emptyMap()) = jsonOf("op" to "create", "id" to id, "type" to type, "props" to props)

        @JvmStatic fun invalidBatches(): List<Arguments> {
            fun a(name: String, vararg ops: JSON) = Arguments.of(name, ops.toList())
            return listOf(
                a("unknown type", c(1, "WebView")),
                a("unknown prop", c(1, "Text", mapOf("onClick" to mapOf("\$cb" to 1)))),
                a("out of range", c(1, "VStack", mapOf("spacing" to 1000))),
                a("bad enum", c(1, "Text", mapOf("style" to "huge"))),
                a("bad colour", c(1, "Text", mapOf("color" to "#ff00"))),
                a("colour extra elsewhere", c(1, "Text", mapOf("color" to "none"))),
                a("bad data shape", c(1, "Picker", mapOf("options" to listOf(mapOf("value" to "a"))))),
                a("too many chart points", c(1, "Chart", mapOf("series" to (0 until 3).map { mapOf("y" to (0 until 700).map { i -> i }) }))),
                a("path command outside the subset", c(1, "Path", mapOf("d" to "M0 0 S 1 1"))),
                a("config path escape", c(1, "ChildCard", mapOf("configPath" to "../secrets"))),
                a("image outside /local", c(1, "Image", mapOf("path" to "/local/../x"))),
                a("frigate event path escape", c(1, "Image", mapOf("frigateEvent" to "frigate/../../x"))),
                a("radar latitude out of range", c(1, "RadarMap", mapOf("latitude" to 91))),
                a("radar marker without longitude", c(1, "RadarMap", mapOf("markers" to listOf(mapOf("latitude" to 1))))),
                a("children of Slider", c(1, "Slider"), c(2, "Icon"), jsonOf("op" to "append", "parent" to 1, "child" to 2)),
                a("wrong type", c(1, "Toggle", mapOf("value" to "yes"))),
                a("too many pages visible", c(1, "Pager", mapOf("pagesVisible" to 7))),
                a("bad callback", c(1, "Button", mapOf("onPress" to mapOf("\$cb" to "x")))),
                a("text outside Text", c(1, "VStack"), c(2, "#text", mapOf("value" to "x")), jsonOf("op" to "append", "parent" to 1, "child" to 2)),
                a("children of Icon", c(1, "Icon"), c(2, "Icon"), jsonOf("op" to "append", "parent" to 1, "child" to 2)),
                a("unknown parent", c(1, "Icon"), jsonOf("op" to "append", "parent" to 9, "child" to 1)),
                a("duplicate id", c(1, "Icon"), c(1, "Icon")),
                a("cycle", c(1, "VStack"), c(2, "VStack"), jsonOf("op" to "append", "parent" to 1, "child" to 2), jsonOf("op" to "append", "parent" to 2, "child" to 1)),
                a("unknown op", jsonOf("op" to "eval", "code" to "x")),
            )
        }
    }
}

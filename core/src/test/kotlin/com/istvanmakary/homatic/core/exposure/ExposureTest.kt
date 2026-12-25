package com.istvanmakary.homatic.core.exposure

import com.istvanmakary.homatic.core.support.entity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** Port of SiriTests.swift: categories, exposure and the catalog. */
class ExposureCategoryTest {
    @Test fun categoryOfEntity() {
        assertEquals("light", ExposureCategory.of("light.x")?.id)
        assertEquals("switch", ExposureCategory.of("input_boolean.x")?.id)
        assertEquals("sensor", ExposureCategory.of("binary_sensor.x")?.id)
        assertEquals("button", ExposureCategory.of("input_button.x")?.id)
        assertNull(ExposureCategory.of("weather.x"))
        assertEquals(ExposureCategory.all.size, ExposureCategory.all.map { it.id }.toSet().size)
    }
}

class ExposureTest {
    private val lights = ExposureCategory.all.first { it.id == "light" }

    @Test fun nothingByDefault() {
        assertFalse(Exposure().isExposed("light.x"))
        assertFalse(Exposure(allCategories = setOf("light")).isExposed("weather.home"))
    }

    @Test fun allWithExceptions() {
        var x = Exposure().setAll(true, lights)
        assertTrue(x.isExposed("light.a"))
        x = x.set(false, "light.a")
        assertFalse(x.isExposed("light.a"))
        assertTrue(x.isExposed("light.b"))
        x = x.set(true, "light.a")
        assertTrue(x.isExposed("light.a"))
    }

    @Test fun singlePicksWithoutAll() {
        var x = Exposure().set(true, "light.a")
        assertTrue(x.isExposed("light.a"))
        assertFalse(x.isExposed("light.b"))
        x = x.set(false, "light.a")
        assertFalse(x.isExposed("light.a"))
        assertEquals(Exposure(), Exposure().set(true, "weather.x")) // no category: ignored
    }

    @Test fun togglingAllDropsSingleChoicesOfThatCategoryOnly() {
        var x = Exposure(included = setOf("light.a", "switch.s")).setAll(true, lights)
        assertEquals(setOf("switch.s"), x.included)
        x = x.set(false, "light.b").setAll(false, lights)
        assertTrue(x.excluded.isEmpty())
        assertFalse(x.isExposed("light.a"))
        assertTrue(x.isExposed("switch.s"))
    }

    @Test fun codable() {
        val x = Exposure(setOf("light"), setOf("switch.a"), setOf("light.b"))
        assertEquals(x, Exposure.decode(x.encode()))
        assertNull(Exposure.decode("nonsense"))
    }

    @Test fun fileRoundTripAndMissingFile() {
        val f = File.createTempFile("exposure", ".json")
        f.delete()
        assertEquals(Exposure(), Exposure.load(f))
        val x = Exposure(setOf("lock"))
        f.writeText(x.encode())
        assertEquals(x, Exposure.load(f))
        f.delete()
    }
}

class EntityCatalogTest {
    private val items = listOf(
        EntityCatalog.Item("light.nappali_lampa", "Nappali lámpa", "mdi:lightbulb"),
        EntityCatalog.Item("light.nappali_led", "Nappali LED szalag", "mdi:lightbulb"),
        EntityCatalog.Item("light.konyha", "Konyha", "mdi:lightbulb"),
        EntityCatalog.Item("switch.lampa_kert", "Kerti világítás", "mdi:power"),
    )

    @Test fun fold() {
        assertEquals("nappali lampa", EntityCatalog.fold("Nappali Lámpa"))
        assertEquals("nappali lampa", EntityCatalog.fold("nappali_lampa"))
    }

    @Test fun searchAllWordsExactFirst() {
        assertEquals(listOf("light.nappali_lampa"), EntityCatalog.search("nappali lampa", items).map { it.id })
        assertEquals(listOf("light.nappali_lampa", "light.nappali_led"), EntityCatalog.search("NAPPALI", items).map { it.id })
        assertEquals("light.konyha", EntityCatalog.search("konyha", items).first().id)
        // the id counts too
        assertEquals(listOf("switch.lampa_kert"), EntityCatalog.search("kert lampa", items).map { it.id })
        assertTrue(EntityCatalog.search("garázs", items).isEmpty())
        assertEquals(items, EntityCatalog.search("   ", items))
    }

    @Test fun exactBeatsPrefixBeatsContains() {
        val list = listOf(EntityCatalog.Item("light.a", "Az előszoba lámpa", ""), EntityCatalog.Item("light.b", "Lámpa sarok", ""),
            EntityCatalog.Item("light.c", "Lámpa", ""))
        assertEquals(listOf("light.c", "light.b", "light.a"), EntityCatalog.search("lampa", list).map { it.id })
    }

    @Test fun itemFromEntity() {
        val item = EntityCatalog.Item.of(entity("light.x", "on", mapOf("friendly_name" to "X")))
        assertEquals("X", item?.name)
        assertEquals("mdi:lightbulb-off", item?.icon) // resting (off) icon, not the lit one
        assertEquals("mdi:lock", EntityCatalog.Item.of(entity("lock.l", "unlocked"))?.icon)
        assertNull(EntityCatalog.Item.of(entity("weather.home", "sunny")))
        assertEquals("light", item?.domain)
    }

    @Test fun catalogListSortedAndSecondaryLeftOut() {
        val list = EntityCatalog.items(
            listOf(entity("switch.b"), entity("light.a"), entity("weather.w"), entity("sensor.hidden")),
            isSecondary = { it == "sensor.hidden" })
        assertEquals(listOf("light.a", "switch.b"), list.map { it.id })
    }

    @Test fun sensorsFirst() {
        val l = listOf(EntityCatalog.Item("light.a", "", ""), EntityCatalog.Item("sensor.s", "", ""), EntityCatalog.Item("lock.l", "", ""),
            EntityCatalog.Item("binary_sensor.b", "", ""))
        assertEquals(listOf("sensor.s", "binary_sensor.b", "light.a", "lock.l"), EntityCatalog.sensorsFirst(l).map { it.id })
    }

    @Test fun catalogFileWritesOnlyOnChange() {
        val f = File.createTempFile("catalog", ".json")
        f.delete()
        val c = CatalogFile(f)
        assertTrue(c.load().isEmpty())
        assertTrue(c.save(items))
        assertFalse(c.save(items)) // unchanged: no write
        assertEquals(items, CatalogFile(f).load())
        c.clear()
        assertNotNull(c.load())
        assertFalse(f.exists())
    }
}

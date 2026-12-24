package com.istvanmakary.homatic.core.lovelace

import com.istvanmakary.homatic.core.DashboardInfo
import com.istvanmakary.homatic.core.DashboardOrder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DashboardOrderTest {
    private fun d(path: String?, sidebar: Boolean = true) = DashboardInfo(path, path ?: "Áttekintés", null, sidebar)

    @Test fun ids() {
        assertEquals(emptyList<String>(), DashboardOrder.ids(""))
        assertEquals(listOf("a", "b"), DashboardOrder.ids("a\nb"))
    }

    @Test fun emptyKeepsHAOrder() {
        val list = listOf(d(null), d("a"), d("b"))
        assertEquals(list, DashboardOrder.apply(list, ""))
    }

    @Test fun savedFirstThenNewInHAOrder() {
        val list = listOf(d(null), d("a"), d("b"), d("c"))
        val out = DashboardOrder.apply(list, "c\n_default\ngone")
        assertEquals(listOf("c", "_default", "a", "b"), out.map { it.id })
    }

    @Test fun musicHasItsOwnID() {
        val music = DashboardInfo("music-assistant", "Zene", null, kind = DashboardInfo.Kind.music)
        assertEquals("_music", music.id)
        assertEquals(listOf("_music", "a"), DashboardOrder.apply(listOf(d("a"), music), "_music").map { it.id })
    }

    @Test fun tabsAreTheFirstFourSidebarDashboards() {
        val list = listOf(d(null), d("hidden", sidebar = false), d("a"), d("b"), d("c"), d("e"))
        assertEquals(listOf("_default", "a", "b", "c"), DashboardOrder.tabs(list).map { it.id })
        assertEquals(4, DashboardOrder.MAX_TABS)
    }

    @Test fun sidebarSortPutsHiddenLast() {
        val out = DashboardOrder.sort(listOf(d("a"), d("b"), d("c")), order = listOf("c"), hidden = setOf("a"))
        assertEquals(listOf("c", "b", "a"), out.map { it.id })
    }
}

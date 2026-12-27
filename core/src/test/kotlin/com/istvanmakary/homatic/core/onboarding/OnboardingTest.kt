package com.istvanmakary.homatic.core.onboarding

import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.DashboardInfo
import com.istvanmakary.homatic.core.onboarding.OnboardingStep.Dashboards
import com.istvanmakary.homatic.core.onboarding.OnboardingStep.Music
import com.istvanmakary.homatic.core.onboarding.OnboardingStep.Push
import com.istvanmakary.homatic.core.onboarding.OnboardingStep.Server
import com.istvanmakary.homatic.core.onboarding.OnboardingStep.Wifi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** `HANativeTests/OnboardingTests.swift` (the compatibility tests live in `DashboardCompatibilityTest`). */
class OnboardingTest {
    /** Onboarding / tab bar settings: the not-set-up default dashboard counts its generated cards, not "No cards". */
    @Test fun reportsCountTheGeneratedDefaultDashboard() = kotlinx.coroutines.runBlocking {
        val store = com.istvanmakary.homatic.core.support.connectedStore(com.istvanmakary.homatic.core.mock.MockBackend(
            states = mapOf("light.nappali" to com.istvanmakary.homatic.core.support.state("on", mapOf("friendly_name" to "Nappali")))))
        val reports = Onboarding.loadReports(store, nativeTypes = setOf("entities", "energy-distribution"))
        val id = store.dashboards.value.first { it.urlPath == null }.id
        assertTrue((reports[id]?.total ?: 0) > 0)
    }

    @Test fun migrationMarksSignedInUsersDone() = assertEquals(true, Onboarding.migrate(null, signedIn = true))

    @Test fun migrationLeavesNewUsersToOnboard() = assertEquals(false, Onboarding.migrate(null, signedIn = false))

    @Test fun migrationRunsOnce() = assertNull(Onboarding.migrate(false, signedIn = true)) // signed out after onboarding

    @Test fun stepsWithAndWithoutMusic() {
        assertEquals(listOf(Server, Wifi, Push, Dashboards), Onboarding.steps(hasMusic = false))
        assertEquals(listOf(Server, Wifi, Push, Music, Dashboards), Onboarding.steps(hasMusic = true))
        assertEquals(listOf(Server, Push, Music, Dashboards), Onboarding.steps(hasMusic = true, viaVPN = true))
    }

    @Test fun ssidsAreTrimmedAndNotDuplicated() {
        assertEquals(listOf("Otthon"), Onboarding.adding("Otthon", emptyList()))
        assertEquals(listOf("Otthon"), Onboarding.adding(" Otthon ", listOf("Otthon")))
        assertEquals(listOf("Otthon"), Onboarding.adding("  ", listOf("Otthon")))
        assertEquals(listOf("Otthon", "Garázs"), Onboarding.adding("Garázs", listOf("Otthon")))
    }

    @Test fun sequencing() {
        val steps = Onboarding.steps(hasMusic = true)
        assertEquals(OnboardingMove.To(Wifi), Onboarding.next(steps, Server, loaded = true))
        assertEquals(OnboardingMove.Finish, Onboarding.next(steps, Dashboards, loaded = true))
        assertEquals(OnboardingMove.Stay, Onboarding.next(listOf(Server, Push), Wifi, loaded = true))
        // Music isn't known before the store loads: wait on its step.
        assertEquals(OnboardingMove.To(Music), Onboarding.next(Onboarding.steps(hasMusic = false), Push, loaded = false))
        assertEquals(OnboardingMove.To(Dashboards), Onboarding.next(Onboarding.steps(hasMusic = false), Push, loaded = true))
        assertEquals(Dashboards, Onboarding.afterLoad(Music, hasMusic = false))
        assertNull(Onboarding.afterLoad(Music, hasMusic = true))
        assertNull(Onboarding.afterLoad(Push, hasMusic = false))
    }

    @Test fun backNeverEntersTheSignedInServerStep() {
        val steps = Onboarding.steps(hasMusic = true)
        assertNull(Onboarding.back(steps, Server))
        assertNull(Onboarding.back(steps, Wifi))
        assertEquals(Wifi, Onboarding.back(steps, Push))
        assertNull(Onboarding.back(Onboarding.steps(hasMusic = false, viaVPN = true), Push)) // VPN: push is index 1
    }

    @Test fun musicStepStaysWhileLoading() {
        assertTrue(Music in Onboarding.visibleSteps(loaded = false, hasMusic = false, current = Music, viaVPN = false))
        assertTrue(Music !in Onboarding.visibleSteps(loaded = false, hasMusic = false, current = Push, viaVPN = false))
        assertTrue(Music !in Onboarding.visibleSteps(loaded = true, hasMusic = false, current = Music, viaVPN = false))
    }

    @Test fun movingADashboardStoresTheWholeOrder() {
        val d = listOf("a", "b", "c").map { DashboardInfo(urlPath = it, title = it, icon = null) }
        assertEquals("b\nc\na", Onboarding.moved(d, 0, 2))
        assertEquals("c\na\nb", Onboarding.moved(d, 2, 0))
    }

    @Test fun addressValidation() {
        val auth = Credentials.Auth.LongLived("t")
        val both = ServerAddress.validate("192.168.1.10:8123", "x.ui.nabu.casa", auth)
        assertEquals("http://192.168.1.10:8123/", both.localURL.toString())
        assertEquals("https://x.ui.nabu.casa/", both.remoteURL.toString())
        assertThrows(ServerAddress.Invalid::class.java) { ServerAddress.validate("", "http://x.example.com", auth) }
        assertThrows(ServerAddress.Invalid::class.java) { ServerAddress.validate("", "", auth) }
        val vpn = ServerAddress.validate("10.0.0.2:8123", "https://ignored.example.com", auth, vpn = true)
        assertTrue(vpn.viaVPN)
        assertNull(vpn.remoteURL)
        assertThrows(ServerAddress.Invalid::class.java) { ServerAddress.validate("", "", auth, vpn = true) }
    }

    @Test fun vpnWarningOnlyForLocalNames() {
        assertTrue(ServerAddress.vpnWarning("homeassistant.local:8123") != null)
        assertNull(ServerAddress.vpnWarning("http://192.168.1.10:8123"))
        assertNull(ServerAddress.vpnWarning(""))
    }
}

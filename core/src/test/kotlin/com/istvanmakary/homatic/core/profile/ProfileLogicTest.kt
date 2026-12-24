package com.istvanmakary.homatic.core.profile

import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.HARoute
import com.istvanmakary.homatic.core.onboarding.Onboarding
import com.istvanmakary.homatic.core.onboarding.ServerAddress
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

/** Profile rules (iOS `UserAvatar.initials`, `TextSize`, `AppLanguage`, status texts) plus the server page's address editing. */
class ProfileLogicTest {
    @Test fun initialsAreTwoUppercaseLetters() {
        assertEquals("KA", UserInitials.of("Kovács Anna"))
        assertEquals("IM", UserInitials.of("istvan makary"))
        assertEquals("AB", UserInitials.of("Anna Beáta Cecil"))
        assertEquals("D", UserInitials.of("Demo"))
        assertEquals("", UserInitials.of(""))
        assertEquals("AB", UserInitials.of("  Anna   Béla "))
    }

    @Test fun textSizesAreRelativeToTheDefault() {
        assertNull(TextSize.System.scale)
        assertEquals(1f, TextSize.Medium.scale)
        assertTrue(TextSize.XSmall.scale!! < TextSize.Small.scale!!)
        assertTrue(TextSize.Small.scale!! < TextSize.Medium.scale!!)
        assertTrue(TextSize.Medium.scale!! < TextSize.Large.scale!!)
        assertTrue(TextSize.Large.scale!! < TextSize.XLarge.scale!!)
    }

    @Test fun textSizeParsingFallsBackToSystem() {
        assertEquals(TextSize.Large, TextSize.parse("large"))
        assertEquals(TextSize.System, TextSize.parse(""))
        assertEquals(TextSize.System, TextSize.parse("huge"))
        assertEquals(TextSize.System, TextSize.parse(null))
        TextSize.entries.forEach { assertEquals(it, TextSize.parse(it.raw)) }
    }

    @Test fun languageFromLocaleTag() {
        assertEquals(AppLanguage.Hu, AppLanguage.fromTag("hu-HU"))
        assertEquals(AppLanguage.En, AppLanguage.fromTag("en"))
        assertEquals(AppLanguage.System, AppLanguage.fromTag(""))
        assertEquals(AppLanguage.System, AppLanguage.fromTag("de-DE"))
        assertEquals(AppLanguage.System, AppLanguage.fromTag(null))
    }

    @Test fun statusTexts() {
        assertEquals("Connected · Local", ConnectionText.full(HAConnection.Status.Connected, HARoute.local))
        assertEquals("Connected", ConnectionText.full(HAConnection.Status.Connected, null))
        assertEquals("boom", ConnectionText.full(HAConnection.Status.Failed("boom"), null))
        assertEquals("Local", ConnectionText.short(HAConnection.Status.Connected, HARoute.local))
        assertEquals("Remote", ConnectionText.short(HAConnection.Status.Connected, HARoute.remote))
        assertEquals("Disconnected", ConnectionText.short(HAConnection.Status.Failed("boom"), null))
        assertEquals("Connecting…", ConnectionText.short(HAConnection.Status.Connecting, null))
    }

    @Test fun expiredCertificate() {
        val now = Instant.parse("2026-12-01T09:41:00Z")
        assertTrue(CertificateExpiry.isExpired(Instant.parse("2025-12-01T00:00:00Z"), now))
        assertFalse(CertificateExpiry.isExpired(Instant.parse("2027-12-01T00:00:00Z"), now))
        assertFalse(CertificateExpiry.isExpired(null, now))
    }

    @Test fun serverPageSavesOnlyTheLocalAddressOverVpn() {
        val auth = Credentials.Auth.LongLived("t")
        val c = ServerAddress.validate("192.168.1.10:8123", "https://x.ui.nabu.casa", auth, ssids = listOf("Otthon"), vpn = true)
        assertTrue(c.viaVPN)
        assertNull(c.remoteURL)
        assertTrue(c.homeSSIDs.isEmpty())
        assertThrows(ServerAddress.Invalid::class.java) { ServerAddress.validate("", "", auth, vpn = true) }
    }

    @Test fun homeWifiIsAddedOnce() {
        assertEquals(listOf("Otthon"), Onboarding.adding(" Otthon ", emptyList()))
        assertEquals(listOf("Otthon"), Onboarding.adding("Otthon", listOf("Otthon")))
    }
}

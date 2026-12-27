package com.istvanmakary.homatic

import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager
import com.google.android.play.core.install.model.UpdateAvailability
import com.istvanmakary.homatic.platform.InAppUpdates
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import org.robolectric.annotation.Config

/** Play in-app updates, flexible flow: offered once per version, quiet for 3 days after a decline, "Restart" when downloaded. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InAppUpdatesTest {
    private class MemoryPrefs : InAppUpdates.Prefs {
        override var declinedVersion = 0
        override var declinedAt = 0L
    }

    private var clock = 1_000_000_000L
    private val day = 86_400_000L

    @Test fun declinedVersionStaysQuietForThreeDays() {
        val fake = FakeAppUpdateManager(ApplicationProvider.getApplicationContext())
        val prefs = MemoryPrefs()
        val u = InAppUpdates(fake, prefs) { clock }
        assertTrue(u.shouldOffer(UpdateAvailability.UPDATE_AVAILABLE, true, 3))
        u.decline(3)
        assertFalse(u.shouldOffer(UpdateAvailability.UPDATE_AVAILABLE, true, 3))
        assertTrue(u.shouldOffer(UpdateAvailability.UPDATE_AVAILABLE, true, 4)) // a newer version asks again
        clock += 3 * day
        assertTrue(u.shouldOffer(UpdateAvailability.UPDATE_AVAILABLE, true, 3))
        assertFalse(u.shouldOffer(UpdateAvailability.UPDATE_NOT_AVAILABLE, true, 3))
        assertFalse(u.shouldOffer(UpdateAvailability.UPDATE_AVAILABLE, false, 3))
    }

    @Test fun offeredUpdateDownloadsThenRestartCompletesIt() {
        val fake = FakeAppUpdateManager(ApplicationProvider.getApplicationContext())
        fake.setUpdateAvailable(3)
        val u = InAppUpdates(fake, MemoryPrefs()) { clock }
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
        u.attach(controller.get())
        controller.start().resume()
        u.check()
        ShadowLooper.idleMainLooper()
        assertTrue(fake.isConfirmationDialogVisible)   // Play's own sheet, offered once
        fake.userAcceptsUpdate()
        fake.downloadStarts()
        assertFalse(u.ready)
        fake.downloadCompletes()
        ShadowLooper.idleMainLooper()
        assertTrue(u.ready)
        u.restart()
        assertTrue(fake.isInstallSplashScreenVisible)
        u.detach()
    }
}

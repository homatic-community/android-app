package com.istvanmakary.homatic

import androidx.test.core.app.ApplicationProvider
import com.istvanmakary.homatic.core.Credentials
import com.istvanmakary.homatic.core.HAConnection
import com.istvanmakary.homatic.core.HAStore
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Sign-out leaves nothing of the account behind (iOS `RootView.signOut`); the public registry indexes and app settings stay. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SignOutTest {
    private val app = ApplicationProvider.getApplicationContext<HomaticApp>()

    private fun file(dir: File, path: String) = File(dir, path).apply { parentFile?.mkdirs(); writeText("x") }

    @Test fun wipesTheAccount() {
        val creds = Credentials(localURL = "http://ha.local:8123".toHttpUrl(), auth = Credentials.Auth.LongLived("secret"))
        // The sealed file as SecureCredentialStore writes it (no Android Keystore under Robolectric to seal for real).
        val sealedCredentials = file(app.filesDir, "secure/credentials.bin")
        val settings = AppSettings(app).apply { onboardingDone = true; chooseAppearance(AppSettings.Appearance.light) }
        val installed = file(app.filesDir, "plugins/ha.local/installed.json")
        val bundle = file(app.filesDir, "plugins/ha.local/bundles/hello/1.0.0/main.js")
        val storage = file(app.filesDir, "plugins/ha.local/storage/hello/data.json")
        val registry = file(app.filesDir, "plugins/registry-prod/index.json")
        val tree = file(app.cacheDir, "PluginTrees/ha.local/hello.json")
        val avatar = file(app.cacheDir, "cache/images/abc")
        val catalog = file(app.filesDir, "catalog.json")
        val widgetStates = file(app.filesDir, "cache/widgets/widget-states.json")

        val store = HAStore(HAConnection(creds, store = null))
        SignOut.run(app, store, settings, saveCredentials = true)

        for (f in listOf(sealedCredentials, installed, bundle, storage, tree, avatar, catalog, widgetStates)) assertFalse("${f.path} left behind", f.exists())
        assertTrue("public registry index is kept", registry.exists())
        assertFalse(settings.onboardingDone)
        assertEquals(AppSettings.Appearance.light, AppSettings(app).appearance) // app settings stay, like iOS
    }
}

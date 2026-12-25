package com.istvanmakary.homatic

import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.github.takahirom.roborazzi.captureRoboImage
import com.istvanmakary.homatic.core.Clock
import com.istvanmakary.homatic.core.L10n
import com.istvanmakary.homatic.core.mock.MockBackend
import com.istvanmakary.homatic.core.mock.MockImages
import com.istvanmakary.homatic.gallery.PluginGallery
import com.istvanmakary.homatic.gallery.Story
import com.istvanmakary.homatic.gallery.StoryCanvas
import com.istvanmakary.homatic.gallery.renderableKinds
import com.istvanmakary.homatic.platform.AndroidLocalizer
import com.istvanmakary.homatic.ui.plugins.PluginHosts
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant

/**
 * The gallery as screenshots: every exported iOS story (`fixtures/stories.json`) of a kind Android renders, each
 * variant, dark + light, named like the iOS baselines (`<shot>.png`, `<shot>~light.png`).
 * Run through `scripts/stories-android.mjs` (verify / record / filter).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hu-w1100dp-h3000dp-xxhdpi")
class StoriesSnapshotTest(private val shot: String, private val dark: Boolean) {
    @get:Rule val compose = createComposeRule()

    @Before fun pin() = StoryShots.pin()

    @Test fun story() = StoryShots.capture(compose, shot, dark)

    companion object {
        private val fixtures = File(System.getProperty("homatic.fixtures"))
        val stories: List<Story> by lazy { Story.load(File(fixtures, "stories.json")) }

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} dark={1}")
        fun params(): List<Array<Any>> {
            MockBackend.fixturesDirectory = fixtures
            val filter = System.getProperty("homatic.stories")?.takeIf { it.isNotBlank() }?.let(::Regex)
            // Whole dashboards are taller than this window: DashboardStoriesSnapshotTest renders them in a tall one.
            return stories.filter { it.kindType in renderableKinds && it.kindType != "view" }
                .flatMap { s -> s.variants.map { it.shot } }
                .filter { filter == null || filter.containsMatchIn(it) }
                .flatMap { listOf(arrayOf<Any>(it, true), arrayOf<Any>(it, false)) }
        }
    }
}

/** The shared setup and capture of one story shot (both snapshot classes). */
internal object StoryShots {
    fun pin() {
        Clock.pinned = Instant.parse("2026-12-01T09:41:00Z")
        L10n.localizer = AndroidLocalizer(RuntimeEnvironment.getApplication())
        MockImages.dir = File(System.getProperty("java.io.tmpdir"), "homatic-mock-images").apply { mkdirs() }
    }

    fun capture(compose: ComposeContentTestRule, shot: String, dark: Boolean) {
        val stories = StoriesSnapshotTest.stories
        val (story, variant) = stories.flatMap { s -> s.variants.map { s to it } }.first { it.second.shot == shot }
        val store = runBlocking { story.store(story.mock(variant)) }
        // Plugin stories (and dashboards with preinstalled plugins) set up their host first: installs, registry swaps, consent.
        val host = if (story.kindType == "plugin" || story.kindType == "view") PluginHosts.of(store, RuntimeEnvironment.getApplication()) else null
        if (host != null) runBlocking { PluginGallery.prepare(story, store, host) }
        compose.setContent {
            Box(Modifier.testTag("story")) { StoryCanvas(story, store, story.widths.first(), dark) }
        }
        compose.waitForIdle()
        // Plugin rendering is async (the JS thread, then the store's dispatcher): wait until it has settled, three polls in a row.
        if (host != null && story.kindType == "plugin") {
            var calm = 0
            compose.waitUntil(timeoutMillis = 60_000) {
                calm = if (PluginGallery.settled(story, host)) calm + 1 else 0
                calm >= 3
            }
            compose.waitForIdle()
        }
        compose.onNodeWithTag("story").captureRoboImage(shot + (if (dark) "" else "~light") + ".png")
    }
}

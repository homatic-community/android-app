package com.istvanmakary.homatic

import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.istvanmakary.homatic.core.mock.MockBackend
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Whole dashboards (`view` stories) as one long screenshot each. They are taller than the [StoriesSnapshotTest] window
 * (3000 dp): the story canvas doesn't scroll, so a short window squeezed the last cards onto each other. A narrow, very
 * tall window keeps the bitmap small enough.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "hu-w420dp-h12000dp-xxhdpi")
class DashboardStoriesSnapshotTest(private val shot: String, private val dark: Boolean) {
    @get:Rule val compose = createComposeRule()

    @Before fun pin() = StoryShots.pin()

    @Test fun story() = StoryShots.capture(compose, shot, dark)

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} dark={1}")
        fun params(): List<Array<Any>> {
            MockBackend.fixturesDirectory = File(System.getProperty("homatic.fixtures"))
            val filter = System.getProperty("homatic.stories")?.takeIf { it.isNotBlank() }?.let(::Regex)
            return StoriesSnapshotTest.stories.filter { it.kindType == "view" }
                .flatMap { s -> s.variants.map { it.shot } }
                .filter { filter == null || filter.containsMatchIn(it) }
                .flatMap { listOf(arrayOf<Any>(it, true), arrayOf<Any>(it, false)) }
        }
    }
}

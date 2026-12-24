package com.istvanmakary.homatic

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.istvanmakary.homatic.ui.HomaticRoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w402dp-h874dp-xxhdpi")
class ScaffoldSnapshotTest {
    @get:Rule val compose = createComposeRule()

    @Test fun root() {
        compose.setContent { HomaticRoot(dark = true) }
        compose.onRoot().captureRoboImage("scaffold-root.png")
    }
}

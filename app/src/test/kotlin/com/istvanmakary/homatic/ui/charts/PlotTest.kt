package com.istvanmakary.homatic.ui.charts

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A plot narrower than its axis padding (a sheet still opening) must not invert: clamps to it used to throw. */
class PlotTest {
    @Test fun invertedRectIsCollapsedNotNegative() {
        val p = Plot(Rect(left = 40f, top = 10f, right = 4f, bottom = 2f), 0.0, 100.0, 0.0, 1.0)
        assertTrue(p.right >= p.left)
        assertTrue(p.bottom >= p.top)
        assertEquals(0f, p.width)
        // What timeSpanMark does with any x: no IllegalArgumentException.
        assertEquals(p.left, 123f.coerceIn(p.left, p.right))
    }
}

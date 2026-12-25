package com.istvanmakary.homatic.plugins

import com.istvanmakary.homatic.plugins.render.ChartGeometry
import com.istvanmakary.homatic.plugins.render.ChartGeometry.Point
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChartGeometryTest {
    @Test fun niceTicksAreRoundAndInside() {
        assertEquals(listOf(0.0, 10.0, 20.0, 30.0, 40.0), ChartGeometry.niceTicks(0.0, 40.0, 4))
        assertEquals(listOf(0.0, 0.5, 1.0), ChartGeometry.niceTicks(0.0, 1.0, 2))
        val t = ChartGeometry.niceTicks(17.3, 24.9, 4)
        assertTrue(t.all { it in 17.3..24.9 } && t.size in 2..6, "$t")
        assertTrue(ChartGeometry.niceTicks(5.0, 5.0, 4).isEmpty())
    }

    @Test fun heatCellsReachTheNextPointAndRepeatTheLastStep() {
        val pts = listOf(Point(0, 0, 0.0, 1.0, 0), Point(0, 1, 2.0, 1.0, 0), Point(0, 2, 5.0, 1.0, 0), Point(1, 0, 7.0, 1.0, 0))
        assertEquals(2.0, ChartGeometry.heatEnd(pts[0], pts))
        assertEquals(8.0, ChartGeometry.heatEnd(pts[2], pts)) // 5 + the previous step (3)
        assertEquals(8.0, ChartGeometry.heatEnd(pts[3], pts)) // alone in its series: one unit
    }

    @Test fun heatLevelIsTheHighestThresholdAtOrBelow() {
        val th = listOf(0.0, 0.5, 0.8)
        assertEquals(0, ChartGeometry.heatLevel(0.2, th))
        assertEquals(1, ChartGeometry.heatLevel(0.5, th))
        assertEquals(2, ChartGeometry.heatLevel(1.0, th))
        assertEquals(-1, ChartGeometry.heatLevel(-1.0, th))
    }

    @Test fun barsGetHalfAStepOfRoomAndTheDomainIncludesZero() {
        assertEquals(0.5, ChartGeometry.barPad(listOf(0.0, 1.0, 3.0)))
        assertEquals(0.0, ChartGeometry.barPad(listOf(4.0)))
        assertEquals(0.0..10.0, ChartGeometry.yDomain(listOf(3.0, 10.0), emptyList(), bars = true, yMin = null, yMax = null))
        assertEquals(3.0..10.0, ChartGeometry.yDomain(listOf(3.0, 10.0), emptyList(), bars = false, yMin = null, yMax = null))
        assertEquals(1.0..22.0, ChartGeometry.yDomain(listOf(3.0, 10.0), listOf(22.0), bars = false, yMin = 1.0, yMax = null))
    }

    @Test fun nearestPointForSelection() {
        val pts = listOf(Point(0, 0, 0.0, 1.0, 0), Point(0, 1, 10.0, 1.0, 0), Point(1, 0, 4.0, 1.0, 0))
        assertEquals(1, ChartGeometry.nearest(pts, 8.0)!!.index)
        assertEquals(1, ChartGeometry.nearest(pts, 4.4)!!.series)
        assertNull(ChartGeometry.nearest(emptyList(), 1.0))
    }
}

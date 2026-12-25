package com.istvanmakary.homatic.plugins

import com.istvanmakary.homatic.plugins.render.SvgPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Renderer geometry (iOS `PluginTreeTests.svgPathSubset` and friends). */
class SvgPathTest {
    @Test fun svgPathSubset() {
        val p = SvgPath.parse("M10 10 h 20 v20 H10 Z m 40 0 a10 10 0 1 0 20 0 a10 10 0 1 0 -20 0 C1 2 3 4 5 6 q 1 1 2 2 L-1.5e1,.5")
        val b = p.bounds!!
        assertTrue(b.minX < 0 && b.maxX >= 70 && b.minY < 10, "${b.minX} ${b.maxX} ${b.minY}")
        assertEquals(0.0, SvgPath.parse("M0 0 L 10").bounds!!.width) // stops at the malformed token
        assertTrue(SvgPath.parse("").isEmpty)
    }

    @Test fun arcsBecomeCubicsOfAtMostNinetyDegrees() {
        // A full circle is two half arcs: four quarter cubics each way round.
        val p = SvgPath.parse("M0 10 a10 10 0 1 0 20 0 a10 10 0 1 0 -20 0")
        val cubics = p.segments.filterIsInstance<SvgPath.Seg.Cubic>()
        assertEquals(4, cubics.size)
        val last = cubics.last()
        assertEquals(0.0, last.x, 1e-9)
        assertEquals(10.0, last.y, 1e-9)
        val b = p.bounds!!
        assertTrue(b.minY <= 0.0 + 1e-6 && b.maxY >= 20.0 - 1e-6)
    }

    @Test fun relativeAndImplicitRepeats() {
        // After `m`, further pairs are implicit relative line-tos; Z returns to the subpath start.
        val p = SvgPath.parse("m10 10 5 0 0 5 z l 1 1")
        val segs = p.segments
        assertEquals(SvgPath.Seg.Move(10.0, 10.0), segs[0])
        assertEquals(SvgPath.Seg.Line(15.0, 10.0), segs[1])
        assertEquals(SvgPath.Seg.Line(15.0, 15.0), segs[2])
        assertEquals(SvgPath.Seg.Close, segs[3])
        assertEquals(SvgPath.Seg.Line(11.0, 11.0), segs[4])
    }
}

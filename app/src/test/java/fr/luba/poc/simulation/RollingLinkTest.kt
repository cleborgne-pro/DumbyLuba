package fr.luba.poc.simulation

import fr.luba.poc.map.Point
import fr.luba.poc.map.Preview
import fr.luba.poc.map.TurnOptimizer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sweep pattern: links between runs driven as curves, pivots in place only as the last resort. */
class RollingLinkTest {
    private fun turns(p: List<Point>) = (1 until p.size - 1).map { i ->
        val h1 = atan2(p[i].y - p[i - 1].y, p[i].x - p[i - 1].x)
        val h2 = atan2(p[i + 1].y - p[i].y, p[i + 1].x - p[i].x)
        Math.toDegrees(abs(atan2(sin(h2 - h1), cos(h2 - h1))))
    }

    @Test fun everyDubinsPathLandsOnTheNextRunWithoutAPivot() {
        val a = Point(0.0, 0.0)
        for ((b, hb) in listOf(
            Point(3.0, 2.0) to 90.0,
            Point(0.0, 0.12) to 180.0,
            Point(-2.0, 1.0) to 270.0,
            Point(4.0, 0.0) to 0.0,
            Point(0.5, -0.3) to 200.0,
        )) {
            for (r in RollingLink.RADII) {
                val paths = RollingLink.paths(a, 0.0, b, hb, r)
                assertTrue("a path to $b at $hb deg with r $r", paths.isNotEmpty())
                for (p in paths) {
                    assertEquals(b, p.last())
                    assertTrue("vertex turns ${turns(p).maxOrNull()} deg", turns(p).all { it <= TurnOptimizer.ARC_STEP_DEGREES + 1e-6 })
                }
                assertTrue("shortest first", paths.zipWithNext().all { (x, y) -> RollingLink.length(x) <= RollingLink.length(y) + 1e-6 })
            }
        }
    }

    @Test fun widestRadiusKeptUnlessMuchLongerAndNothingWhenNothingIsSafe() {
        // Next run 3 m to the left, back the other way: a wide U.
        val wide = requireNotNull(RollingLink.between(Point(0.0, 0.0), 0.0, Point(0.0, 3.0), 180.0) { true })
        assertEquals("the widest radius, barely longer", 0.8, wide.maxOf { it.x }, 0.02)
        // Only paths staying within 1 m ahead of the run end: the tight radius, or nothing.
        val tight = RollingLink.between(Point(0.0, 0.0), 0.0, Point(0.0, 0.8), 180.0) { p -> p.all { it.x <= 0.5 } }
        assertNotNull(tight)
        assertNull(RollingLink.between(Point(0.0, 0.0), 0.0, Point(0.0, 0.8), 180.0) { false })
    }

    @Test fun theSweepFlagIsSavedWithThePlan() {
        val p = Preview(listOf(listOf(Point(0.0, 0.0), Point(1.0, 0.0))), 1.0, 0, 0, rollingLinks = true)
        assertTrue(PreviewJson.decode(PreviewJson.encode(p)).rollingLinks)
        assertFalse(PreviewJson.decode(PreviewJson.encode(p.copy(rollingLinks = false))).rollingLinks)
    }
}

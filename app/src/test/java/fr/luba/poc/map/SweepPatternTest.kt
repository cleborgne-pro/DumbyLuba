package fr.luba.poc.map

import fr.luba.poc.obstacles.RobotEnvelope
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.Polygon

/**
 * Sweep pattern ([TurnStyle.SWEEP]) for robots that tear the lawn when they pivot: passes in
 * racetrack order ([Racetrack]) and outer loops as one spiral ([SpiralLoops]).
 */
class SweepPatternTest {
    @Test fun racetrackKeepsEveryTurnWideEnoughToRoll() {
        // 30 passes 12 cm apart, staggered ends (slanted border).
        val passes = (0 until 30).map { k -> listOf(Point(0.02 * k, k * 0.12), Point(8.0 - 0.03 * k, k * 0.12)) }
        val order = requireNotNull(Racetrack.order(passes, 0.70, 2.4, { it }) { _, p -> p })
        assertEquals(30, order.size)
        assertEquals("every pass once", passes.map { it.toSet() }.toSet(), order.map { it.toSet() }.toSet())
        for ((a, b) in order.zipWithNext()) {
            val gap = abs(b[0].y - a[0].y)
            assertTrue("gap $gap", gap >= 0.70 - 1e-9 && gap <= 2.4 + 1e-9)
            assertTrue("directions alternate", (a[1].x - a[0].x) * (b[1].x - b[0].x) < 0)
            assertTrue("the turn is at the end where the pass stopped", a[1].distance(b[0]) < 2.5)
        }
        // Not parallel single segments: left to the other orders.
        assertNull(
            Racetrack.order(
                listOf(
                    listOf(Point(0.0, 0.0), Point(1.0, 0.0)),
                    listOf(Point(0.0, 1.0), Point(1.0, 2.0)),
                    listOf(Point(0.0, 2.0), Point(1.0, 2.0)),
                ),
                0.7,
                2.4,
                { it },
            ) { _, p -> p },
        )
    }

    /**
     * Passes too close for any rolling U used to each become their own chain, all started forward, so neighbours ran
     * the same way and were joined by a diagonal back with two 178 deg pivots. Each chain now starts where the last stopped.
     */
    @Test fun brokenChainsStillAlternateSoNeighboursJoinWithAU() {
        val passes = (0 until 4).map { k -> listOf(Point(0.0, k * 0.12), Point(5.0, k * 0.12)) }
        val order = requireNotNull(Racetrack.order(passes, 0.7, 2.4, { it }) { _, p -> p })
        order.zipWithNext().forEach { (a, b) ->
            val dot = (a[1].x - a[0].x) * (b[1].x - b[0].x) + (a[1].y - a[0].y) * (b[1].y - b[0].y)
            assertTrue("opposite directions: $a then $b", dot < 0)
            assertTrue("next pass starts at the end just reached", a.last().distance(b.first()) < 0.5)
        }
    }

    @Test fun outerLoopsBecomeOneSpiralWithoutNewCorners() {
        val f = GeometryFactory()
        val square = f.createPolygon(
            arrayOf(Coordinate(0.0, 0.0), Coordinate(10.0, 0.0), Coordinate(10.0, 6.0), Coordinate(0.0, 6.0), Coordinate(0.0, 0.0)),
        )
        val rings = (0 until 5).map { k ->
            square.buffer(-(0.8 + 0.12 * k), 16).buffer(0.5, 16).exteriorRing().coordinates.map { Point(it.x, it.y) }
        }
        val spiral = SpiralLoops.chain(rings, null)
        assertEquals(1, spiral.size)
        val path = spiral.single()
        assertEquals(rings[0].first(), path.first())
        assertEquals("rounded rings, rounded spiral", 0, PivotCount.of(path))
        val length = path.zipWithNext().sumOf { (a, b) -> a.distance(b) }
        val ringsLength = rings.sumOf { r -> r.zipWithNext().sumOf { (a, b) -> a.distance(b) } }
        assertEquals("each drift drives about 1.5 m again", ringsLength + 4 * SpiralLoops.DRIFT_M, length, 0.5)
        // Rings side by side (not nested): left as separate loops.
        val apart = listOf(rings[4], rings[4].map { Point(it.x + 20.0, it.y) })
        assertEquals(2, SpiralLoops.chain(apart, null).size)
    }

    @Test fun spiralLoopsRespectTheValidityPredicate() {
        val f = GeometryFactory()
        val square = f.createPolygon(
            arrayOf(Coordinate(0.0, 0.0), Coordinate(10.0, 0.0), Coordinate(10.0, 6.0), Coordinate(0.0, 6.0), Coordinate(0.0, 0.0)),
        )
        val rings = (0 until 3).map { k ->
            square.buffer(-(0.8 + 0.12 * k), 16).buffer(0.5, 16).exteriorRing().coordinates.map { Point(it.x, it.y) }
        }
        val keptSeparate = SpiralLoops.chain(rings, null, valid = { false })
        assertEquals("refused drifts must keep each ring separate", 3, keptSeparate.size)
    }

    @Test fun sweepPlanEnablesRollingLinksAndReducesPivots() {
        val zone = listOf(Point(0.0, 0.0), Point(14.0, 0.0), Point(14.0, 10.0), Point(0.0, 10.0))
        val fast = CoveragePlanner.plan(
            zone, emptyList(), spacing = 0.25, margin = 0.6, mode = CoverageMode.LINES, includeBorders = true,
            borderPasses = 8, noGoPasses = 0, robot = RobotEnvelope.LUBA2, recordedBoundary = true, turnStyle = TurnStyle.FAST,
        )
        val sweep = CoveragePlanner.plan(
            zone, emptyList(), spacing = 0.25, margin = 0.6, mode = CoverageMode.LINES, includeBorders = true,
            borderPasses = 8, noGoPasses = 0, robot = RobotEnvelope.LUBA2, recordedBoundary = true, turnStyle = TurnStyle.SWEEP,
        )
        assertTrue(sweep.rollingLinks)
        assertTrue("sweep outer loops should spiral into fewer loops", sweep.outerLoops < fast.outerLoops)
        assertTrue(
            "sweep pivots ${PivotCount.of(sweep)} vs fast ${PivotCount.of(fast)}",
            PivotCount.of(sweep) < PivotCount.of(fast),
        )
    }

    private fun Geometry.exteriorRing() = (this as Polygon).exteriorRing
}

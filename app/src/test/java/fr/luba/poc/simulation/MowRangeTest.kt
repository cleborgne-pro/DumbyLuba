package fr.luba.poc.simulation

import fr.luba.poc.map.Geometry
import fr.luba.poc.map.MapShape
import fr.luba.poc.map.Point
import fr.luba.poc.map.RobotMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** New mowing limited to a part of the route: start at x %, stop at y % of the cutting distance ([MowRange]). */
class MowRangeTest {
    /** Two 10 m stripes connected by a 1 m link with blades stopped: 20 m of cutting. */
    private val edges = listOf(
        SimEdge(Point(0.0, 0.0), Point(10.0, 0.0), true),
        SimEdge(Point(10.0, 0.0), Point(10.0, 1.0), false),
        SimEdge(Point(10.0, 1.0), Point(0.0, 1.0), true),
    )

    private val map = RobotMap(listOf(MapShape(1, 0, listOf(Point(0.0, 0.0), Point(12.0, 0.0), Point(12.0, 12.0), Point(0.0, 12.0)))), true)

    private fun engine() = MowingSimulation(
        TrajectoryPlanner(map, 0.6, emptyList()),
        Point(2.0, 2.0),
        Geometry.plan(map.shapes.first().points, emptyList(), borders = true),
        map,
        SimConfig(),
    )

    private fun fresh(e: List<SimEdge>) = MissionCheckpoint(
        "AA:BB", "map", MissionProgress.fingerprint(e), e.size, engine().preview, true, 45, 20, 90,
        totalMeters = MissionProgress.totalCuttingMeters(e), startedAt = 1000L,
    )

    @Test fun startAndStopPointsFollowTheCuttingDistanceOnly() {
        val span = requireNotNull(MowRange(25.0, 75.0).span(edges))
        assertEquals(PlanPos(0, Point(5.0, 0.0)), span.from)
        assertEquals(2, span.to.edge)
        assertEquals(5.0, span.to.point!!.x, 1e-9)
        assertEquals(1.0, span.to.point!!.y, 1e-9)
        assertEquals(10.0, SmartResume.cutting(edges, span), 1e-9)
        val start = requireNotNull(MowRange(25.0, 75.0).resume(edges))
        assertFalse("nothing mowed before the start: no overlap", start.overlap)
        assertEquals(span.to, start.activeEnd)
        assertTrue(requireNotNull(MowRange(23.0, 100.0).resume(edges)).linear)
        assertEquals(PlanPos(0, null), requireNotNull(MowRange(0.0, 50.0).span(edges)).from)
        assertNull(MowRange().span(edges))
        assertNull(MowRange().resume(edges))
    }

    @Test fun checkpointCountsThePartsLeftOutAsSkippedAndResumesWithinThePart() {
        val checkpoint = MowRange(25.0, 75.0).checkpoint(edges, fresh(edges))
        assertEquals(0, checkpoint.edge)
        assertEquals(Point(5.0, 0.0), checkpoint.point)
        assertEquals("stop kept for the resumes", 2, checkpoint.activeEnd?.edge)
        assertEquals(10.0, checkpoint.skippedMeters, 1e-9)
        assertEquals("progress counted from what remains in the part", 0.5, checkpoint.progress, 1e-9)
        assertEquals(10.0, SmartResume.remainingCutting(edges, checkpoint), 1e-9)
        assertFalse(SmartResume.mowingDone(edges, checkpoint))
        val whole = fresh(edges)
        assertSame(whole, MowRange().checkpoint(edges, whole))
    }

    @Test fun invalidPartsAreRefusedAndSettingsFallBackToTheWholeRoute() {
        assertThrows(IllegalArgumentException::class.java) { MowRange(50.0, 50.5) }
        assertThrows(IllegalArgumentException::class.java) { MowRange(-1.0, 50.0) }
        assertTrue(MowRange.of(SimConfig(rangeStartPercent = 80.0, rangeStopPercent = 20.0)).whole)
        assertEquals(MowRange(23.0, 60.0), MowRange.of(SimConfig(rangeStartPercent = 23.0, rangeStopPercent = 60.0)))
    }

    @Test fun missionRouteMowsOnlyThePartThenReturns() {
        val e = engine()
        val total = MissionProgress.totalCuttingMeters(e.edges)
        val range = MowRange(30.0, 60.0)
        val span = requireNotNull(range.span(e.edges))
        val plan = RobotRoute.missionEdges(e, Point(3.0, 3.0), 0.0, resume = range.resume(e.edges))
        val cut = plan.edges.filter { it.cutting }
        assertEquals(0.30 * total, cut.sumOf { it.meters }, 0.05)
        assertTrue("first cut at the 30 % point", cut.first().a.distance(span.from.point!!) < 1e-6)
        assertTrue("last cut at the 60 % point", cut.last().b.distance(span.to.point!!) < 1e-6)
        assertTrue("ends at the base approach", plan.edges.last().b.distance(e.baseApproach) < 1e-6)
        val checkpoint = range.checkpoint(e.edges, fresh(e.edges))
        val resumed = RobotRoute.missionEdges(e, Point(3.0, 3.0), 0.0, resume = MissionResume.of(checkpoint, overlap = false))
        assertTrue(resumed.edges.last { it.cutting }.b.distance(span.to.point!!) < 1e-6)
    }
}

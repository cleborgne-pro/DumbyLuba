package fr.luba.poc.simulation

import fr.luba.poc.map.*
import fr.luba.poc.obstacles.RobotEnvelope
import fr.luba.poc.planning.RoutePlanning
import org.junit.Assert.*
import org.junit.Test

/** Stall (wheels turning without moving): run-up retry of the same route first, the obstacle path only at the same place. */
class StallRetryTest {
    private val robot = RobotEnvelope.LUBA2
    private val zone = MapShape(1, 0, listOf(Point(0.0, 0.0), Point(12.0, 0.0), Point(12.0, 10.0), Point(0.0, 10.0)), "Carré")
    private val routes = RoutePlanning.navigation(RobotMap(listOf(zone), true, "carré"), robot.halfWidthM + 0.05, emptyList(), recordedBoundary = true)
    /** East-west passes 1 m apart, 1 m from the borders, connected by U-turns. */
    private val edges = (0 until 9).map { 1.0 + it }
        .flatMapIndexed { i, y -> if (i % 2 == 0) listOf(Point(1.5, y), Point(10.5, y)) else listOf(Point(10.5, y), Point(1.5, y)) }
        .zipWithNext().mapIndexed { i, (a, b) -> SimEdge(a, b, i % 2 == 0) }

    /** Robot stalled on the first pass (y = 1, heading east) at [x], having come along it. */
    private fun stall(retry: StallRetry, x: Double): DriftPlan? {
        val position = Point(x, 1.0)
        return retry.plan(routes, routes, edges, null, 0, position, 0.0, listOf(Point(1.5, 1.0), position))
    }

    /**
     * 2026-11-08 at 17:58: wheels slipping on a slope, no bumper code; the presumed obstacle closed the rest of the mowing
     * and it stopped. A first stall now backs off along the trail and crosses the place again with a run-up.
     */
    @Test fun firstStallBacksOffAndRetriesTheSameRoute() {
        val retry = StallRetry()
        val position = Point(6.0, 1.0)
        val plan = requireNotNull(stall(retry, position.x)) { "run-up retry expected" }
        val back = requireNotNull(plan.backOff)
        assertTrue("back-off of at least 30 cm", position.distance(back) >= fr.luba.poc.protocol.CollisionLatch.UNLOCK_BACK_OFF_M - 1e-9)
        assertTrue("backwards along the pass", back.x < position.x)
        assertEquals("on the pass", 1.0, back.y, 1e-9)
        // Same route again from behind the stalled place: it crosses that place, and goes on to the end unchanged.
        assertTrue("crosses the stalled place again", plan.edges.any { Geometry.distance(position, it.a, it.b) < 0.01 })
        assertEquals(edges.last().b, plan.edges.last().b)
        assertEquals(0.0, plan.skippedCuttingMeters, 0.05)
        assertEquals(1, retry.retries)
    }

    @Test fun stalledAgainAtTheSamePlaceTakesTheObstaclePath() {
        val retry = StallRetry()
        assertNotNull(stall(retry, 6.0))
        assertNull("same place: obstacle path", stall(retry, 6.0 + StallRetry.SAME_SPOT_M - 0.1))
        assertNotNull("another place: run-up again", stall(retry, 6.0 - StallRetry.SAME_SPOT_M - 1.0))
        assertEquals(2, retry.retries)
    }

    @Test fun retriesAreBoundedPerMission() {
        val retry = StallRetry()
        // Places far apart: x = 3 and 8 on the eastward passes (y = 1, 3, 5, 7, 9; edge 4k for pass y = 1 + 2k).
        val places = (0 until 5).flatMap { k -> listOf(3.0, 8.0).map { x -> 4 * k to Point(x, 1.0 + 2 * k) } }
        val granted = places.map { (edge, p) -> retry.plan(routes, routes, edges, null, edge, p, 0.0, listOf(Point(1.5, p.y), p)) != null }
        assertEquals(List(StallRetry.MAX_RETRIES) { true } + List(places.size - StallRetry.MAX_RETRIES) { false }, granted)
        assertEquals(StallRetry.MAX_RETRIES, retry.retries)
    }

    @Test fun noBackOffBehindTakesTheObstaclePath() {
        val retry = StallRetry()
        // Border right behind the robot: no back-off, so no run-up; not counted as a retry.
        val corner = Point(0.45, 5.0)
        assertNull(retry.plan(routes, routes, edges, null, 8, corner, 0.0, listOf(Point(0.45, 3.0), corner)))
        assertEquals(0, retry.retries)
    }
}

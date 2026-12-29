package fr.luba.poc.obstacles

import fr.luba.poc.map.CoverageMode
import fr.luba.poc.map.CoveragePlanner
import fr.luba.poc.map.MapShape
import fr.luba.poc.map.MowingTaskForm
import fr.luba.poc.map.MowingTaskSettings
import fr.luba.poc.map.Point
import fr.luba.poc.map.RobotMap
import fr.luba.poc.protocol.ModelSupport
import fr.luba.poc.simulation.PointPlanner
import fr.luba.poc.simulation.ReturnReserve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Immutable per-model physical and control profiles, with zero shared mutable globals. */
class RobotProfileTest {
    @Test fun `resolves Yuka mini and LUBA 2 profiles with Yuka mini validated`() {
        val yuka = RobotProfile.of("Yuka-MNDEMO01")
        assertEquals(RobotProfile.YUKA_MINI, yuka)
        assertEquals(0.413, yuka.envelope.widthM, 1e-9)
        assertEquals(0.67, yuka.envelope.lengthM, 1e-9)
        assertEquals(0.41, yuka.envelope.frontM, 1e-9)
        assertEquals(0.19, yuka.cutWidthM, 1e-9)
        assertEquals(0.12, yuka.defaultSpacingM, 1e-9)
        assertEquals(0.13, yuka.maxSpacingM, 1e-9)
        assertTrue(yuka.casterFront)
        assertTrue(yuka.fixedCutHeight)
        assertEquals(1.5, yuka.trackingToleranceFactor, 1e-9)
        assertEquals(4.0, yuka.transitAutonomyFactor, 1e-9)
        assertTrue("Yuka mini motion validated (DumbyLuba#4)", ModelSupport.motionValidated("Yuka-MNDEMO01"))
        assertFalse("Yuka Mini 2 LiDAR stays locked", ModelSupport.motionValidated("Yuka-MLXDEMO01"))

        assertEquals(RobotProfile.LUBA2, RobotProfile.of("Luba-VSDEMO01"))
        assertEquals(1.5, RobotProfile.LUBA2.transitAutonomyFactor, 1e-9)
        assertEquals(RobotProfile.LUBA2.transitAutonomyFactor, ReturnReserve.TRANSIT_AUTONOMY_FACTOR, 1e-9)
        assertEquals(RobotProfile.LUBA2, RobotProfile.of(null))
        assertEquals(RobotEnvelope.YUKA_MINI, RobotEnvelope.of("Yuka-MNDEMO01"))
        assertEquals(RobotEnvelope.LUBA2, RobotEnvelope.of("Luba-VSDEMO01"))
    }

    @Test fun `fitRobot narrows Yuka mini spacing while keeping smaller values and LUBA settings`() {
        val wide = MowingTaskForm(MowingTaskSettings(spacingM = 0.25f)).apply { fitRobot(RobotProfile.YUKA_MINI) }
        assertEquals(0.12f, wide.spacing, 1e-6f)
        assertEquals(0.19f, wide.cutWidth, 1e-6f)

        val chosen = MowingTaskForm(MowingTaskSettings(spacingM = 0.10f)).apply { fitRobot(RobotProfile.YUKA_MINI) }
        assertEquals(0.10f, chosen.spacing, 1e-6f)

        val luba = MowingTaskForm(MowingTaskSettings(spacingM = 0.30f)).apply { fitRobot(RobotProfile.LUBA2) }
        assertEquals(0.30f, luba.spacing, 1e-6f)
        assertEquals(0.40f, luba.cutWidth, 1e-6f)
    }

    @Test fun `PointPlanner beyondMapped cache keys on both map shapes and robot envelope`() {
        val zone = MapShape(1L, 0, listOf(Point(0.0, 0.0), Point(4.0, 0.0), Point(4.0, 4.0), Point(0.0, 4.0)), "Zone")
        val passage = MapShape(2L, 2, listOf(Point(4.0, 2.0), Point(6.0, 2.0)), "Passage")
        val map = RobotMap(listOf(zone, passage), true, "test")
        // Passage corridor half-width = robot.halfWidthM + 0.45 m: 0.7065 m for LUBA 2, 0.6565 m for Yuka mini.
        // Minus OffMapLatch.INSIDE_TOLERANCE_M (0.35 m): inner limit sits at y = 2.3565 m (LUBA 2) vs 2.3065 m (Yuka mini).
        val probe = Point(5.0, 2.33)
        assertFalse("inside LUBA 2 buffered passage", PointPlanner.beyondMapped(map, probe, RobotEnvelope.LUBA2))
        assertTrue("beyond Yuka mini buffered passage on same map instance", PointPlanner.beyondMapped(map, probe, RobotEnvelope.YUKA_MINI))
        assertFalse("still inside LUBA 2 after Yuka mini query", PointPlanner.beyondMapped(map, probe, RobotEnvelope.LUBA2))
    }

    @Test fun `CoveragePlanner uses robot cut width for recorded outer loop inset`() {
        val zone = listOf(Point(0.0, 0.0), Point(8.0, 0.0), Point(8.0, 8.0), Point(0.0, 8.0))
        val luba = CoveragePlanner.plan(
            zone, emptyList(), spacing = 0.25, margin = 0.6, mode = CoverageMode.LINES, includeBorders = true,
            robot = RobotEnvelope.LUBA2, recordedBoundary = true, outerOffsetM = 0.08, cutWidthM = 0.40,
        )
        val yuka = CoveragePlanner.plan(
            zone, emptyList(), spacing = 0.12, margin = 0.6, mode = CoverageMode.LINES, includeBorders = true,
            robot = RobotEnvelope.YUKA_MINI, recordedBoundary = true, outerOffsetM = 0.08, cutWidthM = 0.19,
        )
        val lubaMinX = luba.passes.flatten().minOf { it.x }
        val yukaMinX = yuka.passes.flatten().minOf { it.x }
        val lubaLoopMinX = luba.borders.flatten().minOf { it.x }
        val yukaLoopMinX = yuka.borders.flatten().minOf { it.x }
        val lubaInset = lubaMinX - lubaLoopMinX
        val yukaInset = yukaMinX - yukaLoopMinX
        assertTrue("expected narrower Yuka inset ($yukaInset) than LUBA inset ($lubaInset)", yukaInset < lubaInset - 0.08)
    }
}

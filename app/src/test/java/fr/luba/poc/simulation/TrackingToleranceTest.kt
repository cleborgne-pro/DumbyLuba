package fr.luba.poc.simulation

import fr.luba.poc.i18n.I18n
import fr.luba.poc.map.Point
import fr.luba.poc.obstacles.RobotProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Stateless tracking tolerances derived from [RobotProfile] (no shared mutable state). */
class TrackingToleranceTest {
    @Before fun english() { I18n.override = "en" }
    @After fun reset() { I18n.override = null }

    private fun exitAt(profile: RobotProfile, lateral: Double): Result<DockExit.Step> {
        val exit = DockExit(Point(0.0, 0.0), Point(2.0, 0.0), TrackingTolerance.dockExitLateralM(profile))
        exit.step(Point(0.0, 0.0), 0.0)
        exit.step(Point(1.05, 0.0), 0.0)
        return runCatching { exit.step(Point(1.5, lateral), 0.0) }
    }

    @Test fun `LUBA 2 keeps the 10 cm dock exit corridor`() {
        assertEquals(
            "Deviation from the exit corridor >10 cm (11 cm)",
            exitAt(RobotProfile.LUBA2, 0.11).exceptionOrNull()?.message,
        )
    }

    @Test fun `Yuka mini accepts 11 cm at the dock exit and stops beyond 15 cm`() {
        assertTrue(exitAt(RobotProfile.YUKA_MINI, 0.11).isSuccess)
        assertEquals(
            "Deviation from the exit corridor >15 cm (16 cm)",
            exitAt(RobotProfile.YUKA_MINI, 0.16).exceptionOrNull()?.message,
        )
    }

    @Test fun `BaseDeparture respects the lateral limit of the profile`() {
        val base = MapBase(Point(0.0, 0.0), "test", entryHeadingDegrees = 180.0, approachDistanceM = 1.5)
        assertTrue(runCatching { BaseDeparture.required(base, Point(0.5, 0.12), false, TrackingTolerance.dockExitLateralM(RobotProfile.LUBA2)) }.isFailure)
        assertNotNull(BaseDeparture.required(base, Point(0.5, 0.12), false, TrackingTolerance.dockExitLateralM(RobotProfile.YUKA_MINI)))
    }

    @Test fun `route deviation limit is 30 cm for LUBA 2 and 45 cm for Yuka mini`() {
        val p = Point(0.0, 0.0)
        assertEquals(
            "Route deviation >30 cm (35 cm, edge 3)",
            ReturnDrift.failure(0.35, 2, false, p, null, maxDeviationM = TrackingTolerance.routeDeviationM(RobotProfile.LUBA2)) { true },
        )
        assertNull(
            ReturnDrift.failure(0.35, 2, false, p, null, maxDeviationM = TrackingTolerance.routeDeviationM(RobotProfile.YUKA_MINI)) { true },
        )
        assertEquals(
            "Route deviation >45 cm (46 cm, edge 3)",
            ReturnDrift.failure(0.46, 2, false, p, null, maxDeviationM = TrackingTolerance.routeDeviationM(RobotProfile.YUKA_MINI)) { true },
        )
    }
}

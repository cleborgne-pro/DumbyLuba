package fr.luba.poc.simulation

import fr.luba.poc.i18n.I18n
import fr.luba.poc.map.Point
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A Yuka mini was stopped 11 cm off a 10 cm dock exit corridor (front casters, rear drive). */
class TrackingToleranceTest {
    @Before fun english() { I18n.override = "en" }
    @After fun reset() { TrackingTolerance.use(null); I18n.override = null }

    private fun exitAt(lateral: Double): Result<DockExit.Step> {
        val exit = DockExit(Point(0.0, 0.0), Point(2.0, 0.0))
        exit.step(Point(0.0, 0.0), 0.0)
        exit.step(Point(1.05, 0.0), 0.0)   // clear of the dock, straight along the axis
        return runCatching { exit.step(Point(1.5, lateral), 0.0) }
    }

    @Test fun `LUBA 2 keeps the 10 cm dock exit corridor`() {
        TrackingTolerance.use("Luba-VSDEMO01")
        assertEquals("Deviation from the exit corridor >10 cm (11 cm)", exitAt(0.11).exceptionOrNull()?.message)
    }

    @Test fun `Yuka mini accepts 11 cm at the dock exit, stops beyond 15 cm`() {
        TrackingTolerance.use("Yuka-MNDEMO01")
        assertTrue(exitAt(0.11).isSuccess)
        assertEquals("Deviation from the exit corridor >15 cm (16 cm)", exitAt(0.16).exceptionOrNull()?.message)
    }

    @Test fun `route deviation limit 30 cm, 45 cm for the Yuka mini`() {
        val p = Point(0.0, 0.0)
        TrackingTolerance.use("Luba-VSDEMO01")
        assertEquals("Route deviation >30 cm (35 cm, edge 3)", ReturnDrift.failure(0.35, 2, false, p, null) { true })
        TrackingTolerance.use("Yuka-MNDEMO01")
        assertNull(ReturnDrift.failure(0.35, 2, false, p, null) { true })
        assertEquals("Route deviation >45 cm (46 cm, edge 3)", ReturnDrift.failure(0.46, 2, false, p, null) { true })
    }
}

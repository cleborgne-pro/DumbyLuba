package fr.luba.poc.map

import fr.luba.poc.simulation.MapBase
import org.junit.Assert.assertEquals
import org.junit.Test

/** A robot on its dock publishing a stored pose while its exits leave along the base axis (140°). */
class DockedHeadingTest {
    private val base = MapBase(Point(2.0, 3.0), "Test", entryHeadingDegrees = 320.0)

    @Test fun onTheDockTheRobotIsDrawnAlongTheExitLine() =
        assertEquals(140.0, DockedHeading.shown(173.5, Point(2.02, 2.98), chargeState = 1, base = base)!!, 1e-9)

    @Test fun offTheDockOrNotChargingTheReportedHeadingIsKept() {
        assertEquals(173.5, DockedHeading.shown(173.5, Point(2.02, 2.98), chargeState = 0, base = base)!!, 1e-9)
        assertEquals(173.5, DockedHeading.shown(173.5, Point(2.02, 2.98), chargeState = null, base = base)!!, 1e-9)
        assertEquals(150.0, DockedHeading.shown(150.0, Point(1.2, 3.7), chargeState = 1, base = base)!!, 1e-9)
        assertEquals(173.5, DockedHeading.shown(173.5, Point(2.02, 2.98), chargeState = 1, base = base.copy(entryHeadingDegrees = null))!!, 1e-9)
    }
}

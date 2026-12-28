package fr.luba.poc.map

import fr.luba.poc.simulation.MowRange
import fr.luba.poc.simulation.SimEdge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Part of the route" preview segments and start/stop markers ([RangePreview]). */
class RangePreviewTest {
    private val p = ::Point

    /** Two 10 m passes joined by a 1 m blades-off link, the second one in two segments. */
    private val paths = listOf(listOf(p(0.0, 0.0), p(10.0, 0.0)), listOf(p(10.0, 1.0), p(4.0, 1.0), p(0.0, 1.0)))
    private val edges = listOf(
        SimEdge(p(0.0, 0.0), p(10.0, 0.0), true),
        SimEdge(p(10.0, 0.0), p(10.0, 1.0), false, bladesOn = false),
        SimEdge(p(10.0, 1.0), p(4.0, 1.0), true),
        SimEdge(p(4.0, 1.0), p(0.0, 1.0), true),
    )

    @Test fun leftOutPartsAndMarkersMatchTheMowedPart() {
        val range = MowRange(25.0, 75.0)
        val view = requireNotNull(RangePreview.of(paths, range))
        assertEquals(listOf(listOf(p(0.0, 0.0), p(5.0, 0.0))), view.before)
        assertEquals(listOf(listOf(p(5.0, 1.0), p(4.0, 1.0), p(0.0, 1.0))), view.after)
        assertEquals(25, view.startPercent)
        assertEquals(75, view.stopPercent)
        val span = requireNotNull(range.span(edges))
        assertEquals(0.0, view.start.distance(span.from.point ?: edges[span.from.edge].a), 1e-9)
        assertEquals(0.0, view.stop.distance(span.to.point ?: edges[span.to.edge].a), 1e-9)
    }

    @Test fun wholeRouteOrStopAtTheEndLeaveNothingAfter() {
        assertNull(RangePreview.of(paths, MowRange()))
        val tail = requireNotNull(RangePreview.of(paths, MowRange(50.0, 100.0)))
        assertTrue(tail.after.isEmpty())
        assertEquals(listOf(listOf(p(0.0, 0.0), p(10.0, 0.0))), tail.before)
        val span = requireNotNull(MowRange(50.0, 100.0).span(edges))
        assertEquals(0.0, tail.start.distance(span.from.point ?: edges[span.from.edge].a), 1e-9)
    }
}

package fr.luba.poc.simulation

import fr.luba.poc.map.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** In Sweep, missing mowing bits is preferable to pivots ([SweepJoins]). */
class SweepJoinsTest {
    private val a = listOf(Point(0.0, 0.0), Point(10.0, 0.0))
    private val b = listOf(Point(10.0, 0.2), Point(0.0, 0.2))
    private val c = listOf(Point(10.0, 2.0), Point(0.0, 2.0))

    @Test fun reachablePathsAreKeptAsPlanned() {
        val r = SweepJoins.arrange(listOf(a, b, c)) { _, _, _, _ -> true }
        assertEquals(listOf(a, b, c), r.paths)
        assertEquals(listOf(0, 1, 2), r.indices)
        assertEquals(0.0, r.skippedM + r.shortenedM, 1e-9)
        assertEquals(0, r.pivotLinks)
        assertTrue(r.omittedPaths.isEmpty())
    }

    @Test fun aPathOnlyReachableByAPivotIsLeftOutForTheNextOne() {
        // From a's end, only c can be met by a rolling curve (b is 20 cm aside, the wrong way).
        val r = SweepJoins.arrange(listOf(a, b, c)) { from, _, to, _ -> !(from == a.last() && to.y < 1.0) }
        assertEquals(listOf(0, 2), r.indices)
        assertEquals(10.0, r.skippedM, 1e-9)
        assertEquals(0, r.pivotLinks)
        assertEquals(listOf(b), r.omittedPaths)
    }

    @Test fun thePreviousPassEndsEarlyWhenThereIsNoRoomAheadOfIt() {
        // Only from at least 1 m before a's end is there room to curve.
        val r = SweepJoins.arrange(listOf(a, b)) { from, _, _, _ -> from.x <= 9.0 + 1e-9 }
        assertEquals(2, r.paths.size)
        assertEquals(9.0, r.paths[0].last().x, 1e-9)
        assertTrue(r.shortenedM >= 1.0 - 1e-9)
        assertEquals(0, r.pivotLinks)
        assertEquals(listOf(listOf(Point(9.0, 0.0), Point(10.0, 0.0))), r.omittedPaths)
    }

    @Test fun enteringAPassLateRecordsTheTrimmedHead() {
        // Only entering b at least 0.6 m along it (x <= 9.4) is allowed.
        val r = SweepJoins.arrange(listOf(a, b)) { _, _, to, _ -> to.x <= 9.4 + 1e-9 }
        assertEquals(2, r.paths.size)
        assertEquals(9.4, r.paths[1].first().x, 1e-9)
        assertEquals(0.6, r.shortenedM, 1e-9)
        assertEquals(0, r.pivotLinks)
        assertEquals(listOf(listOf(Point(10.0, 0.2), Point(9.4, 0.2))), r.omittedPaths)
    }

    @Test fun nothingReachableKeepsThePlannedPathAsTheLastResort() {
        val r = SweepJoins.arrange(listOf(a, b)) { _, _, _, _ -> false }
        assertEquals(listOf(a, b), r.paths)
        assertEquals(1, r.pivotLinks)
        assertTrue(r.omittedPaths.isEmpty())
    }
}

package fr.luba.poc.history

import fr.luba.poc.map.MapShape
import fr.luba.poc.map.Point
import fr.luba.poc.map.RobotMap
import kotlin.math.ceil
import org.junit.Assert.*
import org.junit.Test

/** Real coverage of the map layer: accumulated over the mowings of a zone until a mowing goes to the end. */
class CumulativeCoverageTest {
    private fun rect(id: Long, x0: Double, y0: Double, x1: Double, y1: Double, type: Int = 0) =
        MapShape(id, type, listOf(Point(x0, y0), Point(x1, y0), Point(x1, y1), Point(x0, y1)), "Z$id")

    private val lawn = rect(1, 0.0, 0.0, 10.0, 6.0)
    private val back = rect(2, 12.0, 0.0, 16.0, 6.0)
    private val map = RobotMap(listOf(lawn, back), true, "test")
    private var clock = 0L

    /** Blades-on stripes every 0.35 m over [x0, x1] × [0.2, 5.8], one position every 10 cm and every second. */
    private fun mow(x0: Double, x1: Double): List<TrackSample> {
        val corners = mutableListOf<Point>()
        var y = 0.2; var right = true
        while (y <= 5.8 + 1e-9) {
            corners += if (right) listOf(Point(x0, y), Point(x1, y)) else listOf(Point(x1, y), Point(x0, y))
            right = !right; y += 0.35
        }
        val out = mutableListOf<TrackSample>()
        corners.zipWithNext().forEach { (a, b) ->
            val n = ceil(a.distance(b) / 0.1).toInt().coerceAtLeast(1)
            for (i in (if (out.isEmpty()) 0 else 1)..n)
                out += TrackSample(clock, a.x + (b.x - a.x) * i / n, a.y + (b.y - a.y) * i / n, 0.0, TrackPhase.CUTTING).also { clock += 1_000 }
        }
        clock += 3_600_000
        return out
    }

    private fun run(zones: List<Long>, samples: List<TrackSample>, complete: Boolean) = CoverageRun(zones, samples, complete)

    @Test fun interruptedMowingsAddUp() {
        val c = CumulativeCoverage.of(map, sequenceOf(run(listOf(1L), mow(0.2, 5.0), complete = false),
            run(listOf(1L), mow(5.0, 9.8), complete = false))).snapshot()!!
        assertTrue("Covered ${c.fraction}", c.fraction > 0.97)
        assertTrue("Gaps ${c.gaps()}", c.gaps().isEmpty())
    }

    @Test fun aMowingAfterACompleteOneStartsTheZoneAfresh() {
        val c = CumulativeCoverage.of(map, sequenceOf(run(listOf(1L), mow(0.2, 9.8), complete = true),
            run(listOf(1L), mow(0.2, 5.0), complete = false))).snapshot()!!
        assertEquals(0.5, c.fraction, 0.05)
        assertFalse(c.coveredAt(Point(8.0, 3.0)))
    }

    @Test fun eachZoneKeepsItsOwnCycle() {
        val c = CumulativeCoverage.of(map, sequenceOf(run(listOf(1L), mow(0.2, 9.8), complete = true),
            run(listOf(2L), mow(12.2, 15.8), complete = true))).snapshot()!!
        assertEquals(listOf(1L, 2L), c.zones.map { it.id })
        assertTrue(c.zones.all { it.fraction > 0.97 })
    }

    @Test fun onlyZonesMowedInTheirCycleAreMeasured() {
        val coverage = CumulativeCoverage(map)
        assertNull(coverage.snapshot())
        coverage.begin(listOf(2L))
        mow(12.2, 14.0).forEach(coverage::add)
        val c = coverage.snapshot()!!
        // The lawn, never mowed, is neither measured nor a gap.
        assertEquals(listOf(2L), c.zones.map { it.id })
        assertEquals(24.0, c.areaM2, 0.5)
        assertTrue(c.gaps().all { it.zoneId == 2L })
    }

    @Test fun aFinishingPassAddsToTheCompletedZones() {
        val coverage = CumulativeCoverage.of(map, sequenceOf(run(listOf(1L), mow(0.2, 5.0), complete = true)))
        // Temporary zones of the finishing pass: not zones of the map, they reset nothing.
        coverage.begin(listOf(1_000_001L))
        mow(5.0, 9.8).forEach(coverage::add)
        coverage.end(complete = true)
        assertTrue(coverage.taskZones.isEmpty())
        val c = coverage.snapshot()!!
        assertTrue("Covered ${c.fraction}", c.fraction > 0.97)
        assertEquals(c.fraction, CoverageView("t", c, running = false, coverage.taskZones).taskFraction, 1e-9)
    }

    @Test fun absorbingTheHistoryEqualsReplayingIt() {
        val first = run(listOf(1L), mow(0.2, 9.8), complete = true)
        val second = run(listOf(2L), mow(12.2, 14.0), complete = false)
        val third = mow(0.2, 5.0) + mow(14.0, 15.8)
        val replayed = CumulativeCoverage.of(map, sequenceOf(first, second, run(listOf(1L, 2L), third, complete = false))).snapshot()!!
        // A mowing started before the history is read back: the lawn completed before restarts, the back adds up.
        val live = CumulativeCoverage(map)
        live.begin(listOf(1L, 2L))
        third.forEach(live::add)
        live.absorb(CumulativeCoverage.of(map, sequenceOf(first, second)))
        val c = live.snapshot()!!
        assertEquals(replayed.zone(1L)!!.coveredM2, c.zone(1L)!!.coveredM2, 0.05)
        assertEquals(replayed.zone(2L)!!.coveredM2, c.zone(2L)!!.coveredM2, 0.05)
        assertEquals(0.5, c.zone(1L)!!.fraction, 0.05)
        assertTrue(c.zone(2L)!!.fraction > 0.97)
    }

    @Test fun anotherMapIsNotAbsorbed() {
        val moved = RobotMap(listOf(rect(1, 0.0, 0.0, 11.0, 6.0), back), true, "test")
        val live = CumulativeCoverage(moved)
        assertFalse(live.sameZones(map))
        live.begin(listOf(2L))
        live.absorb(CumulativeCoverage.of(map, sequenceOf(run(listOf(1L), mow(0.2, 9.8), complete = false))))
        assertEquals(listOf(2L), live.snapshot()!!.zones.map { it.id })
    }

    @Test fun liveShareCountsTheZonesOfTheMowing() {
        val coverage = CumulativeCoverage.of(map, sequenceOf(run(listOf(1L), mow(0.2, 9.8), complete = false)))
        coverage.begin(listOf(2L))
        mow(12.2, 14.0).forEach(coverage::add)
        val view = CoverageView("t", coverage.snapshot()!!, running = true, coverage.taskZones)
        assertEquals(0.5, view.taskFraction, 0.06)
        assertTrue(view.coverage.fraction > view.taskFraction)
    }
}

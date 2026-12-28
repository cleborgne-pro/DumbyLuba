package fr.luba.poc.autonomy

import fr.luba.poc.simulation.SmartResume
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnStartTest {
    @Test fun rotationRampsUpFromStandstillWithoutRaisingSmallCommands() {
        assertEquals(-150, TurnStart.limit(-450, 0))
        assertEquals(300, TurnStart.limit(450, 400))
        assertEquals(-450, TurnStart.limit(-450, 800))
        assertEquals(450, TurnStart.limit(450, 1_500))
        assertEquals(40, TurnStart.limit(40, 0))
        assertEquals(-40, TurnStart.limit(-40, 0))
        assertEquals(0, TurnStart.limit(0, 0))
        assertEquals(-450, TurnStart.limit(-450, -10))
    }

    @Test fun spinThatDoesNotTurnRetriesTwiceThenReportsBlocked() {
        val stall = PivotStall()
        var t = 0L
        val verdicts = mutableListOf<Pair<Long, PivotStall.Verdict>>()
        while (t <= 20_000L) {
            val v = stall.update(t, 0, -200, 168.4)
            if (v != PivotStall.Verdict.TURNING) verdicts += t to v
            if (v == PivotStall.Verdict.BLOCKED) break
            t += 200
        }
        assertEquals(listOf(PivotStall.Verdict.RETRY, PivotStall.Verdict.RETRY, PivotStall.Verdict.BLOCKED), verdicts.map { it.second })
        assertTrue("first retry at ${verdicts[0].first} ms", verdicts[0].first in TurnStart.STALL_MS..TurnStart.STALL_MS + 400)
        assertTrue("blocked at ${verdicts[2].first} ms", verdicts[2].first in 3 * TurnStart.STALL_MS..3 * TurnStart.STALL_MS + 1000)
        assertTrue(SmartResume.blockage(TurnStart.blocked(1)))
        // Turning normally (including across 360° -> 0°) or driving never trips it.
        val turning = PivotStall()
        assertFalse((0..100).any { i -> turning.update(i * 200L, 0, 300, (355.0 + i * 3) % 360) != PivotStall.Verdict.TURNING })
        val driving = PivotStall()
        assertFalse((0..100).any { i -> driving.update(i * 200L, 120, 0, 90.0) != PivotStall.Verdict.TURNING })
    }

    @Test fun spinThatTurnsAfterARetryOrDrivesForwardsResetsRetries() {
        val stall = PivotStall()
        var t = 0L
        while (stall.update(t, 0, -200, 90.0) != PivotStall.Verdict.RETRY) t += 200
        assertEquals(1, stall.retried)
        t += 200
        stall.update(t, 0, -200, 90.0)
        t += 200
        stall.update(t, 0, -200, 70.0)
        assertEquals(0, stall.retried)

        while (stall.update(t, 0, -200, 70.0) != PivotStall.Verdict.RETRY) t += 200
        assertEquals(1, stall.retried)
        t += 200
        stall.update(t, 100, 0, 70.0)
        assertEquals(0, stall.retried)
    }
}

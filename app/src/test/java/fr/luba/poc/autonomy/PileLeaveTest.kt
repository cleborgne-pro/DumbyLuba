package fr.luba.poc.autonomy

import fr.luba.poc.autonomy.PileLeave.Step
import fr.luba.poc.map.Point
import org.junit.Assert.assertEquals
import org.junit.Test

class PileLeaveTest {
    private val dock = Point(-1.0, -1.85)

    @Test
    fun aRobotThatMovesNeverNeedsIt() {
        val p = PileLeave()
        assertEquals(Step.APP, p.step(0, dock, dock, 0, true))
        assertEquals(Step.APP, p.step(5000, Point(-1.2, -1.8), dock, 0, true))
    }

    @Test
    fun notChargingTheAppKeepsDriving() {
        assertEquals(Step.APP, PileLeave().step(5000, dock, dock, 0, false))
    }

    @Test
    fun neverRequestedWithAProtectionActive() {
        val p = PileLeave()
        assertEquals(Step.APP, p.step(5000, dock, dock, 0, true, selfCheckOk = false))
        assertEquals(Step.SEND, p.step(5200, dock, dock, 0, true, selfCheckOk = true))
    }

    /** Field case: charging at 89 %, the robot ignored the exit commands. */
    @Test
    fun aChargingRobotThatIgnoresTheExitGetsTheFirmwareLeave() {
        val p = PileLeave()
        assertEquals(Step.APP, p.step(2900, dock, dock, 0, true))
        assertEquals(Step.SEND, p.step(3000, dock, dock, 0, true))
        // Firmware drives it off, contact lost, then still.
        assertEquals(Step.WAIT, p.step(4000, dock, dock, 0, true))
        assertEquals(Step.WAIT, p.step(5000, Point(-1.3, -1.78), dock, 0, false))
        assertEquals(Step.WAIT, p.step(6000, Point(-1.5, -1.72), dock, 0, false))
        assertEquals(Step.WAIT, p.step(7000, Point(-1.5, -1.72), dock, 0, false))
        assertEquals(Step.DONE, p.step(7600, Point(-1.505, -1.72), dock, 0, false))
        assertEquals(Step.APP, p.step(7800, Point(-1.505, -1.72), dock, 0, false))
    }

    @Test
    fun itIsSentOnlyOnceAndBounded() {
        val p = PileLeave()
        assertEquals(Step.SEND, p.step(3000, dock, dock, 0, true))
        assertEquals(Step.WAIT, p.step(3200, dock, dock, 0, true))
        assertEquals(Step.TIMEOUT, p.step(3000 + PileLeave.TIMEOUT_MS + 1, dock, dock, 0, true))
        val far = PileLeave()
        assertEquals(Step.SEND, far.step(3000, dock, dock, 0, true))
        assertEquals(Step.TOO_FAR, far.step(4000, Point(dock.x - 1.6, dock.y), dock, 0, false))
    }
}

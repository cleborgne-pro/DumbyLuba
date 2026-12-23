package fr.luba.poc.ble

import fr.luba.poc.alerts.AlertKind
import fr.luba.poc.map.Point
import fr.luba.poc.simulation.RoutePhase
import fr.luba.poc.simulation.SmartFeatures
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Brief lift during a mowing with "Resume after a brief lift" on ([fr.luba.poc.diagnostics.LiftResume]): the robot
 * stops, then once level and still the lifted place is deferred to the end of the mowing and the mowing goes on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RobotBleLiftResumeTest {
    private val bench = RobotBench(Point(5.0, 4.0), 0.0)
    private val seen = linkedSetOf<String>()

    @Before fun liftResumeOn() { SmartFeatures.set(SmartFeatures.flow.value.copy(liftResume = true)) }
    @After fun tearDown() {
        SmartFeatures.set(SmartFeatures.flow.value.copy(liftResume = false))
        bench.close()
    }

    private fun watch() {
        bench.sim.onTick = {
            bench.newEvents().forEach { e ->
                if (Regex("oulèvement|soulevé|reporté|abandonn|Reprise|reprise").containsMatchIn(e)) seen += e
            }
        }
    }

    private fun seen(text: String) = seen.count { it.contains(text) }

    private fun lift() {
        bench.sim.selfCheck = 14
        bench.sim.injectError(2801)
        bench.until(30_000, "lift stop") { !bench.state.robotRoute.running }
        assertTrue(bench.dump(), bench.state.robotRoute.status.contains("2801"))
        // Put back down a few seconds later.
        bench.advance(3_000)
        bench.sim.selfCheck = 0
    }

    @Test(timeout = 900_000)
    fun `brief lift, place deferred to the end, mowing resumed on its own and finished`() {
        bench.mowingUnderway()
        watch()
        bench.advance(20_000)
        lift()
        bench.until(60_000, "automatic resume") { bench.state.robotRoute.running }
        assertTrue(seen.joinToString("\n"), seen("reportés en fin de tonte") > 0)
        assertTrue(bench.state.missionCheckpoint?.deferred.orEmpty().isNotEmpty())
        bench.until(60 * 60_000, "end of mowing") { !bench.state.robotRoute.running }
        assertEquals(seen.joinToString("\n") + "\n" + bench.dump(), RoutePhase.COMPLETE, bench.state.robotRoute.phase)
    }

    @Test(timeout = 900_000)
    fun `lifted again before getting away from the place, left to the user`() {
        bench.mowingUnderway()
        watch()
        bench.advance(20_000)
        lift()
        bench.until(60_000, "automatic resume") { bench.state.robotRoute.running }
        // Lifted again right away, still at the same place.
        lift()
        bench.advance(60_000)
        assertFalse(bench.dump(), bench.state.robotRoute.running)
        assertTrue(bench.alerted(AlertKind.RESUME_FAILED))
    }

    @Test(timeout = 900_000)
    fun `STOP while waiting for the robot to settle cancels the automatic resume`() {
        bench.mowingUnderway()
        watch()
        bench.advance(20_000)
        bench.sim.selfCheck = 14
        bench.sim.injectError(2801)
        bench.until(30_000, "lift stop") { !bench.state.robotRoute.running }
        bench.ble.stop()
        bench.sim.selfCheck = 0
        bench.advance(60_000)
        assertFalse(bench.state.robotRoute.running)
        assertTrue(seen.joinToString("\n"), seen("annulée") > 0)
    }
}

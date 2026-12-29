package fr.luba.poc.autonomy

import fr.luba.poc.map.Point
import fr.luba.poc.obstacles.RobotProfile
import fr.luba.poc.simulation.SimEdge
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Station exit taken over by the firmware's leave-dock ([PileLeave]), then back to the app. Field case: the firmware left
 * the robot 1.27 m from its dock, turned about 90° away from the exit line; the app's straight exit drove on that way and
 * was stopped 28 cm outside the corridor.
 */
class DockLeaveHandoverTest {
    private val base = Point(0.0, 0.0)
    private val approach = Point(1.5, 0.0)
    private val exitPath = listOf(SimEdge(base, approach, false))

    private fun spec(dockExit: Boolean) = LegSpec(legId = 7, routeId = 1, from = 0, cutting = false, shown = false, watchBattery = false,
        departure = dockExit, lastArrivalM = null, heightMm = 60, speedPercent = 40, returnPercent = 20, baseApproach = if (dockExit) approach else null,
        guardId = -1, physicalGuardId = -1, calibration = null, obstacles = emptyList(), sampling = false, dockExit = dockExit)

    private fun docked() = SimulatedRobotEnv(base, 0.0, battery = 89).also { it.dock = base; it.ignoresMotionWhileCharging = true }
    private fun run(env: SimulatedRobotEnv, spec: LegSpec, path: List<SimEdge>, profile: RobotProfile = RobotProfile.YUKA_MINI) =
        runBlocking { LegRunner(env, spec, path, null, null, profile).run() }
    private fun SimulatedRobotEnv.leaves() = sent.count { it == "ROUTE_DOCK_LEAVE_PILE" }

    @Test fun robotTurnedAwayByTheFirmwareIsBroughtToTheLinkPoint() {
        for (profile in listOf(RobotProfile.YUKA_MINI, RobotProfile.LUBA2)) for (turn in listOf(-92.0, 92.0, 0.0, 180.0)) {
            val env = docked().also { it.firmwareLeaveM = 1.15; it.firmwareLeaveTurn = turn }
            val result = run(env, spec(dockExit = true), exitPath, profile)
            assertEquals("turned $turn°: ${result.text}", LegOutcome.DONE, result.outcome)
            assertEquals("whole exit reported done", exitPath.size, result.index)
            assertEquals("asked once", 1, env.leaves())
            assertTrue("turned $turn°: ends at ${env.position}", env.position.distance(approach) < 0.25)
            assertTrue("bumper watched once off the dock", "ROUTE_MANUAL_MODE" in env.sent)
        }
    }

    @Test fun nextToTheLinkPointTheRouteTakesOverWithoutAnotherMove() {
        val env = docked().also { it.firmwareLeaveM = 1.38 }
        val result = run(env, spec(dockExit = true), exitPath)
        assertEquals(result.text, LegOutcome.DONE, result.outcome)
        val after = env.sent.dropWhile { it != "ROUTE_DOCK_LEAVE_PILE" }
        assertTrue("no move after the firmware's: $after", after.none { it.startsWith("ROUTE_MOVE") || it.startsWith("ROUTE_DOCK_EXIT #") })
    }

    @Test fun theRouteStartsFromWhereTheExitEnded() {
        for (metres in listOf(1.1, 1.27, 1.38)) {
            val env = docked().also { it.firmwareLeaveM = metres }
            assertEquals(LegOutcome.DONE, run(env, spec(dockExit = true), exitPath).outcome)
            val route = listOf(SimEdge(approach, Point(1.5, 4.0), false))
            val result = run(env, spec(dockExit = false), route)
            assertEquals("left $metres m from the dock: ${result.text}", LegOutcome.DONE, result.outcome)
        }
    }

    @Test fun protectionWhileTheFirmwareHasLeftStopsTheExit() {
        val env = docked()
        env.onTick = { if (it.leaves() == 1 && it.position.distance(base) > 1.2) it.selfCheck = 25L }
        assertEquals(LegOutcome.FAILED, run(env, spec(dockExit = true), exitPath).outcome)
    }

    @Test fun aRobotThatAnswersLeavesOnItsOwnAsBefore() {
        val env = docked().also { it.ignoresMotionWhileCharging = false }
        val result = run(env, spec(dockExit = true), exitPath)
        assertEquals(result.text, LegOutcome.DONE, result.outcome)
        assertEquals(0, env.leaves())
        assertTrue("no tracking during a straight exit", env.sent.none { it.startsWith("ROUTE_MOVE") })
    }
}

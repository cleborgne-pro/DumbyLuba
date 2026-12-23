package fr.luba.poc.ble

import fr.luba.poc.map.Point
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The STOP of a stop request is always written ([StopSequence], audit of 2026-11-05): after a failed GATT write,
 * behind a purge by an activity, ahead of any motion setpoint sent meanwhile, and when the stop interrupts a route
 * waiting for a robot protection to clear.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RobotBleStopPathTest {
    private val bench = RobotBench(Point(5.0, 4.0), 0.0)
    @After fun tearDown() = bench.close()

    @Test fun `GATT write error while mowing, blades OFF then STOP still written before the link closes`() {
        bench.mowingUnderway()
        assertTrue(bench.sim.bladesOn)
        val since = bench.now
        // The link stays up but every write is now reported failed: the failure must not leave the STOP unwritten.
        bench.link.writeStatus = 133
        bench.until(5000, "link closed") { bench.state.connection == ConnectionState.Disconnected || bench.links.size > 1 }
        val labels = bench.labelsSince(since)
        val off = labels.indexOf("blades-off")
        assertTrue(labels.toString(), off >= 0 && labels.indexOf("stop") > off)
        assertTrue(labels.toString(), labels.drop(off).none { it.startsWith("move") || it == "blades-on" })
    }

    @Test fun `a purge right after a stop keeps its STOP, and the next stop of the connection still stops`() {
        bench.connect()
        bench.link.writeLatencyMs = 400
        bench.ble.send(bench.ble.commands.sync(), "TEST_SYNC")
        val since = bench.now
        bench.ble.requestStop(false, "Arrêt d'essai")
        // An activity purging its own commands while the STOP waits behind the write in flight.
        bench.ble.purgeQueuedCommands()
        bench.until(3000, "STOP written") { "stop" in bench.labelsSince(since) }
        bench.until(3000, "STOP confirmed") { !bench.ble.stopPending }
        val again = bench.now
        bench.ble.requestStop(false, "Deuxième arrêt")
        bench.until(3000, "second STOP written") { "stop" in bench.labelsSince(again) }
    }

    @Test fun `a motion setpoint sent while the STOP waits to be written is refused`() {
        bench.connect()
        bench.link.writeLatencyMs = 400
        bench.ble.send(bench.ble.commands.sync(), "TEST_SYNC")
        val since = bench.now
        bench.ble.requestStop(false, "Arrêt d'essai")
        bench.ble.send(bench.ble.commands.movement(100, 0), "TEST_MOVE")
        bench.advance(2000)
        val labels = bench.labelsSince(since)
        assertTrue(labels.toString(), "stop" in labels && labels.none { it.startsWith("move") })
        assertTrue(bench.dump(), bench.state.events.any { it.contains("un STOP attend d'être écrit") })
        assertEquals(0.0, bench.sim.speed, 0.005)
    }

    @Test fun `STOP while the route waits for a robot protection to clear is written and closes the link`() {
        bench.mowingUnderway()
        // Protection the robot clears by itself: the route stops and waits up to 30 s ([fr.luba.poc.simulation.ProtectionPause]).
        bench.sim.selfCheck = 3
        bench.until(20_000, "protection pause") { bench.state.events.any { it.contains("attente de sa levée") } }
        val since = bench.now
        bench.ble.stop()
        bench.until(4000, "link closed") { bench.state.connection == ConnectionState.Disconnected }
        val labels = bench.labelsSince(since)
        assertTrue(labels.toString(), "stop" in labels)
        assertFalse(bench.dump(), bench.state.events.any { it.contains("Trajet interrompu") })
    }

    @Test fun `blade OFF purge keeps a STOP already waiting in the queue`() {
        bench.connect()
        bench.link.writeLatencyMs = 400
        bench.ble.send(bench.ble.commands.sync(), "TEST_SYNC")
        val since = bench.now
        bench.ble.requestStop(false, "Test stop")
        bench.ble.prepareBladeStop(60)
        bench.until(3000, "STOP written") { "stop" in bench.labelsSince(since) }
        bench.until(3000, "STOP confirmed") { !bench.ble.stopPending }
        val again = bench.now
        bench.ble.requestStop(false, "Second stop")
        bench.until(3000, "second STOP written") { "stop" in bench.labelsSince(again) }
    }

    @Test fun `pause stops blades and robot, keeps the link up and preserves the checkpoint`() {
        bench.mowingUnderway()
        assertTrue(bench.sim.bladesOn)
        val since = bench.now
        bench.ble.pause()
        bench.until(3000, "paused") { !bench.state.robotRoute.running && !bench.sim.bladesOn && !bench.ble.stopPending }
        val labels = bench.labelsSince(since)
        assertTrue(labels.toString(), "blades-off" in labels && "stop" in labels)
        assertTrue(bench.dump(), bench.state.ready)
        assertEquals("Mise en pause par l'utilisateur", bench.state.missionCheckpoint?.interruption)
        assertTrue(bench.dump(), bench.ble.localAlerts.value.entries.isEmpty())
    }
}

package fr.luba.poc.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The STOP queued by a stop request survives purges until it is written, and holds back any motion setpoint. */
class StopSequenceTest {
    private fun write(batch: Long, label: String = "SYNC", finalStop: Boolean = false, stop: Boolean = false) =
        RobotBle.Operation.Write(byteArrayOf(1), label, batch, finalStop, queuedAt = 0L, stopSequence = stop)

    @Test fun `a purge keeps the message being written and the stop sequence, nothing else`() {
        val queue = mutableListOf(write(1), write(2, "MOVE"), write(3, "BLADES_OFF", stop = true),
            write(4, "STOP", finalStop = true, stop = true), RobotBle.Operation.Rssi, write(5, "MOVE"))
        queue.retainAll { StopSequence.keeps(it, activeBatch = 1) }
        assertEquals(listOf("SYNC", "BLADES_OFF", "STOP"), queue.map { (it as RobotBle.Operation.Write).label })
        val idle = mutableListOf(write(2, "MOVE"), write(4, "STOP", finalStop = true, stop = true))
        idle.retainAll { StopSequence.keeps(it, activeBatch = null) }
        assertEquals(listOf("STOP"), idle.map { (it as RobotBle.Operation.Write).label })
    }

    @Test fun `the final STOP counts as on its way only while it is queued or being written`() {
        val stop = write(4, "STOP", finalStop = true, stop = true)
        assertTrue(StopSequence.queued(listOf(write(1), stop), current = null))
        assertTrue(StopSequence.queued(emptyList(), current = stop))
        // Only BLADES_OFF left: the STOP behind it was lost (purged, failed write), it must be queued again.
        assertFalse(StopSequence.queued(listOf(write(3, "BLADES_OFF", stop = true)), current = write(2)))
        assertFalse(StopSequence.queued(emptyList(), current = RobotBle.Operation.Rssi))
    }

    @Test fun `only a moving setpoint is refused, and only while a STOP is pending`() {
        assertTrue(StopSequence.refuses(true, MotionSetpoints.Setpoint(100, 0)))
        assertTrue(StopSequence.refuses(true, MotionSetpoints.Setpoint(0, -30)))
        assertFalse(StopSequence.refuses(true, MotionSetpoints.Setpoint(0, 0)))
        assertFalse(StopSequence.refuses(true, null))
        assertFalse(StopSequence.refuses(false, MotionSetpoints.Setpoint(100, 0)))
    }

    @Test fun `a stop message marks every frame and flags only the last frame of the STOP`() {
        val frames = listOf(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3))
        val blades = StopSequence.message(frames, "BLADES_OFF", 7, queuedAt = 0L)
        assertTrue(blades.all { it.stopSequence && it.batch == 7L && !it.finalStop })
        val stop = StopSequence.message(frames, "STOP", 8, queuedAt = 0L, final = true)
        assertEquals(listOf(false, false, true), stop.map { it.finalStop })
    }
}

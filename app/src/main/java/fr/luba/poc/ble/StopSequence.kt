package fr.luba.poc.ble

/**
 * Keeps the STOP of [RobotBle.requestStop] in the command queue until it is written.
 *
 * The stop sequence (blades OFF, native return or task cancelled, zero-speed STOP) is queued as frames marked
 * [RobotBle.Operation.Write.stopSequence]. Until its final frame is written ([RobotBle.stopPending]):
 * - a purge by an activity keeps it: purged, the STOP was never written and the pending flag stayed set, so every later
 *   stop request of the connection returned without stopping anything;
 * - a motion setpoint other than zero is refused: queued behind the STOP, it would drive the robot again after it;
 * - a pending STOP whose final frame is no longer queued nor being written (failed or refused write) is queued again by
 *   the next stop request instead of being taken as still on its way.
 */
internal object StopSequence {
    /** Frame kept by a purge: the rest of the message being written ([activeBatch]) or the stop sequence. */
    fun keeps(op: RobotBle.Operation, activeBatch: Long?): Boolean =
        op is RobotBle.Operation.Write && (op.batch == activeBatch || op.stopSequence)

    /** The final zero-speed STOP is still queued or being written. */
    fun queued(queue: Collection<RobotBle.Operation>, current: RobotBle.Operation?): Boolean =
        (current as? RobotBle.Operation.Write)?.finalStop == true || queue.any { (it as? RobotBle.Operation.Write)?.finalStop == true }

    /** Queue operations of one stop-sequence message cut into [frames]; [final]: its last frame is the zero-speed STOP. */
    fun message(frames: List<ByteArray>, label: String, batch: Long, queuedAt: Long, final: Boolean = false): List<RobotBle.Operation.Write> =
        frames.mapIndexed { index, frame -> RobotBle.Operation.Write(frame, label, batch, final && index == frames.lastIndex, queuedAt, stopSequence = true) }

    /** Motion setpoint refused because a STOP waits to be written. */
    fun refuses(stopPending: Boolean, setpoint: MotionSetpoints.Setpoint?): Boolean = stopPending && setpoint?.zero == false
}

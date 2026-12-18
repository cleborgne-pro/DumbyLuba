package fr.luba.poc

import android.os.SystemClock

/**
 * Wall-clock and monotonic time of the business logic, in one place instead of calls to `System.currentTimeMillis()`
 * scattered through the code (audit of 2026-10-30). Production uses the system clocks; a test replaces [wall] and
 * [monotonic] to make time deterministic, then calls [reset] so that the next test starts from the real clocks.
 */
object Clock {
    @Volatile var wall: () -> Long = { System.currentTimeMillis() }
    @Volatile var monotonic: () -> Long = { SystemClock.elapsedRealtime() }

    /**
     * Pilot's clock minus this phone's, set on the gateway from the pilot's pings ([fr.luba.poc.gateway.PilotClock]);
     * 0 on the pilot. In the field the robot dropped every command the gateway built (-2804 "control delayed", no
     * rotation) while the joystick worked: the gateway's clock was 1.4 s behind the pilot's, and the robot keeps the
     * pilot's time.
     */
    @Volatile var commandOffsetMs: Long = 0L

    fun now(): Long = wall()
    fun elapsed(): Long = monotonic()
    /** Timestamp of a command to the robot: the pilot's time, also on the gateway. */
    fun commandNow(): Long = wall() + commandOffsetMs

    /** Restores the real clocks (test tear-down). */
    fun reset() {
        wall = { System.currentTimeMillis() }
        monotonic = { SystemClock.elapsedRealtime() }
        commandOffsetMs = 0L
    }
}

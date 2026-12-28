package fr.luba.poc.gateway

import fr.luba.poc.Clock
import kotlin.math.abs

/**
 * The pilot's wall clock seen from the gateway, carried by its pings ([GatewayProtocol.pilotPing]): commands the
 * gateway builds for the robot use the pilot's time ([Clock.commandOffsetMs]). If a gateway phone without SIM lags
 * behind the pilot by more than a second, the robot can drop its route legs (-2804 "control delayed") while the
 * pilot-stamped joystick keeps working.
 *
 * A ping arrives late by its transit time, which only makes the pilot look behind: the largest offset of the last
 * [WINDOW_MS] (the fastest ping) is kept. Samples outside ±[MAX_OFFSET_MS] are ignored to protect against bogus clocks.
 */
object PilotClock {
    const val WINDOW_MS = 10_000L
    const val MAX_OFFSET_MS = 10 * 60_000L
    private val samples = ArrayDeque<Pair<Long, Long>>()

    /** Ping sent at [pilotTime] (pilot's clock), received now. */
    fun sample(pilotTime: Long, now: Long = Clock.now()) {
        val offset = pilotTime - now
        if (abs(offset) > MAX_OFFSET_MS) return
        synchronized(samples) {
            // Sudden backward or large forward wall-clock jump on the gateway (NTP sync): restart the window.
            if (samples.isNotEmpty() && (now < samples.last().first || now - samples.last().first > WINDOW_MS)) {
                samples.clear()
            }
            samples.addLast(now to offset)
            while (samples.isNotEmpty() && now - samples.first().first > WINDOW_MS) samples.removeFirst()
            Clock.commandOffsetMs = samples.maxOf { it.second }
        }
    }

    fun reset() = synchronized(samples) {
        samples.clear()
        Clock.commandOffsetMs = 0L
    }
}

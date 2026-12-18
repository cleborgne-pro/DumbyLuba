package fr.luba.poc.gateway

import fr.luba.poc.Clock

/**
 * The pilot's clock seen from the gateway, from the time carried by its pings ([GatewayProtocol.pilotPing]): commands
 * the gateway builds for the robot carry the pilot's time ([Clock.commandOffsetMs]). With the gateway's
 * clock 1.4 s behind the pilot's, the robot ignored every route leg (-2804) while the joystick worked; setting the
 * gateway's clock to the pilot's got it moving at once.
 *
 * A ping arrives late by its transit time, which only makes the pilot look behind: the largest offset of the last
 * [WINDOW_MS] (the fastest ping) is kept.
 */
object PilotClock {
    const val WINDOW_MS = 10_000L
    private val samples = ArrayDeque<Pair<Long, Long>>()

    /** Ping sent at [pilotTime] (pilot's clock), received now. */
    fun sample(pilotTime: Long, now: Long = Clock.now()) = synchronized(samples) {
        samples.addLast(now to pilotTime - now)
        while (samples.isNotEmpty() && (now - samples.first().first > WINDOW_MS || samples.first().first > now)) samples.removeFirst()
        Clock.commandOffsetMs = samples.maxOf { it.second }
    }

    fun reset() = synchronized(samples) { samples.clear(); Clock.commandOffsetMs = 0L }
}

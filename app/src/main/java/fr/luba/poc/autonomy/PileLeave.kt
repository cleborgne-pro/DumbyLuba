package fr.luba.poc.autonomy

import fr.luba.poc.map.Point

/**
 * Firmware leave-dock (`todev_one_touch_leave_pile`) as the fallback of the gateway's station exit, for a robot that is
 * still charging and ignores the app's motion commands.
 *
 * Field case (Yuka mini): on its station and charging (89–94 %), it did not move under the exit commands ("Station exit
 * stuck"); fully charged, or off the charging contacts, the same exit drove off. After [AFTER_MS] without the robot
 * starting to move, still on its charging contact and with a nominal self-check, the firmware's own leave-dock is
 * requested once (explicit [fr.luba.poc.protocol.ExternalNavigationPolicy] allowance, `leavePile`). The app then writes
 * nothing and waits for the robot to be off the contact, at least [STARTED_M] from where it stood and still for
 * [SETTLE_MS], before bringing it to the link point with the usual tracking. It must not take longer than [TIMEOUT_MS] nor carry the robot
 * further than [MAX_M].
 */
class PileLeave(
    private val afterMs: Long = AFTER_MS, private val timeoutMs: Long = TIMEOUT_MS,
    private val settleMs: Long = SETTLE_MS, private val maxM: Double = MAX_M,
) {
    enum class Step {
        /** The app drives the exit itself. */
        APP,
        /** Send the firmware leave-dock now. */
        SEND,
        /** Firmware leave-dock under way: write nothing. */
        WAIT,
        /** Firmware leave-dock finished: the app carries on from here. */
        DONE,
        /** Not finished in time. */
        TIMEOUT,
        /** The robot went further than allowed. */
        TOO_FAR,
    }

    private var sentAt = -1L
    private var finished = false
    private var still: Point? = null
    private var stillSince = 0L
    val requested: Boolean get() = sentAt >= 0

    /**
     * [origin]: where the robot stood when the exit started; [waitingSince]: since when the app's commands have been
     * written without the robot moving off [origin]; [charging]: charging contact reported; [selfCheckOk]: robot
     * self-check nominal (the leave-dock is never requested otherwise).
     */
    fun step(now: Long, position: Point, origin: Point, waitingSince: Long, charging: Boolean, selfCheckOk: Boolean = true): Step {
        if (finished) return Step.APP
        if (sentAt < 0) {
            val moved = position.distance(origin) >= STARTED_M
            if (moved || !charging || !selfCheckOk || now - waitingSince < afterMs) return Step.APP
            sentAt = now; still = position; stillSince = now
            return Step.SEND
        }
        if (position.distance(origin) > maxM) return Step.TOO_FAR
        if (now - sentAt > timeoutMs) return Step.TIMEOUT
        val anchor = still
        if (anchor == null || position.distance(anchor) >= STILL_M) { still = position; stillSince = now }
        if (!charging && position.distance(origin) >= STARTED_M && now - stillSince >= settleMs) {
            finished = true
            return Step.DONE
        }
        return Step.WAIT
    }

    companion object {
        const val AFTER_MS = 3000L
        const val TIMEOUT_MS = 20_000L
        const val SETTLE_MS = 1500L
        const val MAX_M = 1.5
        /** Distance from where it stood for the robot to count as having moved. */
        const val STARTED_M = 0.03
        const val STILL_M = 0.02
        /** Distance to the link point under which the route starts straight from where the firmware left the robot. */
        const val NEAR_M = 0.20
        /** Events relayed to the pilot (fields x, y, distanceM, durationMs). */
        const val EVENT = "dock_leave_pile"
    }
}

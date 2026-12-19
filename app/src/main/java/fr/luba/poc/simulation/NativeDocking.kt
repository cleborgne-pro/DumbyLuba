package fr.luba.poc.simulation

import fr.luba.poc.i18n.tr
import kotlin.math.abs

/**
 * Docking of a route handed over to the official Mammotion return (action 5) from the approach point in front of the
 * base. Only the state reports received after the request ([requestedAt], monotonic clock) count: RETURN state (14)
 * expected within [startTimeoutMs], then charge contact (1 or 2). A state leaving RETURN without charge contact within
 * the following [chargeGraceMs], or a wait beyond [dockTimeoutMs], is a failure.
 */
class NativeDocking(
    private val requestedAt: Long,
    private val startTimeoutMs: Long = 15_000,
    private val dockTimeoutMs: Long = 5 * 60_000,
    private val chargeGraceMs: Long = 5_000,
) {
    sealed interface Step {
        data object Waiting : Step
        data object Returning : Step
        data object Docked : Step
        /** [retryable]: the robot gave up or never started (a new request may dock); not after a timeout. */
        data class Failed(val reason: String, val retryable: Boolean = true) : Step
    }

    private var returning = false
    private var leftAt = 0L

    fun observe(now: Long, deviceAt: Long, robotState: Int?, chargeState: Int?): Step {
        val fresh = deviceAt > requestedAt
        if (fresh && chargeState in CHARGING) return Step.Docked
        if (fresh && robotState == RETURNING_STATE) { returning = true; leftAt = 0L }
        else if (returning && fresh) {
            if (leftAt == 0L) leftAt = now
            if (now - leftAt > chargeGraceMs) return Step.Failed(tr("Mammotion docking interrupted (state $robotState) without charge contact",
                "Accostage Mammotion interrompu (état $robotState) sans contact de charge"))
        }
        if (!returning && now - requestedAt > startTimeoutMs) return Step.Failed(tr("Mammotion return not started by the robot (state $robotState)",
            "Retour Mammotion non démarré par le robot (état $robotState)"))
        if (now - requestedAt > dockTimeoutMs) return Step.Failed(tr("Mammotion docking too long: no charge contact within ${dockTimeoutMs / 60_000} min",
            "Accostage Mammotion trop long : aucun contact de charge en ${dockTimeoutMs / 60_000} min"), retryable = false)
        return if (returning) Step.Returning else Step.Waiting
    }

    companion object {
        const val RETURNING_STATE = 14
        /**
         * Requests of the official return before giving up. Seen in the field: the robot wiggled on the spot for 9 s, gave
         * up with -1203 "Recharge has failed", and the mowing was interrupted; the same request from the same spot docked
         * at once a few minutes later. Five earlier docks from that approach point all worked first time.
         */
        const val MAX_ATTEMPTS = 3
        /** Pause before asking again, so the robot has settled after giving up. */
        const val RETRY_PAUSE_MS = 3_000L
        /** A retry only from near the approach point (the robot may have moved a little while trying). */
        const val RETRY_APPROACH_M = 1.0
        /** Robot error "Recharge has failed". */
        const val RECHARGE_FAILED = 1203
        /** Robot clock against the phone's: an error dated within this of the route start may belong to it. */
        private const val CLOCK_TOLERANCE_S = 1L

        /** May a failed attempt be asked again: retryable failure, attempts left, robot still near the approach point. */
        fun retry(failure: Step.Failed, attempt: Int, approachDistanceM: Double?): Boolean =
            failure.retryable && attempt < MAX_ATTEMPTS && approachDistanceM != null && approachDistanceM <= RETRY_APPROACH_M

        /**
         * "Recharge has failed" that must not stop the route: during the docking, the docking watch decides (and retries);
         * dated ([timestamp], Unix s) before the route started ([routeStartedAt], Unix ms), it belongs to an earlier attempt
         * (a -1203 read five minutes late stopped a resumed mowing).
         */
        fun ignoredRouteError(code: Int, timestamp: Long?, routeStartedAt: Long, docking: Boolean): Boolean =
            abs(code) == RECHARGE_FAILED && (docking || predates(timestamp, routeStartedAt))

        private fun predates(timestamp: Long?, sinceMs: Long): Boolean {
            if (timestamp == null || timestamp < 1_000_000_000L || sinceMs <= 0L) return false // robot clock, not a date
            return timestamp < sinceMs / 1000 - CLOCK_TOLERANCE_S
        }
        /** Maximum wait for leaving the return state (14) once the charge contact is reported. */
        const val SETTLE_TIMEOUT_MS = 30_000L

        /**
         * Docking finished on the robot side: the charge contact may come one second before leaving the RETURN state
         * (2026-10-15, 13:59:18 → 13:59:19); the recharge, which requires a station state, waits for that exit.
         */
        fun settled(robotState: Int?): Boolean = robotState != null && robotState != RETURNING_STATE

        /** Official return already in progress or robot already charging (docking requested by the gateway without a pilot). */
        fun inProgress(robotState: Int?, chargeState: Int?): Boolean = robotState == RETURNING_STATE || chargeState in CHARGING
        private val CHARGING = setOf(1, 2)
    }
}

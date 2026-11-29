package fr.luba.poc.diagnostics

import fr.luba.poc.i18n.tr
import fr.luba.poc.map.Point

/**
 * Lifts that should not, or no longer, stop a mowing.
 *
 * Stale lifts: the robot publishes its error history with its own date (Unix seconds). On 2026-11-29 (Yuka Mini 600,
 * Frontyard) four tilts (-1004) arrived right after a resume, robot still, dated 2 to 25 s earlier: they happened
 * while the robot was stopped (unlocked by hand on its buttons) and each one stopped the fresh resume. A lift dated
 * before the tracking started, with the robot not reporting itself lifted now, is logged and ignored.
 *
 * Resume after a brief lift (opt-in, [fr.luba.poc.simulation.SmartFeatureFlags.liftResume]): the same day the lift
 * sensor (-2801) tripped during pivots on uneven ground and the mowing waited for a manual resume each time. Once the
 * robot is level and still for [SETTLE_MS], the mowing resumes on its own, at most [MAX_PER_MISSION] times per mowing
 * and never twice at the same spot ([SAME_SPOT_M]): a lift repeated there is left to the user.
 */
object LiftResume {
    /** Robot self-check "lifted" ([fr.luba.poc.protocol.SelfCheck]). */
    const val LIFTED_SELF_CHECK = 14L
    /** Robot and phone clocks: a lift dated up to this much before the start still counts. */
    const val CLOCK_TOLERANCE_S = 1L
    /** Robot level (not lifted), no new lift and not moved for this long before resuming. */
    const val SETTLE_MS = 10_000L
    /** Movement still allowed while settled (RTK noise of a robot at rest). */
    const val STILL_M = 0.05
    /** Automatic resume abandoned if the robot has not settled after this long. */
    const val WINDOW_MS = 120_000L
    const val MAX_PER_MISSION = 3
    /** A new lift closer than this to an automatically resumed one: the same spot, left to the user. */
    const val SAME_SPOT_M = 1.0

    /** Robot-dated lift ([timestamp], Unix s) earlier than the start of the tracking [sinceMs] (Unix ms). */
    fun predates(timestamp: Long?, sinceMs: Long): Boolean {
        if (timestamp == null || timestamp < 1_000_000_000L || sinceMs <= 0L) return false // robot clock, not a date
        return timestamp < sinceMs / 1000 - CLOCK_TOLERANCE_S
    }

    /** Lift error to ignore: dated before the tracking started while the robot does not report itself lifted now. */
    fun stale(timestamp: Long?, sinceMs: Long, selfCheck: Long?): Boolean =
        selfCheck != LIFTED_SELF_CHECK && predates(timestamp, sinceMs)

    sealed interface Decision {
        data object Resume : Decision
        data class Refuse(val reason: String) : Decision
    }

    /** May a lift at [at] be resumed automatically, given the spots already resumed in this mowing ([resumed])? */
    fun decide(resumed: List<Point>, at: Point?): Decision = when {
        resumed.size >= MAX_PER_MISSION -> Decision.Refuse(tr("$MAX_PER_MISSION automatic resumes already in this mowing", "déjà $MAX_PER_MISSION reprises automatiques dans cette tonte"))
        at == null -> Decision.Refuse(tr("robot position unknown", "position du robot inconnue"))
        resumed.any { it.distance(at) < SAME_SPOT_M } -> Decision.Refuse(tr("lifted again at the same spot", "soulevé de nouveau au même endroit"))
        else -> Decision.Resume
    }

    /** Robot level: not reporting itself lifted. */
    fun level(selfCheck: Long?): Boolean = selfCheck != null && selfCheck != LIFTED_SELF_CHECK
}

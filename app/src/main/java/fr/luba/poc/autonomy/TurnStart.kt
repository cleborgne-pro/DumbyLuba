package fr.luba.poc.autonomy

import fr.luba.poc.i18n.tr
import kotlin.math.abs
import kotlin.math.sign

/**
 * Progressive angular ramp from standstill and stalled-pivot detection.
 *
 * Starting a spin on the spot progressively over [RAMP_MS] avoids slamming straight into full rotation speed; if a
 * pure pivot turns less than [STALL_DEGREES] in [STALL_MS], it is stopped and retried up to [STALL_RETRIES] times
 * before being reported as blocked ([blocked]).
 */
object TurnStart {
    /** Rotation set point at the first command of a range, then raised linearly to the full set point over [RAMP_MS]. */
    const val FIRST_ANGULAR = 150
    const val RAMP_MS = 800L

    /** Spin-on-the-spot stall window, retry count, pause before restarting the ramp, and minimum heading change. */
    const val STALL_MS = 3_000L
    const val STALL_RETRIES = 2
    const val STALL_PAUSE_MS = 400L
    const val STALL_DEGREES = 10.0

    /** Stop reason of a blocked spin on edge [edge] (numbered from 1). */
    fun blocked(edge: Int): String = tr(
        "Turn blocked: no rotation in ${STALL_RETRIES + 1} tries of ${STALL_MS / 1000} s spinning on the spot (edge $edge)",
        "Rotation bloquée : aucune rotation en ${STALL_RETRIES + 1} essais de ${STALL_MS / 1000} s en pivot sur place (arête $edge)",
    )

    /**
     * Rotation set point [angular] [sinceStartMs] after the first motion command of a range: progressive from
     * [FIRST_ANGULAR] over [RAMP_MS]. Sign kept; never above the requested magnitude.
     */
    fun limit(angular: Int, sinceStartMs: Long): Int {
        if (angular == 0 || sinceStartMs < 0 || sinceStartMs >= RAMP_MS) return angular
        val magnitude = abs(angular)
        val ramp = FIRST_ANGULAR + ((maxOf(FIRST_ANGULAR, magnitude) - FIRST_ANGULAR) * sinceStartMs / RAMP_MS).toInt()
        return sign(angular.toDouble()).toInt() * minOf(magnitude, ramp)
    }
}

/**
 * Detects a spin on the spot that does not rotate: linear == 0, angular != 0, and heading moves less than
 * [minDegrees] over [windowMs]. Retries [retries] times before reporting [Verdict.BLOCKED].
 */
class PivotStall(
    private val windowMs: Long = TurnStart.STALL_MS,
    private val minDegrees: Double = TurnStart.STALL_DEGREES,
    private val retries: Int = TurnStart.STALL_RETRIES,
) {
    enum class Verdict { TURNING, RETRY, BLOCKED }

    private var since = -1L
    private var startHeading = 0.0
    private var stalls = 0

    /**
     * Returns [Verdict.RETRY] each time a spin on the spot has turned less than [minDegrees] for [windowMs], up to
     * [retries] times, and [Verdict.BLOCKED] on the next stall. Turning by [minDegrees] or driving resets the count.
     */
    fun update(now: Long, linear: Int, angular: Int, heading: Double?): Verdict {
        if (linear != 0) stalls = 0
        if (linear != 0 || angular == 0 || heading == null || !heading.isFinite()) {
            since = -1L
            return Verdict.TURNING
        }
        if (since < 0) {
            since = now
            startHeading = heading
            return Verdict.TURNING
        }
        if (turned(startHeading, heading) >= minDegrees) {
            since = now
            startHeading = heading
            stalls = 0
            return Verdict.TURNING
        }
        if (now - since < windowMs) return Verdict.TURNING
        if (stalls >= retries) return Verdict.BLOCKED
        stalls++
        since = -1L
        return Verdict.RETRY
    }

    /** Stalls asked again so far in the current spin. */
    val retried: Int get() = stalls

    private fun turned(a: Double, b: Double): Double = abs(((b - a) % 360 + 540) % 360 - 180)
}

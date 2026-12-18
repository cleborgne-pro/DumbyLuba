package fr.luba.poc.autonomy

import fr.luba.poc.i18n.tr
import fr.luba.poc.map.Point
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sign

/**
 * Turns from standstill, and the robot refusing them (error -2804).
 *
 * The firmware labels -2804 "robot control is delayed due to poor Bluetooth connection", but the gateway's start traces
 * show something else: every write confirmed in 35 to 64 ms, no queue, and the error dated by the robot at the very
 * instant of the first command, a full-speed spin on the spot (`ROUTE_MOVE 0 0 -450`), always at the same place right
 * after a stop for an obstacle inside the robot envelope; the heading moved 5° at most. 23 other starts with the same
 * full-speed spin, elsewhere, went through. Every refusal came within about 1 m of a mapped post and within 25° of facing
 * it, while the robot could always reverse: most likely the firmware refusing to turn towards an obstacle its camera sees
 * close ahead, and saying Bluetooth.
 *
 * Hence: every range starts its rotation progressively ([limit]); after a refusal the pilot backs off
 * ([fr.luba.poc.map.TurnBackOffSetting]) and restarts with a gentle turn ([LegSpec.gentleStart]); a second refusal at
 * the same place stops the mission ([refusal]).
 */
object TurnStart {
    /** Firmware code of the refusal. */
    const val CODE = -2804
    /** Rotation set point at the first command of a range, then raised linearly to the full set point over [RAMP_MS]. */
    const val FIRST_ANGULAR = 150
    const val RAMP_MS = 800L
    /** Gentle start after a refusal: rotation capped at [GENTLE_ANGULAR] for [GENTLE_MS]. */
    const val GENTLE_ANGULAR = 200
    const val GENTLE_MS = 4_000L
    /** A refusal closer than this to a previous one: the same place. */
    const val SAME_SPOT_M = 0.5
    /** Refusals recovered in one mission. */
    const val MAX_PER_MISSION = 4

    /**
     * A spin on the spot that turned less than [STALL_DEGREES] in [STALL_MS] is stopped and asked again, [STALL_RETRIES]
     * times, then blocked ([PivotStall]): rather than waiting 6 s, the request is repeated after 3 s, waited another 3 s,
     * tried again, then given up.
     */
    const val STALL_MS = 3_000L
    const val STALL_RETRIES = 2
    /** Stop held between a stalled spin and the spin asked again: the turn restarts from standstill ([limit] ramp). */
    const val STALL_PAUSE_MS = 400L
    const val STALL_DEGREES = 10.0
    private val BLOCKED_MARKERS = listOf("Turn blocked", "Rotation bloquée")

    /** Stop reason (gateway or pilot, either language) that is a turn refused by the robot, or a spin that did not turn. */
    fun refused(reason: String?): Boolean = reason != null &&
        (reason.contains(CODE.toString()) || BLOCKED_MARKERS.any { reason.contains(it, ignoreCase = true) })

    /** Stop reason of a blocked spin on edge [edge] (numbered from 1). */
    fun blocked(edge: Int): String = tr("Turn blocked: no rotation in ${STALL_RETRIES + 1} tries of ${STALL_MS / 1000} s spinning on the spot (edge $edge)",
        "Rotation bloquée : aucune rotation en ${STALL_RETRIES + 1} essais de ${STALL_MS / 1000} s en pivot sur place (arête $edge)")

    /**
     * Rotation set point [angular] [sinceStartMs] after the first motion command of a range: progressive over [RAMP_MS],
     * capped at [GENTLE_ANGULAR] for [GENTLE_MS] when [gentle]. Sign kept; never above the requested magnitude.
     */
    fun limit(angular: Int, sinceStartMs: Long, gentle: Boolean): Int {
        if (angular == 0 || sinceStartMs < 0) return angular
        val ramp = if (sinceStartMs >= RAMP_MS) Int.MAX_VALUE
            else FIRST_ANGULAR + ((maxOf(FIRST_ANGULAR, abs(angular)) - FIRST_ANGULAR) * sinceStartMs / RAMP_MS).toInt()
        val cap = if (gentle && sinceStartMs < GENTLE_MS) minOf(ramp, GENTLE_ANGULAR) else ramp
        return (sign(angular.toDouble()).toInt()) * minOf(abs(angular), cap)
    }

    /** Obstacle looked for ahead of the robot: within this distance and this angle of its nose. */
    const val AHEAD_M = 2.5
    const val AHEAD_DEG = 45.0

    /** Nearest of [obstacles] (centres) ahead of a robot at [at] facing [headingDegrees], or null. */
    fun obstacleAhead(at: Point, headingDegrees: Double, obstacles: List<Point>): Point? = obstacles.filter { o ->
        val d = at.distance(o)
        d <= AHEAD_M && d > 1e-6 && abs(((Math.toDegrees(atan2(o.y - at.y, o.x - at.x)) - headingDegrees) % 360 + 540) % 360 - 180) <= AHEAD_DEG
    }.minByOrNull { at.distance(it) }

    /**
     * Refusal of a recovery at [at]: null to back off and restart gently, otherwise the reason to stop the mission.
     * [aheadM]: distance of a mapped obstacle ahead of the robot ([obstacleAhead]), null if none.
     */
    fun refusal(recovered: List<Point>, at: Point, aheadM: Double? = null): String? = when {
        recovered.any { it.distance(at) < SAME_SPOT_M } -> stuck(at, aheadM)
        recovered.size >= MAX_PER_MISSION -> tr("The robot refused to turn $MAX_PER_MISSION times in this mowing (error $CODE or no rotation). Check the robot, then resume",
            "Le robot a refusé de tourner $MAX_PER_MISSION fois pendant cette tonte (erreur $CODE ou aucune rotation). Vérifier le robot, puis reprendre")
        else -> null
    }

    /** Mission stopped: the robot refused to turn twice at [at]. */
    fun stuck(at: Point, aheadM: Double? = null): String = if (aheadM != null) tr(
        "The robot refused to turn twice at x %.1f, y %.1f, with a mapped obstacle %.1f m ahead. It most likely refuses to turn towards an obstacle it sees close in front (the firmware reports error $CODE as a poor Bluetooth connection; the link is fine). Drive it clear with the joystick, then resume; raise \"Back-off after a refused turn\" if it keeps happening here",
        "Le robot a refusé de tourner deux fois en x %.1f, y %.1f, avec un obstacle cartographié à %.1f m devant. Il refuse très probablement de tourner vers un obstacle qu'il voit de près (le firmware présente l'erreur $CODE comme une mauvaise liaison Bluetooth ; la liaison est bonne). Le dégager au joystick, puis reprendre ; augmenter « Recul après un refus de tourner » si cela se répète ici",
    ).format(at.x, at.y, aheadM) else tr(
        "The robot refused to turn twice at x %.1f, y %.1f, even gently after backing off (error $CODE, which the firmware reports as a poor Bluetooth connection, or no rotation at all). No mapped obstacle is ahead: something unmapped may be in front of it or the ground may hold a wheel. Drive it clear with the joystick, then resume",
        "Le robot a refusé de tourner deux fois en x %.1f, y %.1f, même doucement après un recul (erreur $CODE, que le firmware présente comme une mauvaise liaison Bluetooth, ou aucune rotation). Aucun obstacle cartographié devant : quelque chose de non cartographié est peut-être devant lui, ou le sol retient une roue. Le dégager au joystick, puis reprendre",
    ).format(at.x, at.y)

    /** Status while recovering: back-off of [backOffM] (0: none possible), mapped obstacle [aheadM] ahead or null. */
    fun recovering(backOffM: Double, aheadM: Double?): String {
        val why = if (aheadM != null) tr("obstacle %.1f m ahead".format(aheadM), "obstacle à %.1f m devant".format(aheadM))
            else tr("no mapped obstacle ahead", "aucun obstacle cartographié devant")
        return if (backOffM >= 0.05) tr("The robot refused to turn (%s) · backing off %.1f m, then a gentle turn".format(why, backOffM),
            "Le robot a refusé de tourner (%s) · recul de %.1f m, puis rotation douce".format(why, backOffM))
        else tr("The robot refused to turn (%s) · no room to back off, gentle turn from here".format(why),
            "Le robot a refusé de tourner (%s) · pas de place pour reculer, rotation douce d'ici".format(why))
    }
}

/**
 * Spin on the spot that does not turn. After a back-off, the gentle spin (200) was once sent for more than 40 s with the
 * heading fixed, robot 1 m from a post, no error from the robot. A pure pivot never counted as "no progress", so the
 * tracking went on forever, silently. Fed with every motion command and
 * the heading measured by the robot.
 */
class PivotStall(private val windowMs: Long = TurnStart.STALL_MS, private val minDegrees: Double = TurnStart.STALL_DEGREES,
                 private val retries: Int = TurnStart.STALL_RETRIES) {
    enum class Verdict { TURNING, RETRY, BLOCKED }

    private var since = -1L
    private var startHeading = 0.0
    private var stalls = 0

    /**
     * [Verdict.RETRY] each time a spin on the spot ([linear] 0, [angular] not 0) has turned less than [minDegrees] for
     * [windowMs], up to [retries] times (the caller stops, then asks the spin again), [Verdict.BLOCKED] the next time.
     * A rotation of [minDegrees], or a drive forwards, starts again from no stall.
     */
    fun update(now: Long, linear: Int, angular: Int, heading: Double?): Verdict {
        if (linear != 0) stalls = 0
        if (linear != 0 || angular == 0 || heading == null || !heading.isFinite()) { since = -1L; return Verdict.TURNING }
        if (since < 0) { since = now; startHeading = heading; return Verdict.TURNING }
        if (turned(startHeading, heading) >= minDegrees) { since = now; startHeading = heading; stalls = 0; return Verdict.TURNING }
        if (now - since < windowMs) return Verdict.TURNING
        if (stalls >= retries) return Verdict.BLOCKED
        stalls++; since = -1L
        return Verdict.RETRY
    }

    /** Stalls asked again so far in the current spin. */
    val retried: Int get() = stalls

    private fun turned(a: Double, b: Double): Double = abs(((b - a) % 360 + 540) % 360 - 180)
}

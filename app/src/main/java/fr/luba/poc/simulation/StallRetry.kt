package fr.luba.poc.simulation

import fr.luba.poc.i18n.tr
import fr.luba.poc.map.Point

/**
 * Wheels turning without moving ([RouteBlocked]: presumed blockage, no bumper code) handled first as a slip, not as an
 * obstacle. On 2026-11-08 at 17:58 the robot slowed from 25 to 1 cm/s within 4 s, wheels slipping on a slope, and stopped
 * on "no translation for 3 s"; the obstacle presumed 54 cm in front of it closed the rest of the mowing, so the mowing
 * stopped at 46 % although nothing had been hit.
 *
 * First stall at a place: run-up retry, the resume of a contact at the limit of the task area ([DriftRecovery.plan]
 * with `afterContact`): straight back-off of at least 30 cm along the trail, then a blades-OFF link back onto the same
 * route, which crosses the place again with a run-up. Stalled again within [SAME_SPOT_M] of an earlier stall, beyond
 * [MAX_RETRIES] per mission, or no such resume: the obstacle path, unchanged (estimated obstacle in front of the robot,
 * bypass or deferral, [SmartResume.deferBlocked]). Same rule for actual mowing (Fold and gateway) and the obstacle
 * simulation.
 */
class StallRetry {
    private val places = mutableListOf<Point>()

    /** Run-up retries granted so far. */
    var retries = 0
        private set

    /**
     * Run-up resume for the stall at [position] (heading [headingDegrees]) on edge [index] of [path], or null when this
     * stall goes down the obstacle path. The place is remembered either way.
     */
    fun plan(routes: TrajectoryPlanner, physical: TrajectoryPlanner, path: List<SimEdge>, origins: List<Int>?, index: Int,
             position: Point, headingDegrees: Double, trail: List<Point>): DriftPlan? {
        val again = places.any { it.distance(position) < SAME_SPOT_M }
        places += position
        if (again || retries >= MAX_RETRIES) return null
        // No back-off along the trail or no safe link: the obstacle path checks its own back-off and bypass.
        val plan = try {
            DriftRecovery.plan(routes, physical, path, origins, index, position, headingDegrees, trail, afterContact = true)
        } catch (_: IllegalArgumentException) { return null }
        retries++
        return plan
    }

    companion object {
        /** A stall this close to an earlier one is the same place ([SmartResume.SAME_SPOT_M]): no second run-up. */
        const val SAME_SPOT_M = SmartResume.SAME_SPOT_M
        const val MAX_RETRIES = 6

        /** Stop reason shown while backing off for the retry. */
        fun reason(message: String?) = tr("${message ?: "Presumed blockage"}: back-off, then the same route with a run-up",
            "${message ?: "Blocage présumé"} : recul puis même trajet avec de l'élan")
    }
}

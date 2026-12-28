package fr.luba.poc.map

import fr.luba.poc.simulation.MapBase

/**
 * Heading shown for a robot sitting on its dock. Some models publish a stored pose on the dock regardless of how the
 * station is oriented; charging within [NEAR_M] of a base with a known entry axis draws the robot along its exit line.
 * Off the dock, or without an entry axis, the reported heading is kept.
 */
object DockedHeading {
    /** Distance from the base within which a charging robot counts as on its dock. */
    const val NEAR_M = 0.4

    fun shown(heading: Double?, at: Point, chargeState: Int?, base: MapBase?): Double? {
        val entry = base?.entryHeadingDegrees ?: return heading
        if (chargeState == null || chargeState == 0 || at.distance(base.point) > NEAR_M) return heading
        return MapHeading.normalize(entry - 180.0)
    }
}

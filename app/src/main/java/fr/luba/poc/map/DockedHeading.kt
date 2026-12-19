package fr.luba.poc.map

import fr.luba.poc.simulation.MapBase

/**
 * Heading shown for a robot sitting on its dock. On the dock a Yuka mini publishes a stored pose, the same 173.5° at every
 * docking whatever way the dock faces (its straight exits left at 140–155°), so the map drew it turned across its
 * station. Charging within [NEAR_M] of a base whose entry axis is known, it is drawn along that axis: the robot drives
 * out forwards. Off the dock, or without an axis, the reported heading is kept.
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

package fr.luba.poc.simulation

import fr.luba.poc.diagnostics.MapNavFollower
import fr.luba.poc.protocol.ModelSupport

/**
 * Tracking limits of the connected robot: the dock exit corridor ([DockExit.LATERAL_M]) and the route deviation
 * ([MapNavFollower.MAX_DEVIATION_M]) widened by [factor] for a robot that cannot track as tightly
 * ([ModelSupport.casterFront]). Set when the robot connects, on the pilot (direct Bluetooth) and on the gateway (its own
 * Bluetooth link, the side that runs the tracking), so both apply the same limits. The chassis envelope, obstacle
 * reserves and base safety zone are not widened: they keep the robot off obstacles and the map edge.
 *
 * A Yuka mini (driven rear wheels, front casters) left its dock 9° off the exit axis and was stopped at 11 cm from a
 * 10 cm corridor, after 1.5 m.
 */
object TrackingTolerance {
    @Volatile var factor = 1.0; private set

    /** Limits for the robot named [name] (Bluetooth name). */
    fun use(name: String?) { factor = if (ModelSupport.casterFront(name)) CASTER_FACTOR else 1.0 }

    val dockExitLateralM: Double get() = DockExit.LATERAL_M * factor
    val routeDeviationM: Double get() = MapNavFollower.MAX_DEVIATION_M * factor

    /** 10 → 15 cm at the dock exit, 30 → 45 cm on the route. */
    const val CASTER_FACTOR = 1.5
}

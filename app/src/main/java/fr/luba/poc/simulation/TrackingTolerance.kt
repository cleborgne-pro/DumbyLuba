package fr.luba.poc.simulation

import fr.luba.poc.diagnostics.MapNavFollower
import fr.luba.poc.obstacles.RobotProfile

/**
 * Stateless tracking-limit helpers scaled by [RobotProfile.trackingToleranceFactor].
 *
 * Chassis envelopes, obstacle reserves and the base safety zone are never widened; only the dock exit corridor and
 * the route deviation limit scale for front-caster mowers that cannot track as tightly as four-wheel drive.
 */
object TrackingTolerance {
    const val CASTER_FACTOR = RobotProfile.CASTER_TOLERANCE_FACTOR

    fun dockExitLateralM(profile: RobotProfile = RobotProfile.LUBA2): Double =
        DockExit.LATERAL_M * profile.trackingToleranceFactor

    fun routeDeviationM(profile: RobotProfile = RobotProfile.LUBA2): Double =
        MapNavFollower.MAX_DEVIATION_M * profile.trackingToleranceFactor
}

package fr.luba.poc.obstacles

import fr.luba.poc.protocol.ModelSupport

/**
 * Immutable physical and control profile of a mower model, resolved from its Bluetooth name.
 *
 * Passed explicitly through planning, tracking, gateway and UI code instead of mutating shared global state.
 */
data class RobotProfile(
    val envelope: RobotEnvelope,
    val defaultSpacingM: Double,
    val maxSpacingM: Double,
    val casterFront: Boolean,
    val fixedCutHeight: Boolean,
    val trackingToleranceFactor: Double,
    val transitAutonomyFactor: Double,
) {
    /** Cutting width (m) of this robot model's deck. */
    val cutWidthM: Double get() = envelope.cutWidthM

    companion object {
        /** Tracking tolerance multiplier for front-caster mowers (10 -> 15 cm dock exit, 30 -> 45 cm route). */
        const val CASTER_TOLERANCE_FACTOR = 1.5
        /** Conservative blades-OFF transit autonomy multiplier for 4WD LUBA 2 AWD until field-measured. */
        const val DEFAULT_TRANSIT_AUTONOMY_FACTOR = 1.5
        /** Blades-OFF transit autonomy multiplier measured on Yuka mini 600 (blades off uses far less power than mowing). */
        const val YUKA_MINI_TRANSIT_AUTONOMY_FACTOR = 4.0

        val LUBA2 = RobotProfile(
            envelope = RobotEnvelope.LUBA2,
            defaultSpacingM = 0.25,
            maxSpacingM = Double.MAX_VALUE,
            casterFront = false,
            fixedCutHeight = false,
            trackingToleranceFactor = 1.0,
            transitAutonomyFactor = DEFAULT_TRANSIT_AUTONOMY_FACTOR,
        )

        val YUKA_MINI = RobotProfile(
            envelope = RobotEnvelope.YUKA_MINI,
            defaultSpacingM = 0.12,
            maxSpacingM = 0.13,
            casterFront = true,
            fixedCutHeight = true,
            trackingToleranceFactor = CASTER_TOLERANCE_FACTOR,
            transitAutonomyFactor = YUKA_MINI_TRANSIT_AUTONOMY_FACTOR,
        )

        fun of(name: String?): RobotProfile = if (ModelSupport.casterFront(name)) YUKA_MINI else LUBA2
    }
}

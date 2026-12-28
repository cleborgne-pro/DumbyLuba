package fr.luba.poc.simulation

import fr.luba.poc.i18n.tr
import fr.luba.poc.map.Point
import fr.luba.poc.obstacles.RobotProfile
import kotlin.math.ceil

/**
 * "Never Die Outside": the robot heads back as soon as its battery nears the estimated cost of the return plus a
 * reserve, even above the low threshold. Near the base the low threshold decides; far from it, the return cost does.
 * Same rule for the simulation and the actual mowing.
 *
 * The return cost is [FinishPolicy.neededPercent] of the return duration ([FinishPolicy.restSeconds]: distance at the
 * estimate speed and duration factor, docking included, energy margin included). The reserve is the battery left on
 * arrival at the base that the rule aims for.
 */
object ReturnReserve {
    const val DEFAULT_PERCENT = 10
    /** Never below the safety reserve of the tracking ([RouteRecharge.RESERVE_PERCENT]). */
    const val MIN_PERCENT = RouteRecharge.RESERVE_PERCENT
    const val MAX_PERCENT = 30
    /** Return path / straight line to the base used before a real return path is known (garden, house around). */
    const val DEFAULT_DETOUR = 1.5
    const val MAX_DETOUR = 4.0
    /** Highest return threshold accepted by the tracking ([fr.luba.poc.autonomy.LegSpec], [RouteRecharge]). */
    const val MAX_THRESHOLD = 80
    /**
     * Points kept between the threshold and the resume threshold: each recharge then buys at least this much mowing,
     * instead of a robot leaving at 60 % to come straight back at 55 %.
     */
    const val MIN_CYCLE_POINTS = 15

    /**
     * Duration factor of a blades-OFF return drive: 1.0, because the path shape is already captured by the detour.
     * The mowing duration factor (pivots, row ends, lifts, pauses) overprices a direct return to base.
     */
    const val RETURN_TIME_FACTOR = 1.0

    /**
     * Default autonomy multiplier for a blades-OFF transit return relative to measured mowing autonomy (blades running):
     * kept conservative at 1.5 for the 4WD LUBA 2 AWD until field-measured. Models with measured transit autonomy
     * override it through [RobotProfile.transitAutonomyFactor] (e.g. Yuka mini: 4.0).
     */
    const val TRANSIT_AUTONOMY_FACTOR = RobotProfile.DEFAULT_TRANSIT_AUTONOMY_FACTOR

    /**
     * Allowed reserves for the low threshold [low]: [MIN_PERCENT] to [MAX_PERCENT], and never above [low] (beyond, the
     * robot would come back above the low threshold even right next to the base).
     */
    fun range(low: Int): IntRange = MIN_PERCENT..maxOf(MIN_PERCENT, minOf(MAX_PERCENT, low))

    fun sanitize(reserve: Int, low: Int): Int = reserve.coerceIn(range(low))

    /** Refusal of a reserve for thresholds [low] / [high], or null if it is valid. */
    fun refusal(reserve: Int, low: Int, high: Int): String? = when {
        high - low < 5 -> tr("Invalid recharge thresholds", "Seuils de recharge invalides")
        reserve !in range(low) -> tr("Return reserve between ${range(low).first} and ${range(low).last} % with a low threshold of $low %",
            "Réserve de retour entre ${range(low).first} et ${range(low).last} % avec un seuil bas de $low %")
        else -> null
    }

    /**
     * Battery level at which the robot returns from where it is: the return cost [returnPercent] plus [reserve],
     * rounded up, never below the low threshold [low], kept [MIN_CYCLE_POINTS] under [high] so that a recharge always
     * buys some mowing, and at most [MAX_THRESHOLD].
     */
    fun threshold(low: Int, high: Int, returnPercent: Double, reserve: Int): Int {
        if (!returnPercent.isFinite() || returnPercent < 0) return low
        return maxOf(low, minOf(high - MIN_CYCLE_POINTS, MAX_THRESHOLD, ceil(returnPercent + reserve - 1e-9).toInt()))
    }

    /** Estimated return distance: straight line to the approach point times [detour], plus the docking corridor. */
    fun returnMeters(straightM: Double, detour: Double, approachM: Double): Double = straightM * detour.coerceIn(1.0, MAX_DETOUR) + approachM

    /** Detour of a real return path of [pathM] for a straight line of [straightM] (1 when they are equal). */
    fun detour(pathM: Double, straightM: Double): Double =
        if (straightM <= 1e-6 || !pathM.isFinite()) DEFAULT_DETOUR else (pathM / straightM).coerceIn(1.0, MAX_DETOUR)
}

/**
 * Return threshold evaluated from the robot's position: the [ReturnReserve] rule with frozen inputs (autonomy, speed,
 * detour, docking corridor). The return cost is linear in straight-line distance to the approach point:
 * [fixedPercent] (docking corridor and docking) plus [percentPerMeter] per meter.
 */
data class ReturnCost(
    val low: Int,
    val high: Int,
    val reserve: Int,
    val fixedPercent: Double,
    val percentPerMeter: Double,
) {
    init {
        require(fixedPercent.isFinite() && fixedPercent >= 0 && percentPerMeter.isFinite() && percentPerMeter >= 0)
        require(low in 10..ReturnReserve.MAX_THRESHOLD && high in low..100 && reserve in 0..ReturnReserve.MAX_PERCENT)
    }

    /** Battery points needed to return from [straightM] meters (straight line) from the approach point. */
    fun needPercent(straightM: Double): Double = fixedPercent + percentPerMeter * straightM

    /** Battery level at which the robot returns from [here] ([ReturnReserve.threshold]). */
    fun threshold(here: Point, approach: Point): Int =
        ReturnReserve.threshold(low, high, needPercent(here.distance(approach)), reserve)

    companion object {
        /**
         * Linear model of [FinishPolicy.neededPercent] of [FinishPolicy.restSeconds] over [ReturnReserve.returnMeters],
         * using [ReturnReserve.RETURN_TIME_FACTOR] and [transitAutonomyFactor]; null if unusable.
         */
        fun of(
            low: Int,
            high: Int,
            reserve: Int,
            autonomyMinutes: Double,
            speedMps: Double,
            detour: Double,
            approachM: Double,
            transitAutonomyFactor: Double = ReturnReserve.TRANSIT_AUTONOMY_FACTOR,
        ): ReturnCost? {
            if (!(autonomyMinutes.isFinite() && autonomyMinutes > 0 && speedMps.isFinite() && speedMps > 0 &&
                    approachM.isFinite() && approachM >= 0 &&
                    transitAutonomyFactor.isFinite() && transitAutonomyFactor > 0)
            ) {
                return null
            }
            val transit = autonomyMinutes * transitAutonomyFactor
            val zero = FinishPolicy.neededPercent(
                FinishPolicy.restSeconds(ReturnReserve.returnMeters(0.0, detour, approachM), speedMps, ReturnReserve.RETURN_TIME_FACTOR),
                transit,
            )
            val one = FinishPolicy.neededPercent(
                FinishPolicy.restSeconds(ReturnReserve.returnMeters(1.0, detour, approachM), speedMps, ReturnReserve.RETURN_TIME_FACTOR),
                transit,
            )
            return runCatching { ReturnCost(low, high, reserve, zero, one - zero) }.getOrNull()
        }
    }
}

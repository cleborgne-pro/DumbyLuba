package fr.luba.poc.simulation

import fr.luba.poc.i18n.tr
import fr.luba.poc.map.Point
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
     * Duration factor of the drive back: 1, the return path's shape being already in the detour. The mowing duration
     * factor (about 4 with 10 cm rows: pivots, row ends, lifts, pauses) is not the return's: it used to be applied, so a
     * 23 m return measured at 60 s plus 93 s of docking (under 1 point of battery) was priced at several times that, and
     * the robot headed back at 27 to 30 % with a 15 % low threshold.
     */
    const val RETURN_TIME_FACTOR = 1.0

    /**
     * Autonomy of the drive back, blades stopped, as a multiple of the mowing autonomy the estimate measures (blades
     * running). A return decided at 18 % (about 8 points priced for the drive back plus 10 of reserve, low threshold
     * 15 %) read 18 % for the whole five-minute drive and docking, after dropping a point every 12 s with the blades on:
     * measured more than ten times; 4 keeps a margin.
     */
    const val TRANSIT_AUTONOMY_FACTOR = 4.0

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
 * Return threshold as a function of where the robot is: the [ReturnReserve] rule with its inputs frozen (autonomy,
 * speed, detour, docking corridor), so it can be evaluated at every position. The return cost is linear in the straight
 * distance to the approach point: [fixedPercent] (docking corridor and docking) plus [percentPerMeter] per meter.
 *
 * The gateway used to be handed a threshold computed once at the start of a leg, 30 m from the base (19 %); it
 * triggered 21 m from the base, where the same model gives 17 %. With this model the gateway re-evaluates it as it goes.
 */
data class ReturnCost(val low: Int, val high: Int, val reserve: Int, val fixedPercent: Double, val percentPerMeter: Double) {
    init {
        require(fixedPercent.isFinite() && fixedPercent >= 0 && percentPerMeter.isFinite() && percentPerMeter >= 0)
        require(low in 10..ReturnReserve.MAX_THRESHOLD && high in low..100 && reserve in 0..ReturnReserve.MAX_PERCENT)
    }

    /** Battery points needed to return from [straightM] meters (straight line) from the approach point. */
    fun needPercent(straightM: Double): Double = fixedPercent + percentPerMeter * straightM

    /** Battery level at which the robot returns from [here] ([ReturnReserve.threshold]). */
    fun threshold(here: Point, approach: Point): Int = ReturnReserve.threshold(low, high, needPercent(here.distance(approach)), reserve)

    companion object {
        /**
         * Model of [FinishPolicy.neededPercent] of [FinishPolicy.restSeconds] over [ReturnReserve.returnMeters], with
         * [ReturnReserve.RETURN_TIME_FACTOR]; null when the inputs are not usable.
         */
        fun of(low: Int, high: Int, reserve: Int, autonomyMinutes: Double, speedMps: Double, detour: Double, approachM: Double): ReturnCost? {
            if (!(autonomyMinutes.isFinite() && autonomyMinutes > 0 && speedMps.isFinite() && speedMps > 0 && approachM.isFinite() && approachM >= 0)) return null
            val transit = autonomyMinutes * ReturnReserve.TRANSIT_AUTONOMY_FACTOR
            val zero = FinishPolicy.neededPercent(FinishPolicy.restSeconds(ReturnReserve.returnMeters(0.0, detour, approachM), speedMps, ReturnReserve.RETURN_TIME_FACTOR), transit)
            val one = FinishPolicy.neededPercent(FinishPolicy.restSeconds(ReturnReserve.returnMeters(1.0, detour, approachM), speedMps, ReturnReserve.RETURN_TIME_FACTOR), transit)
            return runCatching { ReturnCost(low, high, reserve, zero, one - zero) }.getOrNull()
        }
    }
}

package fr.luba.poc.simulation

import fr.luba.poc.i18n.tr
import fr.luba.poc.map.Point
import fr.luba.poc.map.SignalSample

/** [cutting]: planned mowing pass; [bladesOn]: blades running on the edge (passes, and links internal to a zone, see
 * [BladeContinuity]). [heightMm]: cutting height of the successive pass the edge belongs to
 * ([fr.luba.poc.map.CutPasses]); null: height of the task, or that of the previous range. */
data class SimEdge(
    val a: Point,
    val b: Point,
    val cutting: Boolean,
    val escape: Boolean = false,
    val bladesOn: Boolean = cutting,
    val heightMm: Int? = null,
) {
    val meters get() = a.distance(b)
}

data class SimConfig(
    val initialProgress: Double = 0.0,
    val initialBattery: Double = 100.0,
    val autonomyMinutes: Double = 60.0,
    val speedMps: Double = 0.3,
    val returnPercent: Double = 20.0,
    val resumePercent: Double = 90.0,
    val chargeMinutes: Double = 30.0,
    val turnDegreesPerSecond: Double = 45.0,
    val baseEntryHeadingDegrees: Double? = null,
    val baseApproachMeters: Double = 1.5,
    val dockingSpeedMps: Double = 0.1,
    val instantCharging: Boolean = false,
    /** Battery aimed for on arrival by the dynamic return ([ReturnReserve]). */
    val returnReservePercent: Double = ReturnReserve.DEFAULT_PERCENT.toDouble(),
    /** Part of a new mowing to cover ([MowRange]): percentages of the cutting distance, 0-100 for the whole route. */
    val rangeStartPercent: Double = 0.0,
    val rangeStopPercent: Double = 100.0,
)

enum class SimPhase(private val labelEn: String, private val labelFr: String) {
    LEAVING_DOCK("Leaving the base · slow forward", "Sortie de base · marche avant lente"),
    DEPARTING("Start / resume", "Départ / reprise"),
    MOWING("Mowing", "Tonte"),
    RETURNING("Return to base", "Retour à la base"),
    ALIGNING("Alignment before recharge", "Alignement avant recharge"),
    DOCKING("Recharge return · reversing", "Retour recharge · marche arrière"),
    CHARGING("Recharge", "Recharge"),
    COMPLETE("Mowing finished · at the base", "Tonte terminée · à la base"),
    BLOCKED("Simulation blocked", "Simulation bloquée");

    /** Display label in the current language. */
    val label: String get() = tr(labelEn, labelFr)
}

data class SimState(
    val position: Point,
    val battery: Double,
    val phase: SimPhase,
    val edge: Int = 0,
    val offset: Double = 0.0,
    val covered: Double = 0.0,
    val elapsed: Double = 0.0,
    val cycles: Int = 0,
    val completedReturn: Boolean = false,
    val transit: List<Point> = emptyList(),
    val transitIndex: Int = 0,
    val transitOffset: Double = 0.0,
    val log: List<String> = emptyList(),
    val trail: List<Point> = emptyList(),
    val heading: Double = 0.0,
    val resumeTransit: List<Point> = emptyList(),
    val signalSamples: List<SignalSample> = emptyList(),
    val surveyId: String = "",
    val surveyStartedAt: Long = 0,
    /** End of mowing below the return threshold, without recharge ([FinishPolicy]). */
    val finishing: Boolean = false,
    /** While charging: points needed to finish from the base ([FinishPolicy]), computed once per recharge. */
    val chargeNeed: Double? = null,
)

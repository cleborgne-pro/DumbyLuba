package fr.luba.poc.diagnostics

import fr.luba.poc.i18n.tr
import fr.luba.poc.protocol.CutHeightRange
import fr.luba.poc.protocol.ModelSupport
import fr.luba.poc.protocol.SelfCheck
import fr.luba.poc.protocol.Telemetry
import kotlin.math.abs

/** Precondition of a cutting test, shown live in the Blades panel. */
data class BladeCheck(val label: String, val ok: Boolean, val detail: String)

/** Guard of a supervised manual test. Never used to bypass the firmware. */
object BladeSafety {
    /** Screen cleanup does not own the blades of a real mission. */
    fun shouldStopTestOnExit(routeRunning: Boolean, testActive: Boolean, testId: String): Boolean =
        !routeRunning && (testActive || testId.isNotBlank())

    /** All preconditions, in [requireReady] order: the first failing one is the refusal reason. */
    fun checks(name: String?, stateAgeMs: Long?, battery: Int?, robotState: Int?,
               sensors: Int?, selfCheck: Long?, campaignRunning: Boolean, heightMm: Int,
               heights: CutHeightRange = CutHeightRange.forRobot(name),
               /** Model check: validated model, or a model trial for the blade test ([fr.luba.poc.protocol.ModelTrial]). */
               modelAllowed: Boolean = ModelSupport.motionValidated(name)): List<BladeCheck> = listOf(
        BladeCheck(
            tr("Validated model", "Modèle validé"),
            modelAllowed,
            tr(
                "Test reserved for a validated model (Luba-VS, Luba-VP, Yuka-MN, or a model trial armed)",
                "Test réservé à un modèle validé (Luba-VS, Luba-VP, Yuka-MN, ou à un essai du modèle armé)",
            ),
        ),
        BladeCheck(tr("BLE diagnostics stopped", "Diagnostic BLE arrêté"), !campaignRunning, tr("Stop the BLE campaign before this test", "Arrêter la campagne BLE avant ce test")),
        BladeCheck(tr("Height ${heights.label}", "Hauteur ${heights.label}"), heightMm in heights, heights.refusal(heightMm) ?: ""),
        BladeCheck(
            tr("Fresh robot state (≤ 2 s)", "État robot frais (≤ 2 s)"),
            stateAgeMs != null && stateAgeMs in 0..2000,
            tr("Robot state missing or older than 2 s", "État robot absent ou âgé de plus de 2 s"),
        ),
        BladeCheck(tr("Battery > 30 %", "Batterie > 30 %"), battery != null && battery > 30, tr("Battery unknown or ≤30 %", "Batterie inconnue ou ≤30 %")),
        BladeCheck(
            tr("Robot ready (state 11)", "Robot prêt (état 11)"),
            robotState == 11,
            tr("Robot not ready (MODE_READY=11 expected)", "Robot non prêt (MODE_READY=11 attendu)"),
        ),
        BladeCheck(tr("No protection active", "Aucune protection active"), SelfCheck.nominal(selfCheck), SelfCheck.refusal(selfCheck)),
        BladeCheck(
            tr("Bumper free, blades OFF", "Bumper libre, lames OFF"),
            sensors != null && sensors and 7 == 0 && (sensors shr 9) and 7 == 0,
            tr("Bumper not free or blades not confirmed OFF", "Bumper non libre ou lames non confirmées OFF"),
        ),
    )

    fun requireReady(name: String?, stateAgeMs: Long?, battery: Int?, robotState: Int?,
        sensors: Int?, selfCheck: Long?, campaignRunning: Boolean, heightMm: Int, heights: CutHeightRange = CutHeightRange.forRobot(name),
        modelAllowed: Boolean = ModelSupport.motionValidated(name)) {
        checks(name, stateAgeMs, battery, robotState, sensors, selfCheck, campaignRunning, heightMm, heights, modelAllowed)
            .firstOrNull { !it.ok }?.let { throw IllegalArgumentException(it.detail) }
    }
}

/** Height adjustment test sequences: a chain of setpoints, each confirmed by the robot. */
object HeightSequence {
    /** Round trip of [deltaMm] from the current height (downwards if going up leaves the [heights] range). */
    fun roundTrip(currentMm: Int, heights: CutHeightRange = CutHeightRange.STANDARD, deltaMm: Int = 10): List<Int> {
        require(currentMm in heights && deltaMm in 1..(heights.maxMm - heights.minMm))
        val away = if (currentMm + deltaMm <= heights.maxMm) currentMm + deltaMm else currentMm - deltaMm
        return listOf(heights.clamp(away), currentMm)
    }

    /** Full travel of the [heights] range: minimum, maximum, then back to the starting height. */
    fun extremes(currentMm: Int, heights: CutHeightRange = CutHeightRange.STANDARD): List<Int> {
        require(currentMm in heights)
        val (min, max) = heights.minMm to heights.maxMm
        val order = if (currentMm - min <= max - currentMm) listOf(min, max) else listOf(max, min)
        return (order + currentMm).fold(mutableListOf<Int>()) { out, mm -> if (out.lastOrNull() != mm) out.add(mm); out }
            .let { if (it.first() == currentMm) it.drop(1) else it }
    }

    /**
     * Height [targetMm] reported by a message received after [sinceWallMs]: end of motor movement
     * (`toapp_knife_status_change`, `bidire_knife_height_report`) or current height of `report.work`.
     * A target that is only announced (movement in progress) is not a reached height.
     */
    fun reached(t: Telemetry, targetMm: Int, sinceWallMs: Long): Boolean {
        val driver = (t.lastDriverHeightAt ?: 0) > sinceWallMs && t.driverHeightMm == targetMm && t.heightMoving != true
        val work = (t.lastWorkHeightAt ?: 0) > sinceWallMs && t.workHeightMm == targetMm &&
            (t.heightMoving != true || t.heightTargetMm == targetMm)
        return driver || work
    }

    /** Height reported after [sinceWallMs] that differs from [targetMm], or movement towards another target. */
    fun departed(t: Telemetry, targetMm: Int, sinceWallMs: Long): Int? = when {
        t.heightMoving == true && t.heightTargetMm != null && t.heightTargetMm != targetMm && (t.lastDriverHeightAt ?: 0) > sinceWallMs -> t.heightTargetMm
        (t.lastWorkHeightAt ?: 0) > sinceWallMs && t.workHeightMm != null && t.workHeightMm != targetMm -> t.workHeightMm
        else -> null
    }

    /** Timeout for the robot's feedback: the height motor travels about 1 mm/s. */
    fun timeoutMs(fromMm: Int?, toMm: Int): Long =
        if (fromMm == null) 60_000 else (20_000L + abs(toMm - fromMm) * 1_000L).coerceIn(30_000L, 90_000L)
}

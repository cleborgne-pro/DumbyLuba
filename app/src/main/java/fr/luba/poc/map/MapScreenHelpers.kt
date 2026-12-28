package fr.luba.poc.map

import fr.luba.poc.ble.RobotUi
import fr.luba.poc.history.MowingCalibration
import fr.luba.poc.history.MowingForecaster
import fr.luba.poc.i18n.tr
import fr.luba.poc.ui.RobotModel

/** Recharges of the task: current or done over the total planned at start ("1 / ≈ 2"), or just the number done. */
internal fun rechargeLine(state: RobotUi): String {
    val record = state.mowingRecord
    val done = record?.recharges ?: state.robotRoute.rechargeCycles
    return record?.let { "$done / ≈ ${maxOf(done, it.forecast.recharges)}" } ?: "$done"
}

/** Line "1. Aire de jeux → 2. Piscine": actual mowing order; a no-break space keeps each number with its zone. */
internal fun selectedZoneLine(map: RobotMap, order: List<Long>): String =
    order.mapIndexedNotNull { index, id -> map.shapes.firstOrNull { it.id == id }?.let { "${index + 1}.\u00A0${MapCorrections.zoneTitle(it, "Zone ${it.id}")}" } }
        .joinToString(" → ").ifBlank { tr("none", "aucune") }

/** Calibration taken from the robot's real mowing history (none in demo). */
internal fun estimateCalibration(state: RobotUi, demo: Boolean): MowingCalibration? =
    if (demo) null else MowingCalibration.from(state.mowingHistory, state.selected?.address)

/** Real mowing estimate: battery of the connected robot (setting otherwise), parameters adjusted by the history. */
internal fun realEstimate(
    state: RobotUi,
    demo: Boolean,
    meters: Double,
    speed: Float,
    autonomy: Float,
    charge: Float,
    battery: Float,
    low: Float,
    high: Float,
): MowingEstimate = MowingForecaster.estimate(
    meters,
    speed.toDouble(),
    autonomy.toDouble(),
    charge.toDouble(),
    state.telemetry.battery?.takeIf { state.ready && !demo }?.toDouble() ?: battery.toDouble(),
    low.toDouble(),
    high.toDouble(),
    estimateCalibration(state, demo),
)

/**
 * Headlamp button of the side bar: always enabled for a model with a headlamp ([RobotModel.headlamp], or the robot
 * already answered a headlamp read), even before the link is up or on the account map (a tap without the robot link
 * says so); other models only once the robot link is ready. Off on the demo map.
 */
internal fun headlampEnabled(state: RobotUi, demo: Boolean): Boolean = !demo &&
    (RobotModel.detect(state.selected?.name).headlamp || state.camera.headlampOn != null || state.ready)

package fr.luba.poc.mowing

import fr.luba.poc.i18n.tr
import fr.luba.poc.protocol.CutHeightRange

/**
 * Parameters of a native mission: the firmware chooses the points and links, no external joystick. The app never
 * prepares nor starts one (rule of 2026-10-13); `Commands.prepareMowing` builds the frame only for the tests that
 * check the safety policies refuse it.
 */
data class MowConfig(val zones: List<Long>, val heightMm: Int = 60, val checkerboard: Boolean = false, val spacingCm: Int = 25, val speedMps: Float = 0.3f) {
    init {
        require(zones.isNotEmpty() && zones.size == zones.distinct().size && zones.none { it == 0L }) { tr("Invalid zones", "Zones invalides") }
        require(spacingCm in 5..35) { tr("Spacing out of range 5–35 cm", "Espacement hors plage 5–35 cm") }
        require(speedMps.isFinite() && speedMps in 0.2f..0.6f) { tr("Speed out of range 0.2–0.6 m/s", "Vitesse hors plage 0,2–0,6 m/s") }
        CutHeightRange.ANY.requireHeight(heightMm)
    }
}

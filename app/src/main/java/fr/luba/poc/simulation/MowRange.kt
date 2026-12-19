package fr.luba.poc.simulation

import fr.luba.poc.i18n.tr

/**
 * Part of a new mowing to cover: from [startPercent] to [stopPercent] of the cutting distance of the prepared route, in
 * its order. Before the start and after the stop nothing is mowed: the robot links to the start point blades OFF, mows
 * up to the stop point, then returns to the base. 0–100: the whole route.
 *
 * For example, after the docking station moved: a fresh plan (new base) that leaves out the first 23 % already mowed by
 * the interrupted one, instead of resuming on the old base.
 *
 * The part is a single portion of the plan ([MissionSpan], the same mechanism as [SmartResume]): an interrupted partial
 * mowing resumes within it and still stops at [stopPercent]. Percentages of cutting distance, not of time.
 */
data class MowRange(val startPercent: Double = 0.0, val stopPercent: Double = 100.0) {
    init {
        require(startPercent.isFinite() && stopPercent.isFinite() && startPercent >= 0.0 && stopPercent <= 100.0 &&
            stopPercent - startPercent >= MIN_PERCENT) { tr("Invalid part of the route", "Partie du trajet invalide") }
    }

    val whole: Boolean get() = startPercent <= 0.0 && stopPercent >= 100.0

    /** Portion of the prepared [edges] to mow; null for the whole route. */
    fun span(edges: List<SimEdge>): MissionSpan? {
        if (whole) return null
        val total = MissionProgress.totalCuttingMeters(edges)
        require(total > 0.0) { tr("No mowing in this route", "Aucune tonte dans ce trajet") }
        fun at(percent: Double): PlanPos =
            if (percent >= 100.0) PlanPos(edges.size)
            else requireNotNull(MissionProgress.skipAhead(edges, 0, null, total * percent / 100.0)) {
                tr("Point at $percent % not found on the route", "Point à $percent % introuvable sur le trajet") }.let { PlanPos(it.edge, it.point) }
        val span = MissionSpan(at(startPercent), at(stopPercent))
        require(SmartResume.cutting(edges, span) >= MIN_METERS) { tr("Part of the route too short to mow", "Partie du trajet trop courte pour tondre") }
        return span
    }

    /** Start of the route in the prepared [edges] (no overlap: nothing was mowed before it); null for the whole route. */
    fun resume(edges: List<SimEdge>): MissionResume? = span(edges)?.let { s ->
        MissionResume(s.from.edge, s.from.point, overlap = false, activeEnd = s.to.takeUnless { it.edge >= edges.size })
    }

    /**
     * Checkpoint of a new mowing limited to this part: progress counted from what remains in it, the parts left out
     * counted as skipped (not mowed). [fresh] unchanged for the whole route.
     */
    fun checkpoint(edges: List<SimEdge>, fresh: MissionCheckpoint): MissionCheckpoint {
        val span = span(edges) ?: return fresh
        val total = MissionProgress.totalCuttingMeters(edges)
        return SmartResume.withSpans(edges, fresh, listOf(span), skippedMeters = maxOf(0.0, total - SmartResume.cutting(edges, span)))
    }

    companion object {
        /** Narrowest part that can be chosen (percentage points). */
        const val MIN_PERCENT = 1.0
        const val MIN_METERS = 0.5

        /** Part from the task settings ([SimConfig]); the whole route if they are invalid. */
        fun of(config: SimConfig): MowRange =
            runCatching { MowRange(config.rangeStartPercent, config.rangeStopPercent) }.getOrDefault(MowRange())
    }
}

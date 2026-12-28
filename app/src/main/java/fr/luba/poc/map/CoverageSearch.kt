package fr.luba.poc.map

import fr.luba.poc.i18n.tr
import fr.luba.poc.planning.MissionLeg
import fr.luba.poc.planning.RasterCoverage
import fr.luba.poc.simulation.PreparationPool
import kotlin.math.max

/**
 * Search of the route of one zone for [CoveragePlanner.plan]: every orientation evaluated in parallel and the cheapest
 * kept, its route published each time a better one is found; then the variants of the mode (the spiral against its
 * zigzag reference, "Change every session", the Zamboni order of the cheapest orientations, the reoriented bands of the
 * Optimized mode), the narrow passages of a recorded boundary and the entry nearest to the base.
 */
internal class CoverageSearch(private val request: CoverageRequest, private val surface: CoverageSurface, checks: CoverageChecks) {
    // Values read by several steps.
    private val mode = request.mode
    private val spacing = request.spacing
    private val cutWidthM = request.cutWidthM
    private val sweepOptions = request.sweepOptions
    private val orientationRule = request.orientationRule
    private val onProgress = request.onProgress
    private val zamboni = request.zamboni
    // Spiral: computed with the orientations (first task, the longest), they give its zigzag reference and fallback.
    private val spiralMode = mode == CoverageMode.SPIRAL
    private val sweeps = CoverageSweep(request, surface.inset, checks)
    private val routes = CoverageRoutes(request, surface, checks)

    // Each time a better orientation is found, the preview is published: the interface can draw the route as it is
    // refined instead of waiting for the end of the computation.
    private var best: Preview? = null
    private var bestCost = Double.POSITIVE_INFINITY
    private val angles = sweepOptions?.angles ?: (0 until (if(mode==CoverageMode.CHECKERBOARD || mode==CoverageMode.SURVEY_GRID) 90 else 180) step 15).toList()
    private var spiralCandidate: Pair<SpiralSweep.Result, Preview>? = null
    private val ranked = mutableListOf<OrientationRule.Candidate<Preview>>()
    private val zigzags = mutableListOf<Pair<Preview, Double>>()

    fun plan(): Preview {
        searchOrientations()
        if (spiralMode) keepSpiralOrZigzag()
        var plan: Preview = requireNotNull(best) { tr("No route possible", "Aucun trajet possible") } // `best` is a property: not narrowed
        orientationRule?.let { rule -> plan = awayFromLastMowing(plan, rule) }
        if (zamboni) plan = zamboniFront(plan)
        if (mode == CoverageMode.OPTIMIZED) plan = reorientedBands(plan)
        return nearBase(if (!request.recordedBoundary || mode.isSurvey) plan
            else NarrowPassages.appendTo(plan, request.zone, request.holes, request.obstacles, request.robot, request.outerOffsetM, spacing,
                surface.envelope))
    }

    /**
     * Independent orientations: generation, links and cost computed in parallel, then selection in the original order
     * (same ties, same errors, same progress).
     */
    private fun searchOrientations() {
        val extra = if (spiralMode) 1 else 0
        val evaluated = PreparationPool.map(angles.size + extra, {}, minParallel = 2) { slot ->
            if (slot < extra) { spiralCandidate = routes.spiral(); return@map null }
            evaluate(angles[slot - extra])
        }
        for (result in evaluated.filterNotNull()) {
            result.sweepFailure?.let { if(sweepOptions != null) throw it }
            result.routeFailure?.let { throw it }
            for ((candidate, value) in result.candidates) {
                request.observeCandidate?.invoke(candidate)
                if (zamboni) zigzags.add(candidate to value)
                if (orientationRule != null) ranked.add(OrientationRule.Candidate(candidate, candidate.angle, mode.orientationPeriod, value))
                if (best==null || value < bestCost) { best = candidate; bestCost=value; if (!spiralMode) onProgress(nearBase(candidate)) }
            }
        }
    }

    private fun evaluate(angle: Int): Evaluated {
        val first: List<SweepLine>
        val second: List<SweepLine>
        try {
            first = sweeps.sweep(angle)
            second = if(mode==CoverageMode.CHECKERBOARD || mode==CoverageMode.SURVEY_GRID) sweeps.sweep(angle+90) else emptyList()
        } catch (e: IllegalArgumentException) { return Evaluated(emptyList(), e) }
        val orders = if(second.isEmpty()) listOf(first) else listOf(first+second,second+first)
        return try {
            Evaluated(orders.flatMap { order -> listOf(routes.route(order,angle),routes.route(order.reversed().map { it.copy(path=it.path.reversed()) },angle)) }
                .filter { it.runs.isNotEmpty() }.map { it to cost(it) }, null)
        } catch (e: IllegalArgumentException) { Evaluated(emptyList(), null, e) }
    }

    /**
     * The spiral is kept unless it sweeps more than 0.2 point less than the zigzag of reference (same measure as the
     * mission evaluation: 2 cm raster, blade width), over what the passes are there for (the coverage area widened by
     * half a cut); otherwise the zigzag, recorded as the pattern of the zone.
     */
    private fun keepSpiralOrZigzag() {
        val spiral = spiralCandidate
        val zigzag = best
        val target = try { surface.free.intersection(surface.inset.buffer(max(spacing, cutWidthM) / 2, 8)) } catch (e: org.locationtech.jts.geom.TopologyException) { surface.free }
        fun covered(p: Preview) = RasterCoverage.measure(p.cuttingPaths.filter { it.size >= 2 }
            .map { MissionLeg(it, true) }, target, max(spacing, cutWidthM) / 2, 0.02).covered
        val spiralCovered = spiral?.let { covered(it.second) }
        val zigzagCovered = zigzag?.let(::covered)
        val kept = spiralCovered != null && (zigzagCovered == null || spiralCovered >= zigzagCovered - 0.002 * target.area)
        SpiralSweep.observer?.invoke(SpiralSweep.Decision(spiral?.first, spiralCovered, zigzagCovered, target.area, kept))
        if (kept) spiral?.let { best = it.second }
        best?.let { onProgress(nearBase(it)) }
    }

    /**
     * Far enough from the last mowing at a small extra cost; otherwise the same direction, rows shifted (a
     * sweep refused at the new phase keeps the centred rows).
     */
    private fun awayFromLastMowing(automatic: Preview, rule: OrientationRule): Preview {
        var plan = automatic
        request.observeAutomatic?.invoke(plan)
        val chosen = rule.pick(ranked)?.value ?: try {
            candidates(plan.angle, rule.phase).minByOrNull(::cost)
        } catch (e: IllegalArgumentException) { null }
        if (chosen != null && chosen !== plan) { plan = chosen; onProgress(nearBase(chosen)) }
        return plan
    }

    /**
     * Zamboni: the orientations are ranked with the zigzag order; the passes of the 3 cheapest ones (the one kept by
     * "Change every session" or the manual angle alone) are then reordered cell by cell, in both directions, and the
     * cheapest wins. A failure keeps the zigzag order.
     */
    private fun zamboniFront(zigzagOrder: Preview): Preview {
        var plan = zigzagOrder
        val phase = plan.zonePhases.singleOrNull() ?: sweepOptions?.phase ?: 0.5
        val tops = if (orientationRule != null) listOf(plan.angle)
            else zigzags.sortedBy { it.second }.map { it.first.angle }.distinct().take(3)
        val fronts = PreparationPool.map(tops.size, {}, minParallel = 2) { index ->
            val angle = tops[index]
            try {
                val lines = sweeps.sweep(angle, phase)
                listOf(routes.route(lines, angle, phase, front = true),
                    routes.route(lines.reversed().map { it.copy(path = it.path.reversed()) }, angle, phase, front = true))
                    .filter { it.runs.isNotEmpty() }.map { it to cost(it) }
            } catch (e: IllegalArgumentException) { emptyList() }
        }
        fronts.flatten().minByOrNull { it.second }?.let { (candidate, _) -> plan = candidate; onProgress(nearBase(candidate)) }
        return plan
    }

    /**
     * Optimized mode: the kept zigzag, in which only the bands saving at least a few U-turns are reoriented.
     * Deterministic choice, then compared with the simple zigzag on the full mission. A failure keeps the zigzag.
     */
    private fun reorientedBands(zigzag: Preview): Preview {
        var plan = zigzag
        val angle = plan.angle
        try {
            sweeps.mixed(angle)?.let { lines ->
                listOf(routes.route(lines, angle), routes.route(lines.reversed().map { it.copy(path = it.path.reversed()) }, angle))
                    .filter { it.runs.isNotEmpty() }.minByOrNull(::cost)
            }?.let { plan = it; onProgress(nearBase(it)) }
        } catch (_: IllegalArgumentException) { // no reoriented band fits: the zigzag is kept
        } catch (_: org.locationtech.jts.geom.TopologyException) { /* invalid geometry while reorienting: the zigzag is kept */ }
        return plan
    }

    // Candidates of one orientation: its sweep (both families for the checkerboard), both pass orders, both directions.
    private fun candidates(angle: Int, phase: Double = sweepOptions?.phase ?: 0.5): List<Preview> {
        val first = sweeps.sweep(angle, phase)
        val second = if(mode==CoverageMode.CHECKERBOARD || mode==CoverageMode.SURVEY_GRID) sweeps.sweep(angle+90, phase) else emptyList()
        val orders = if(second.isEmpty()) listOf(first) else listOf(first+second,second+first)
        return orders.flatMap { order -> listOf(routes.route(order,angle,phase),routes.route(order.reversed().map { it.copy(path=it.path.reversed()) },angle,phase)) }
            .filter { it.runs.isNotEmpty() }
    }
    // Production finishes whole blocks: an entry in the middle of a zigzag must not leave its first half for a later return.
    private fun nearBase(preview: Preview): Preview = if (request.continuous) preview else BaseEntry.nearBase(preview, request.basePoint, surface.envelope)
    // Length + section penalty heuristic; not a guaranteed mathematical optimum.
    // Optimized mode without an evaluator: U-turns count, otherwise only length decides.
    // Lawn friendly: the wear of the U-turns weighs on the orientation too (longer passes, rolling U-turns).
    private fun cost(p: Preview) = (request.candidateCost?.invoke(p) ?: (p.meters + p.runs.size * 10 +
        if (mode == CoverageMode.OPTIMIZED) p.connectors * MixedSweep.TURN_COST_M else 0.0)) +
        (if (request.style.rolling) p.runs.sumOf { TurnOptimizer.drive(it, request.speedMps).wear } * LAWN_WEAR_COST_M else 0.0) +
        (if (request.style == TurnStyle.SWEEP) (PivotCount.of(p) + 2 * (p.runs.size - 1).coerceAtLeast(0)) * SWEEP_PIVOT_COST_M else 0.0)

    private class Evaluated(val candidates: List<Pair<Preview,Double>>, val sweepFailure: IllegalArgumentException?,
                            val routeFailure: IllegalArgumentException? = null)

    private companion object {
        /** Lawn friendly: equivalent in metres of one degree of wear ([TurnOptimizer.Drive.wear]): 9 m for a U of two pivots. */
        const val LAWN_WEAR_COST_M = 0.05
        /** Sweep pattern: a pivot weighs like this many metres of driving when the orientation is chosen. */
        const val SWEEP_PIVOT_COST_M = 5.0
    }
}

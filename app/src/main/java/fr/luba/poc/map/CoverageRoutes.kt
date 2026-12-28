package fr.luba.poc.map

import fr.luba.poc.map.CoveragePlanner.factory
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import org.locationtech.jts.geom.Coordinate

/**
 * Routes of one zone for [CoveragePlanner.plan]: the passes of each cell joined by the U-turns of the Turn Optimizer
 * ([route]: zigzag order, one pass in two for Lawn friendly, or the Zamboni order), and the chains of the spiral with
 * the passes of their pockets ([spiral]), driven from the edge or from the centre.
 */
internal class CoverageRoutes(private val request: CoverageRequest, private val surface: CoverageSurface, private val checks: CoverageChecks) {
    // Values read by several steps.
    private val mode = request.mode
    private val spacing = request.spacing
    private val cutWidthM = request.cutWidthM
    private val checkpoint = request.checkpoint
    private val zamboni = request.zamboni
    private val style = request.style
    private val borders = surface.borders
    private val outer = surface.outer
    private val inner = surface.inner

    /**
     * Passes of one cell joined by the U-turns of the Turn Optimizer (the joined path checked again as a whole, as
     * before); a pass that cannot be joined starts a new run. Cost: U-turn scores of [turnStyle], [BREAK_COST] per run.
     */
    private fun join(cellLines: List<SweepLine>): Pair<List<MutableList<Point>>, Double> {
        val runs = mutableListOf<MutableList<Point>>()
        var cost = 0.0
        for (line in cellLines) {
            val run = line.path
            val last = runs.lastOrNull()
            val turn = if (last == null || last.size < 2 || run.size < 2) null
                else if (zamboni) checks.sharedTurn(last[last.size-2], last.last(), run) else checks.verifiedTurn(last[last.size-2], last.last(), run)
            if (last != null && turn != null) {
                last[last.size-1] = turn.points.first()
                last.addAll(turn.points.drop(1)); last.addAll(run.drop(1))
                cost += turn.score(style)
            } else { runs.add(run.toMutableList()); cost += BREAK_COST }
        }
        return runs to cost
    }
    // Zamboni order of each cell, by its passes in sweep order; the same cell driven from its other end reuses it backwards.
    private val zamboniOrders = ConcurrentHashMap<List<List<Point>>, Optional<List<List<Point>>>>()
    private fun zamboniOrder(cellLines: List<SweepLine>): List<SweepLine>? {
        val mirrored = zamboniOrders[cellLines.reversed().map { it.path.reversed() }]
        if (mirrored != null) return mirrored.orElse(null)?.let { order -> order.reversed().map { cellLines[0].copy(path = it.reversed()) } }
        val order = ZamboniOrder.order(cellLines, spacing, TurnOptimizer.FOLLOW_RADIUS_M, { it.path }, { l, p -> l.copy(path = p) },
            { aFrom, aEnd, bStart, bTo -> checks.sharedTurn(aFrom, aEnd, listOf(bStart, bTo))?.score(style) }, BREAK_COST, checkpoint, request.zamboniOptions.blocks)
        zamboniOrders[cellLines.map { it.path }] = Optional.ofNullable(order?.map { it.path })
        return order
    }
    /** [front]: Zamboni order in the regular cells ([ZamboniOrder]), the zigzag elsewhere or when it would cost runs.
     * [applied]: pattern recorded for the zone ([Preview.zoneModes]); the zigzag passes of the Spiral mode are its fallback. */
    fun route(lines: List<SweepLine>, angle: Int, phase: Double = request.sweepOptions?.phase ?: 0.5, front: Boolean = false,
              applied: CoverageMode = if (mode == CoverageMode.SPIRAL) CoverageMode.LINES else mode,
              /** Runs already checked as a whole with the chassis envelope (spiral chains). */
              verified: Set<List<Point>> = emptySet()): Preview {
        // Borders stay separate from the coverage passes: they are counted in the meters (the robot does mow the
        // perimeter) but drawn apart.
        val joined = mutableListOf<MutableList<Point>>()
        val groups=mutableListOf<Int>()
        var connectors = 0
        var reordered = 0
        var i = 0
        while (i < lines.size) {
            var j = i
            while (j + 1 < lines.size && lines[j + 1].cell == lines[i].cell) j++
            val cellLines = lines.subList(i, j + 1)
            // Lawn friendly: passes one in two (wide enough for a rolling U-turn), kept only if it does not cost more
            // runs and U-turns than the zigzag in this cell (long links refused along curved boundaries).
            val zigzag = join(cellLines)
            val skipped = if (!style.rolling || zamboni) {
                null
            } else {
                ((if (style == TurnStyle.SWEEP) {
                    Racetrack.order(cellLines, 2 * TurnOptimizer.FOLLOW_RADIUS_M, TurnOptimizer.MAX_U_LATERAL_M, ::ends, ::driven)
                } else {
                    null
                }) ?: TurnOrder.skip(cellLines, spacing, TurnOptimizer.FOLLOW_RADIUS_M, { it.path }) { l, p -> l.copy(path = p) })
                    .takeIf { it != cellLines }?.let(::join)
            }
            // Zamboni order kept unless it costs more runs or more than the zigzag order (also front-advancing) by the same
            // objective: the order search estimates its U-turns from untrimmed passes, the join drives the real ones.
            val ordered = if (!front) null else zamboniOrder(cellLines)?.let(::join)
                ?.takeIf { it.first.size <= zigzag.first.size && it.second <= zigzag.second + 1e-9 }
            if (ordered != null) reordered++
            val tolerance = if (style == TurnStyle.SWEEP) SWEEP_COST_TOLERANCE else 1.0
            val (runs, _) = ordered ?: if (skipped != null && skipped.second < zigzag.second * tolerance) skipped else zigzag
            runs.forEach { run -> joined.add(run); groups.add(lines[i].cell) }
            connectors += cellLines.size - runs.size
            i = j + 1
        }
        joined.forEach { if (it !in verified) surface.envelope.requirePath(it) }
        val rowsMeters = joined.sumOf { it.zipWithNext().sumOf { (a,b)->a.distance(b) } }
        val borderMeters = borders.sumOf { it.zipWithNext().sumOf { (a,b)->a.distance(b) } }
        return Preview(joined,rowsMeters+borderMeters,angle,connectors,mode,borders,outer,inner,passes=lines.map { it.path },
            skippedBorderLoops=surface.skippedBorderLoops,borderKinds=List(outer) { false }+List(inner) { true },runCellIds=groups,
            borderAnchors=if(request.recordedBoundary) borders.map { it.first() } else emptyList(),
            // One zone: its row phase and the pattern applied, aligned with the zone lists once merged ([MultiZonePlanner.combine]).
            zonePhases=listOf(phase),zoneModes=listOf(applied),
            // Zamboni: cells actually driven in their front-advancing order (none: the zone keeps the zigzag order).
            // Spiral from the centre: chains driven outwards, set by [outward] (0 for the zigzag of a fallback zone).
            zoneReorderedCells=if (zamboni) listOf(reordered) else if (request.centreSpiral) listOf(0) else emptyList(),
            rollingLinks=style == TurnStyle.SWEEP)
    }
    /**
     * Spiral from the centre: the chains of [built] driven backwards, from their innermost ring out to their outer ring,
     * the last chain built first. [SpiralSweep.build] starts its first chain at the edge nearest to the base, so that this
     * chain, now driven last, ends at the edge near the base where the mission ends.
     *
     * Every reversed chain is checked again with [validChain] before use: the surface check reads the same segments
     * both ways, but the chassis envelope is not symmetric in general (a robot whose front and rear overhangs differ
     * sweeps another footprint when a straight is driven backwards, and its pivots at the vertices too). A chain refused
     * backwards keeps its inward direction (already checked by the build) and may be entered from either end, as in the
     * edge direction.
     *
     * Order ([Preview.outwardRuns], applied by the local order): a pocket within one cut and one spacing of the first
     * point of a reversed chain is its core (the centre its innermost ring leaves); the chain waits for its core and for
     * the chains that continue it inwards ([SpiralSweep.Result.parents]: the rings inside a split), so that every part
     * is mowed from its centre out. A chain, its core and the chains inside it share one cell (finished before another
     * block); the U-turns are joined before (a chain stays one run, never joined to a pocket pass). Other pockets
     * (sharp corners, thin lobes) keep their own cells, as in the edge direction.
     */
    private fun outward(built: SpiralSweep.Result): Preview {
        val count = built.chains.size
        val reach = max(spacing, cutWidthM) + spacing
        // Chain k of the mission is chain count - 1 - k of the build.
        val chains = built.chains.asReversed().map { chain -> chain.asReversed().toList().takeIf(checks::validChain)?.let { it to true } ?: (chain to false) }
        fun parent(k: Int) = built.parents.getOrNull(count - 1 - k)?.let { count - 1 - it }
        fun root(k: Int): Int { var r = k; while (true) r = parent(r) ?: return r }
        val owners = built.pockets.map { pocket ->
            chains.indices.filter { chains[it].second }.map { k ->
                val start = chains[k].first.first()
                k to pocket.distance(factory.createPoint(Coordinate(start.x, start.y)))
            }.filter { it.second <= reach }.minByOrNull { it.second }?.first
        }
        val lines = mutableListOf<SweepLine>()
        val coreOf = HashMap<Int, Int>()
        var cell = count
        fun fill(pocket: Int, owner: Int?) {
            for (passes in SpiralSweep.fill(built.pockets[pocket], spacing, checks::valid)) {
                val id = cell++
                owner?.let { coreOf[id] = it }
                passes.forEachIndexed { row, raw -> lines.add(SweepLine(if (row % 2 == 0) raw else raw.reversed(), id)) }
            }
        }
        chains.forEachIndexed { k, (path, _) ->
            owners.indices.filter { owners[it] == k }.forEach { fill(it, k) }
            lines.add(SweepLine(path, k))
        }
        owners.indices.filter { owners[it] == null }.forEach { fill(it, null) }
        val routed = route(lines, 0, applied = CoverageMode.SPIRAL, verified = chains.map { it.first }.toHashSet())
        // Chain of each run: the chain itself or the chain whose core it mows.
        val chainOf = routed.runCellIds.map { if (it < count) it else coreOf[it] }
        val outward = routed.runCellIds.indices.filter { routed.runCellIds[it] < count && chains[routed.runCellIds[it]].second }.associateWith { i ->
            val k = routed.runCellIds[i]
            routed.runCellIds.indices.filter { j -> j != i && (routed.runCellIds[j] >= count && chainOf[j] == k ||
                routed.runCellIds[j] < count && parent(routed.runCellIds[j]) == k) }.toSet()
        }
        return routed.copy(runCellIds = routed.runCellIds.indices.map { i -> chainOf[i]?.let(::root) ?: routed.runCellIds[i] },
            outwardRuns = outward, outwardReachM = reach, zoneReorderedCells = listOf(outward.size))
    }
    /**
     * Spiral: the chains of [SpiralSweep] (one cell each) then the zigzag passes of its pockets (one cell per pocket
     * part), every chain checked like the passes (safe surface and chassis envelope); null when it cannot be built.
     */
    fun spiral(): Pair<SpiralSweep.Result, Preview>? {
        val built = SpiralSweep.build(surface.inset, spacing, max(spacing, cutWidthM), TurnOptimizer.FOLLOW_RADIUS_M, request.basePoint,
            checks::validChain, checkpoint) ?: return null
        if (request.spiralDirection == SpiralDirection.FROM_CENTRE) return try { built to outward(built) } catch (e: IllegalArgumentException) { null }
        val lines = built.chains.mapIndexed { cell, path -> SweepLine(path, cell) }.toMutableList()
        var cell = built.chains.size
        for (pocket in built.pockets) for (passes in SpiralSweep.fill(pocket, spacing, checks::valid)) {
            val id = cell++
            passes.forEachIndexed { row, raw -> lines.add(SweepLine(if (row % 2 == 0) raw else raw.reversed(), id)) }
        }
        return try { built to route(lines, 0, applied = CoverageMode.SPIRAL, verified = built.chains.toHashSet()) }
            catch (e: IllegalArgumentException) { null }
    }

    private fun ends(line: SweepLine) = listOf(line.path.first(), line.path.last())
    private fun driven(line: SweepLine, ends: List<Point>) = if (ends.first() == line.path.first()) line else line.copy(path = line.path.reversed())

    private companion object {
        /** Cost of a pass that cannot be joined to the previous one ([TurnPlan.score] units): a transit between two runs. */
        const val BREAK_COST = 60.0
        /** Sweep pattern: racetrack order kept up to this times the zigzag cost (prefers rolling U-turns over pivots). */
        const val SWEEP_COST_TOLERANCE = 2.0
    }
}

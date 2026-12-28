package fr.luba.poc.map

import fr.luba.poc.i18n.tr
import fr.luba.poc.map.CoveragePlanner.factory
import fr.luba.poc.map.CoveragePlanner.polygon
import fr.luba.poc.obstacles.RobotEnvelope
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.atan2
import kotlin.math.max
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Geometry as JtsGeometry
import org.locationtech.jts.geom.prep.PreparedGeometryFactory
import org.locationtech.jts.operation.union.UnaryUnionOp

/**
 * Checks of the paths of one zone for [CoveragePlanner.plan]: a segment or a pass on the surface of the passes
 * ([CoverageSurface.inset]) and inside the chassis envelope, a spiral chain, a U-turn of the Turn Optimizer with the
 * pass it leads to, the border loops. Shared by the orientations evaluated in parallel.
 */
internal class CoverageChecks(private val request: CoverageRequest, private val surface: CoverageSurface) {
    // Values read by several checks.
    private val recordedBoundary = request.recordedBoundary
    private val robot = request.robot
    private val envelope = surface.envelope

    private val navigableCoverage = PreparedGeometryFactory.prepare(surface.inset.buffer(1e-7))
    // Shared by the orientations evaluated in parallel: concurrent table
    // (a possible double computation gives the same exact result).
    private val safeSegments = ConcurrentHashMap<Pair<Point, Point>, Boolean>()
    fun safe(a: Point, b: Point): Boolean {
        val key = if (a.x < b.x || (a.x == b.x && a.y <= b.y)) a to b else b to a
        return safeSegments.getOrPut(key) {
            if (!recordedBoundary) Geometry.safe(a,b,request.zone,surface.allHoles,surface.clearance)
            else navigableCoverage.covers(factory.createLineString(arrayOf(Coordinate(a.x,a.y),Coordinate(b.x,b.y)))) &&
                envelope.pathCollision(listOf(a,b)) == null
        }
    }
    fun valid(run: List<Point>) = run.size >= 2 && run.zipWithNext().all { (a,b) -> safe(a,b) }
    /** Spiral piece: the checks of [valid] plus the chassis envelope along the whole path (pivots at its vertices
     * included), the surface read once for the whole line on a recorded boundary (thousands of short segments). */
    fun validChain(path: List<Point>): Boolean = path.size >= 2 &&
        (if (!recordedBoundary) path.zipWithNext().all { (a,b) -> safe(a,b) }
            else navigableCoverage.covers(factory.createLineString(path.map { Coordinate(it.x,it.y) }.toTypedArray()))) &&
        envelope.pathCollision(path) == null
    // U-turns: the candidates are checked like the joined passes (safe surface, chassis envelope); "roomy" the same
    // with the footprint [TurnOptimizer.RISK_MARGIN_M] further from the physical boundary.
    private val roomyEnvelope by lazy { TrajectoryEnvelope(surface.physicalFree.buffer(-TurnOptimizer.RISK_MARGIN_M, 16), robot) }
    // Sweep: the swath the outer loops mow; a U-turn may give up pass ends lying in it ("turn before" rather than pivot).
    private val sweepLoopSwath: ((Point) -> Boolean)? =
        if (request.style == TurnStyle.SWEEP && surface.drivenOuterLoops.isNotEmpty() && request.mode != CoverageMode.ZAMBONI) {
            val lines = surface.drivenOuterLoops.map { ring ->
                factory.createLineString(ring.map { Coordinate(it.x, it.y) }.toTypedArray())
            }
            val swath = PreparedGeometryFactory.prepare(
                UnaryUnionOp.union(lines).buffer(max(0.0, max(request.spacing, request.cutWidthM) / 2 - TurnOptimizer.SWEPT_TOLERANCE_M), 8),
            )
            ({ p: Point -> swath.covers(factory.createPoint(Coordinate(p.x, p.y))) })
        } else {
            null
        }
    private val sweepTurns = request.style == TurnStyle.SWEEP && request.mode != CoverageMode.ZAMBONI
    private val turnContext = TurnOptimizer.TurnContext(request.spacing, request.speedMps.coerceIn(0.05, 1.0),
        drivable = { path -> valid(path) && envelope.pathCollision(path) == null },
        roomy = { path -> roomyEnvelope.pathCollision(path) == null }, robot = robot, cutWidthM = max(request.spacing, request.cutWidthM),
        // Zamboni: oblique U-turns along the slanted borders ([TurnOptimizer.OBLIQUE_UNSWEPT_M]), following them in the band.
        // Sweep too: oblique U-turns along slanted borders rather than pivots.
        obliqueUnsweptM = if ((request.mode == CoverageMode.ZAMBONI && request.zamboniOptions.obliqueTurns) || sweepTurns) {
            TurnOptimizer.OBLIQUE_UNSWEPT_M
        } else {
            0.0
        },
        alongBorder = if (recordedBoundary) alongBorder(surface.physicalFree, surface.area, request.holes, request.outerOffsetM, robot) else null,
        maxTrimM = if (sweepTurns) TurnOptimizer.SWEEP_MAX_TRIM_M else TurnOptimizer.MAX_TRIM_M,
        covered = sweepLoopSwath,
        noPivots = sweepTurns)
    /** Best possible U-turn for [CoverageRequest.style] from the pass ending [aFrom] → [aEnd] into [run], checked as a whole with the
     * pass it leads to (safe surface, chassis envelope); null when none fits. */
    fun verifiedTurn(aFrom: Point, aEnd: Point, run: List<Point>): TurnPlan? =
        TurnOptimizer.candidates(aFrom, aEnd, run[0], run[1], turnContext)
            .filter { it.possible }.sortedBy { it.score(request.style) }.firstOrNull { plan -> joinsSafely(plan, aFrom, run, ::safe, envelope) }
    // Zamboni: the same U-turn is asked by the zigzag ranking, the order search and the final join, from orientations
    // evaluated in parallel (concurrent table; a double computation gives the same result).
    private val turns = ConcurrentHashMap<Triple<Point, Point, List<Point>>, Optional<TurnPlan>>()
    fun sharedTurn(aFrom: Point, aEnd: Point, run: List<Point>): TurnPlan? =
        turns.getOrPut(Triple(aFrom, aEnd, run)) { Optional.ofNullable(verifiedTurn(aFrom, aEnd, run)) }.orElse(null)

    /**
     * Border loops checked before any pass: on the surface of the passes unless the boundary is recorded, every border
     * inside the chassis envelope, closing pivot included; on a recorded boundary also inside the zone, out of the
     * no-go zones and clear of the local obstacles.
     */
    fun requireDrivableBorders() {
        val borders = surface.borders
        require((if (recordedBoundary) emptyList() else borders).all(::valid)) { tr("Unsafe border: increase the margin", "Bordure non sûre : augmenter la marge") }
        if (recordedBoundary) borders.forEach { run ->
            run.zipWithNext().forEach { (a,b) ->
                val segment = factory.createLineString(arrayOf(Coordinate(a.x,a.y),Coordinate(b.x,b.y)))
                require(surface.area.covers(segment) && request.holes.none { polygon(it).intersects(segment) }) {
                    tr("Border outside the allowed recorded passage", "Bordure hors du passage enregistré autorisé") }
                require(request.obstacles.none { disc -> Geometry.distance(Point(disc.x,disc.y),a,b) < disc.radiusM }) {
                    tr("Local obstacle on the border", "Obstacle local sur la bordure") }
            }
        }
        borders.forEach { run ->
            val firstHeading = Math.toDegrees(atan2(run[1].y-run[0].y, run[1].x-run[0].x))
            envelope.requirePath(run, finalHeading = firstHeading)
        }
    }

    private companion object {
        /**
         * Recorded boundary: check of a rolling U that follows the border into the band of its loops
         * ([TurnOptimizer.TurnContext.alongBorder]), the chassis at the set margin of the loops from the recorded zone and
         * no-go zones, not from the physical area, which takes [RecordedBoundary.PHYSICAL_TOLERANCE_M] around them (a thin
         * no-go zone even vanishes from it). The band is built at the first check: only the Zamboni oblique U-turns ask.
         */
        private fun alongBorder(physicalFree: JtsGeometry, area: JtsGeometry, holes: List<List<Point>>, outerOffsetM: Double,
                                robot: RobotEnvelope): (List<Point>) -> Boolean {
            val band by lazy {
                holes.fold(physicalFree.intersection(area)) { band, hole -> band.difference(polygon(hole)) }.buffer(-outerOffsetM, 16)
                    .takeIf { !it.isEmpty }?.let { TrajectoryEnvelope(it, robot) }
            }
            return { path -> band?.let { it.pathCollision(path) == null } == true }
        }

        /**
         * U-turn [plan] from the pass ending at [aFrom] into [run], checked as a whole: on the surface of the passes ([safe]),
         * only its passes when it follows the border (the manoeuvre is checked in the band by the Turn Optimizer), and
         * inside the chassis [envelope].
         */
        private fun joinsSafely(plan: TurnPlan, aFrom: Point, run: List<Point>, safe: (Point, Point) -> Boolean, envelope: TrajectoryEnvelope): Boolean {
            val joined = listOf(aFrom) + plan.points + run.drop(1)
            val onSurface = if (!plan.alongBorder) listOf(joined) else listOf(listOf(aFrom, plan.points.first()), listOf(plan.points.last()) + run.drop(1))
            return onSurface.all { path -> path.zipWithNext().all { (a,b) -> a.distance(b) < 1e-9 || safe(a,b) } } && envelope.pathCollision(joined) == null
        }
    }
}

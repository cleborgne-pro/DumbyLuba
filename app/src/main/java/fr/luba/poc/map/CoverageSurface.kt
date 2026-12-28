package fr.luba.poc.map

import fr.luba.poc.i18n.tr
import fr.luba.poc.map.CoveragePlanner.factory
import fr.luba.poc.map.CoveragePlanner.parts
import fr.luba.poc.map.CoveragePlanner.points
import fr.luba.poc.map.CoveragePlanner.polygon
import fr.luba.poc.obstacles.ObstacleDisc
import kotlin.math.*
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Geometry as JtsGeometry
import org.locationtech.jts.geom.Polygon

/**
 * Geometry of one zone for [CoveragePlanner.plan], built in this order from its [CoverageRequest]: the physical area of
 * the chassis with its envelope, the free area (the zone less the no-go zones and the obstacle reserves), the border
 * loops, then the area where the passes may end ([inset]). The loops are rings offset from the boundaries, or, on a
 * recorded boundary, loops kept only where the chassis can drive them ([keepManeuverableLoops]) and anchored where they
 * can be entered ([anchorLoops]); the passes then end behind them ([recordedCoverage]).
 */
internal class CoverageSurface(request: CoverageRequest) {
    // Request values read by the steps.
    private val zone = request.zone
    private val holes = request.holes
    private val spacing = request.spacing
    private val mode = request.mode
    private val obstacles = request.obstacles
    private val robot = request.robot
    private val recordedBoundary = request.recordedBoundary
    private val outerOffsetM = request.outerOffsetM
    private val outerOffset = request.outerOffset
    private val outerPasses = request.outerPasses
    private val holePasses = request.holePasses

    val area: Polygon = polygon(zone)

    init {
        require(area.envelopeInternal.width < 500 && area.envelopeInternal.height < 500) { tr("Zone too large for this POC", "Zone trop grande pour ce POC") }
    }

    // Reserve the corners during pivots, even if the requested margin is smaller.
    val clearance = max(request.margin, robot.turnClearanceM + 0.01)
    val allHoles = holes + obstacles.map { plannerHole(it, clearance) }
    val physicalFree: JtsGeometry = physicalArea()
    val envelope = TrajectoryEnvelope(physicalFree, robot)
    val free: JtsGeometry = freeArea()

    /**
     * Area where the passes may end: the free area less the margin, its extra reserve keeping the chords of the buffer
     * arcs outside the requested margin; on a recorded boundary, the area behind the border loops ([recordedCoverage]).
     */
    var inset: JtsGeometry = free.buffer(-(clearance + 0.02), 16)
        private set

    init {
        require(!inset.isEmpty) { tr("No route possible with this margin", "Aucun trajet possible avec cette marge") }
    }

    private val outerRings = mutableListOf<List<Point>>()
    private val noGoRings = mutableListOf<List<Point>>()

    /** Border loops left out: a no-go zone too close to the boundary for the chassis, a loop it cannot drive. */
    var skippedBorderLoops = 0
        private set
    // Centers allowed for a border loop: chassis inside the zone (boundary = side of the chassis), like the navigation
    // area that validates the mission again ([fr.luba.poc.simulation.TrajectoryPlanner.safe]). A no-go loop merely
    // contained in the zone could pass closer than half a width to the boundary (2026-10-15, Fosse at 20 cm: loop
    // 21 cm from the boundary, "Trajet hors de la surface sûre" at preparation).
    private val chassisArea by lazy { area.buffer(-(RecordedBoundary.centerInsetM(robot) - 1e-5), 16) }

    init {
        if (request.withBorders) addOffsetRings()
        if (request.withBorders && recordedBoundary) {
            addRecordedOuterLoops()
            addRecordedNoGoLoops()
        }
        if (recordedBoundary) {
            keepManeuverableLoops()
            anchorLoops()
        }
    }

    /** Sweep pattern: outer loops driven as one spiral, without the pivots between rings. Coverage keeps using [outerRings]. */
    val drivenOuterLoops: List<List<Point>> =
        if (request.style == TurnStyle.SWEEP && mode != CoverageMode.TOUR && mode != CoverageMode.ZAMBONI && mode != CoverageMode.SPIRAL) {
            SpiralLoops.chain(outerRings, envelope, valid = ::validSpiralDrift)
        } else {
            outerRings
        }

    /** Border loops: the [outer] loops of the boundary first, then the [inner] loops of the no-go zones. */
    val borders = drivenOuterLoops + noGoRings
    val outer = drivenOuterLoops.size
    val inner = noGoRings.size

    private fun validSpiralDrift(path: List<Point>): Boolean = path.zipWithNext().all { (a, b) ->
        if (recordedBoundary) {
            val segment = factory.createLineString(arrayOf(Coordinate(a.x, a.y), Coordinate(b.x, b.y)))
            area.covers(segment) && holes.none { polygon(it).intersects(segment) } &&
                obstacles.none { disc -> Geometry.distance(Point(disc.x, disc.y), a, b) < disc.radiusM }
        } else {
            Geometry.safe(a, b, zone, allHoles, clearance)
        }
    }

    init {
        if (recordedBoundary && mode != CoverageMode.TOUR) inset = recordedCoverage()
    }

    /** Full loop ([CoverageMode.TOUR]): the border loops alone, refused when one of them is missing. */
    fun tour(): Preview {
        require(borders.isNotEmpty() && skippedBorderLoops == 0) { tr("Incomplete boundary: no safe loop for this zone", "Contour incomplet : aucun tour sûr pour cette zone") }
        return Preview(emptyList(), borders.sumOf { run -> run.zipWithNext().sumOf { (a,b) -> a.distance(b) } },
            0, 0, mode, borders, outer, 0, startWithBorders=true, borderKinds=List(outer) { false },borderAnchors=if(recordedBoundary) borders.map { it.first() } else emptyList())
    }

    /** Physical area of the chassis: the zone less the no-go zones and the obstacles (boundaries = side of the chassis). */
    private fun physicalArea(): JtsGeometry {
        var physicalFree: JtsGeometry = if (recordedBoundary) RecordedBoundary.physicalArea(zone, robot) else area
        holes.forEach { physicalFree = physicalFree.difference(if (recordedBoundary) RecordedBoundary.forbiddenArea(it, robot) else polygon(it)) }
        // These discs already include the chassis radius: remove it for the physical simulation.
        obstacles.forEach { disc ->
            val radius = max(0.0001, disc.radiusM - robot.turnClearanceM)
            val physical = factory.createPoint(Coordinate(disc.x, disc.y)).buffer(radius / cos(Math.PI / 64), 16)
            physicalFree = physicalFree.difference(physical)
        }
        return physicalFree
    }

    private fun freeArea(): JtsGeometry {
        var free: JtsGeometry = area
        allHoles.forEach { free = free.difference(polygon(it)) }
        return free
    }

    /**
     * Planning hole of a reserve disc: the disc already describes the perimeter of the robot reference point (physical
     * radius + safety margin + turning envelope). The hole is reduced by the planner margin — corrected for the inscribed
     * polygon — so that after this margin the route holds exactly the disc, without double counting.
     */
    private fun plannerHole(disc: ObstacleDisc, margin: Double): List<Point> {
        val correction = cos(Math.PI / OBSTACLE_SEGMENTS)
        val radius = max(0.05, (disc.radiusM - margin) / correction)
        return (0 until OBSTACLE_SEGMENTS).map { index ->
            val angle = 2.0 * Math.PI * index / OBSTACLE_SEGMENTS
            Point(disc.x + radius * cos(angle), disc.y + radius * sin(angle))
        }
    }

    /**
     * Concentric rings: pass k is one more ring, shifted inwards by k*spacing. Pass 0 stays the safe boundary
     * (margin); the following ones are therefore always further from the boundaries, never closer.
     */
    private fun addOffsetRings() {
        val passes = maxOf(outerPasses, holePasses)
        for (k in 0 until passes) {
            val ring = if (k == 0) inset else free.buffer(-(clearance + 0.02 + k * spacing), 16)
            if (ring.isEmpty) break
            parts(ring).filterIsInstance<Polygon>().forEach { poly ->
                if (!recordedBoundary && k < outerPasses) outerRings.add(points(poly.exteriorRing))
                if (!recordedBoundary && k < holePasses) for (i in 0 until poly.numInteriorRing) noGoRings.add(points(poly.getInteriorRingN(i)))
            }
        }
    }

    /**
     * Recorded boundary: one outer loop per pass. The straight portions run along the boundary; reserve the overhang
     * during pivots. Round the corners inwards, then check each chassis pivot.
     */
    private fun addRecordedOuterLoops() {
        for (k in 0 until outerPasses) {
            val distance = outerOffset + k * spacing
            val radius = RecordedBoundary.ringRoundingM(robot)
            var ring = area.buffer(-(radius + distance), 16).buffer(radius, 16).intersection(area)
            // Chassis outside the no-go zones (boundary = side of the chassis), without the zigzag margin that would
            // artificially close the passages at the periphery.
            // Along a no-go zone, same margin as along the boundary (fixed 5 cm before, 2026-10-14).
            holes.forEach { ring = ring.difference(polygon(it).buffer(distance, 16)) }
            obstacles.forEach { ring = ring.difference(polygon(plannerHole(it,clearance)).buffer(clearance + 0.02,16)) }
            if (ring.isEmpty) break
            parts(ring).filterIsInstance<Polygon>().forEach { poly -> outerRings.add(points(poly.exteriorRing)) }
        }
    }

    /**
     * Recorded boundary: for each no-go pass, one loop around each group of no-go zones too close to be bypassed apart, in
     * the order of the map; none for a group that straddles the boundary or leaves the chassis no room inside the zone
     * ([skippedBorderLoops]).
     */
    private fun addRecordedNoGoLoops() {
        // Reserve of the learned obstacles, the same as the one removed from the outer loops.
        val obstacleReserves = obstacles.map { polygon(plannerHole(it,clearance)).buffer(clearance + 0.02,16) }
        val noGoPolygons = holes.map(::polygon).filter { it.intersects(area) }
        for (k in 0 until holePasses) {
            // Center at half a width plus the outer loop margin of the boundary: the chassis stays outside the no-go zone
            // (fixed 5 cm before: bumper contacts with a wider set margin, 2026-10-14). No-go zones closer than twice this
            // distance are bypassed together: a separate loop would pass too close to the neighbour.
            val distance = RecordedBoundary.noGoLoopOffsetM(robot, k, spacing, outerOffsetM)
            if (noGoPolygons.isEmpty()) break
            var ring = org.locationtech.jts.operation.union.UnaryUnionOp.union(noGoPolygons.map { it.buffer(distance, 16) })
            // A learned obstacle touching the no-go border is bypassed on the outside (same reserve as for the outer loops)
            // instead of being crossed.
            obstacleReserves.filter { it.intersects(ring) }.forEach { ring = ring.union(it) }
            // Order of the map's no-go zones (the union loses it): it guides the mowing order of the borders.
            parts(ring).filterIsInstance<Polygon>().sortedBy { poly ->
                noGoPolygons.indexOfFirst { poly.covers(it) }.let { if (it < 0) Int.MAX_VALUE else it }
            }.forEach { poly ->
                val inside = noGoPolygons.filter { poly.covers(it) }
                // Only no-go zones fully inside the zone get a loop; a no-go zone straddling the boundary gets none.
                val covered = inside.count { area.covers(it) }
                if (covered == 0) return@forEach
                if (covered < inside.size || !chassisArea.covers(poly.exteriorRing)) {
                    // Loop outside the zone (no-go zone near the boundary, no room for the chassis in between): no loop, the outer
                    // loop already runs along this side and the zigzags keep the reserve.
                    skippedBorderLoops += covered
                    return@forEach
                }
                noGoRings.add(points(poly.exteriorRing))
            }
        }
    }

    /**
     * Recorded boundaries may contain very short angles: the reference point path is allowed, but the rectangle pivot is
     * not necessarily. Each loop is offset only as much as the chassis needs, without hiding a collision, or dropped
     * ([skippedBorderLoops]).
     */
    private fun keepManeuverableLoops() {
        val exclusionPolygons = holes.map(::polygon)
        fun maneuverable(path: List<Point>, outer: Boolean): List<List<Point>> {
            fun valid(candidate: List<Point>): Boolean {
                if (candidate.size < 4) return false
                val line = factory.createLineString(candidate.map { Coordinate(it.x,it.y) }.toTypedArray())
                if (!chassisArea.covers(line) || exclusionPolygons.any { it.intersects(line) }) return false
                val heading = Math.toDegrees(atan2(candidate[1].y-candidate[0].y,candidate[1].x-candidate[0].x))
                return envelope.pathCollision(candidate, finalHeading=heading) == null
            }
            if (valid(path)) return listOf(path)
            val contour = polygon(path)
            val rounded = if (outer) contour.buffer(-robot.lengthM,16).buffer(robot.lengthM,16) else contour
            if (outer && rounded.isEmpty) {
                skippedBorderLoops++
                return emptyList()
            }
            for (step in 0..30) {
                val adjusted = rounded.buffer((if (outer) -1 else 1)*step*0.02,16)
                val polygons = parts(adjusted).filterIsInstance<Polygon>().filterNot { it.isEmpty }
                if (polygons.isEmpty()) continue
                val candidates = polygons.map { points(it.exteriorRing) }
                if (candidates.all(::valid)) return candidates
            }
            // Loop not drivable for the chassis (boundary = side of the robot: passage too narrow, no-go, obstacle): dropped,
            // the zigzags keep their reserve and the coverage is still evaluated; the mowing is no longer refused as a
            // whole.
            skippedBorderLoops++
            return emptyList()
        }
        val safeOuter = outerRings.flatMap { maneuverable(it,true) }
        val safeNoGo = noGoRings.flatMap { maneuverable(it,false) }
        outerRings.clear(); outerRings.addAll(safeOuter)
        noGoRings.clear(); noGoRings.addAll(safeNoGo)
    }

    /** Loop start/end on a point where the entry and exit can pivot without collision. */
    private fun anchorLoops() {
        outerRings.indices.forEach { outerRings[it] = LoopAnchor.anchor(outerRings[it], envelope) }
        noGoRings.indices.forEach { noGoRings[it] = LoopAnchor.anchor(noGoRings[it], envelope) }
    }

    /**
     * Recorded boundary: area of the pass ends, never closer to a boundary than its loop (2026-10-14: bumper contacts
     * along the border).
     * Behind the outer loop, half a cut; behind a no-go loop, a quarter (30 cm nominal overlap). Without a loop (none
     * requested, or dropped): at the loop distance + half a cut, set margin included (half a cut only before, margin
     * ignored).
     * Use the loops actually drivable, including their manoeuvre offsets.
     */
    private fun recordedCoverage(): JtsGeometry {
        val overlapInset = robot.cutWidthM / 2
        val noGoOverlapInset = robot.cutWidthM / 4
        val bareInset = outerOffset + overlapInset
        val outerPolygons = outerRings.map(::polygon)
        val innermost = outerPolygons.filter { p -> outerPolygons.none { q ->
            q.area < p.area-1e-8 && p.covers(q)
        } }
        var coverage: JtsGeometry = if (outerRings.isEmpty()) area.buffer(-bareInset,16)
            else org.locationtech.jts.operation.union.UnaryUnionOp.union(innermost)
                .buffer(-overlapInset,16)
        // The notches of the outer border do not define the cutting area: restore the drivable pockets behind the no-go
        // zones, with a full pivot reserve.
        // Behind a loop, the pockets follow its corner rounding (2026-10-15: without it, passes went up to the loop, or even
        // beyond, in the corners and narrow lobes that the loop cuts).
        val pocketInset = outerOffset + (if (outerRings.isEmpty()) 0 else max(0,outerPasses-1))*spacing + overlapInset
        val rounding = RecordedBoundary.ringRoundingM(robot)
        val pocketArea = if (outerRings.isEmpty()) area.buffer(-pocketInset,16)
            else area.buffer(-(rounding + pocketInset),16).buffer(rounding,16).intersection(area)
        val safePockets = physicalFree.buffer(-(robot.turnClearanceM + 0.01),16).intersection(pocketArea)
        coverage = coverage.union(safePockets)
        // Pass ends in the middle of the outer loop band: never closer than half a cut to its trace, even where the loop
        // was moved inwards to manoeuvre.
        if (outerRings.isNotEmpty()) coverage = coverage.difference(org.locationtech.jts.operation.union.UnaryUnionOp.union(
            outerRings.map { ring -> factory.createLineString(ring.map { Coordinate(it.x,it.y) }.toTypedArray()) }).buffer(overlapInset - 0.005,16))
        // Pivot at a pass end facing a no-go zone: the front corners sweep the pivot radius (43 cm), not just the bumper
        // (34.5 cm). The center stays at this radius plus the set boundary margin, so that the whole pivot keeps the margin
        // (2026-10-15: pass ends at 60.6 cm, corners at 17.6 cm from a no-go zone set to 25 cm, contacts).
        val noGoPivotInset = robot.turnClearanceM + outerOffsetM + 0.01
        holes.forEach { hole ->
            val exclusion = polygon(hole)
            val loops = noGoRings.filter { polygon(it).covers(exclusion) }
            val reserved = if (loops.isEmpty()) exclusion.buffer(bareInset,16)
                else org.locationtech.jts.operation.union.UnaryUnionOp.union(loops.map(::polygon)).buffer(noGoOverlapInset,16)
            coverage = coverage.difference(reserved.union(exclusion.buffer(noGoPivotInset,16)))
        }
        obstacles.forEach { coverage = coverage.difference(polygon(plannerHole(it,clearance)).buffer(clearance+0.02,16)) }
        // Recorded boundary = side of the chassis: pass ends at the pivot radius of the physical area (edges, no-go zones,
        // obstacles), the chassis pivots there without leaving the zone or entering a no-go zone.
        coverage = coverage.intersection(physicalFree.buffer(-(robot.turnClearanceM + 0.02),16))
        require(!coverage.isEmpty) { tr("No coverage space left after the border loops", "Aucun espace de couverture après les tours de bordure") }
        return coverage
    }

    private companion object {
        const val OBSTACLE_SEGMENTS = 64
    }
}

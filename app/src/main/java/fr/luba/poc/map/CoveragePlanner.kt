package fr.luba.poc.map

import fr.luba.poc.i18n.tr
import fr.luba.poc.obstacles.ObstacleDisc
import fr.luba.poc.obstacles.RobotEnvelope
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Geometry as JtsGeometry
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.LineString
import org.locationtech.jts.geom.Polygon

enum class CoverageMode(private val en: String, private val fr: String) {
    LINES("Simple", "Simple"), CHECKERBOARD("Checkerboard", "Damier"), TOUR("Full loop", "Grand tour"),
    SURVEY_GRID("Signal grid", "Quadrillage des signaux"),
    /** Zigzag whose orientation may change from one part of the zone to another. */
    OPTIMIZED("Optimized", "Optimisé"),
    /** Zigzag passes driven in a front-advancing order with rolling U-turns ([ZamboniOrder]). Appended: persisted by name. */
    ZAMBONI("Zamboni", "Zamboni"),
    /** Passes parallel to the contour joined into inward spirals ([SpiralSweep]), zigzag in the pockets. Appended: persisted by name. */
    SPIRAL("Spiral", "Spirale"),
    /**
     * Sweep pattern for robots that tear the lawn when they pivot: planned as [LINES] with [TurnStyle.SWEEP] (racetrack
     * passes, spiral outer loops, orientation by pivot count). A choice of the interface only: the planner never sees
     * it. Appended: persisted by name.
     */
    SWEEP("Sweep", "Balayage");
    /** Display label in the interface language. */
    val label: String get() = tr(en, fr)
    val isSurvey: Boolean get() = this == TOUR || this == SURVEY_GRID
}

/** Experimental parameters; null keeps exactly the historical search. */
data class SweepOptions(val angles: List<Int>, val phase: Double = 0.5,
    val decompose: ((JtsGeometry) -> List<JtsGeometry>)? = null) {
    init { require(angles.isNotEmpty() && angles.all { it in 0..179 } && phase in 0.1..0.9) }
}

/** Metric computation only: never a robot command. */
object CoveragePlanner {
    internal val factory = GeometryFactory()

    internal fun polygon(points: List<Point>): Polygon {
        require(points.size >= 3 && points.all { it.x.isFinite() && it.y.isFinite() }) { tr("Invalid boundary", "Contour invalide") }
        val coords = points.map { Coordinate(it.x,it.y) }.toMutableList()
        if (!coords.first().equals2D(coords.last())) coords.add(Coordinate(coords.first()))
        val polygon = factory.createPolygon(coords.toTypedArray())
        require(polygon.isValid && polygon.area > 0) { tr("Self-crossing boundary or zero area", "Contour croisé ou surface nulle") }
        return polygon
    }
    /**
     * Area of the chosen zones, without double counting or outer exclusions. Shown by the home screen and the task
     * pages while they are composed: an outline JTS rejects (crossing itself, zero area) is repaired as the map layers
     * repair it, or counted for nothing, instead of throwing there (the app then crashed at every launch).
     */
    fun selectedArea(map: RobotMap, zoneIds: Set<Long>): Double {
        val zones = map.shapes.filter { it.kind == ShapeKind.ZONE && it.id in zoneIds }.mapNotNull { areaShape(it.points) }
        if (zones.isEmpty()) return 0.0
        return try {
            var surface: JtsGeometry = zones.first()
            zones.drop(1).forEach { surface = surface.union(it) }
            map.shapes.filter { it.excludes }.mapNotNull { areaShape(it.points) }.forEach { surface = surface.difference(it) }
            surface.area
        } catch (_: RuntimeException) { zones.sumOf { it.area } }
    }
    /** [polygon] of an outline, or its repair by a zero buffer when JTS rejects it; null if nothing usable is left. */
    private fun areaShape(points: List<Point>): JtsGeometry? = try { polygon(points) } catch (_: IllegalArgumentException) {
        val ring = points.filter { it.x.isFinite() && it.y.isFinite() }.map { Coordinate(it.x, it.y) }
        if (ring.size < 3) null
        else runCatching { factory.createPolygon((ring + Coordinate(ring.first())).toTypedArray()).buffer(0.0) }.getOrNull()?.takeIf { it.area > 0 }
    }

    internal fun points(line: LineString) = line.coordinates.map { Point(it.x,it.y) }
    internal fun parts(geometry: JtsGeometry): List<JtsGeometry> =
        if (geometry.numGeometries == 1 && geometry.getGeometryN(0) === geometry) listOf(geometry)
        else (0 until geometry.numGeometries).flatMap { parts(geometry.getGeometryN(it)) }

    /** Historical outer loop offset (test reference); the interface offers more. */
    const val RECORDED_OUTER_OFFSET_M = 0.08
    const val MAX_OUTER_OFFSET_M = 1.0
    /** Distance between the outer loop and the end of the passes: half a cut, adjoining cuts. */
    const val ZIGZAG_LOOP_INSET_M = Geometry.CUT_WIDTH_M / 2

    /**
     * Route of one zone (passes, border loops and their order), never a robot command. The [CoverageRequest] is checked,
     * the [CoverageSurface] built (free area, chassis envelope, border loops, area of the pass ends) and its loops
     * checked ([CoverageChecks]); a full loop ([CoverageMode.TOUR]) ends there, the other modes search the cheapest
     * orientation ([CoverageSearch]) over the passes of [CoverageSweep] joined by [CoverageRoutes].
     */
    fun plan(zone: List<Point>, holes: List<List<Point>>, spacing: Double, margin: Double,
             mode: CoverageMode, includeBorders: Boolean,
             borderPasses: Int = 1, noGoPasses: Int = 1, obstacles: List<ObstacleDisc> = emptyList(),
             robot: RobotEnvelope = RobotEnvelope.LUBA2, recordedBoundary: Boolean = false, basePoint: Point? = null,
             onProgress: (Preview) -> Unit = {}, sweepOptions: SweepOptions? = null,
             continuous: Boolean = false, candidateCost: ((Preview) -> Double)? = null,
             /** Called in the order of the orientations, on the calling thread. */
             observeCandidate: ((Preview) -> Unit)? = null,
             /** Recorded boundary: margin between the side of the chassis and the boundary for the outer loop, in meters. */
             outerOffsetM: Double = RECORDED_OUTER_OFFSET_M,
             /** U-turns between passes ([TurnOptimizer]); [TurnStyle.LAWN] also takes the passes of a cell one in two. */
             turnStyle: TurnStyle = TurnStyle.FAST,
             /** Mowing speed for the duration of the U-turns compared. */
             speedMps: Double = 0.3,
             /** Cut width: what a U-turn sweeps of the pass parts it shortens; the spacing when unknown. */
             cutWidthM: Double = spacing,
             /** "Change every session": among the orientations, the cheapest one far enough from the last mowing
              * ([OrientationRule.pick]); none ⇒ the cheapest orientation with its rows shifted by [OrientationRule.phase]. */
             orientationRule: OrientationRule? = null,
             /** Called with the cheapest orientation before [orientationRule] applies. */
             observeAutomatic: ((Preview) -> Unit)? = null,
             /** Called at every layer of the Zamboni order (cancellation); may throw. */
             checkpoint: () -> Unit = {},
             /** Spiral mode: chains driven from the edge inwards (as built) or from the centre outwards. */
             spiralDirection: SpiralDirection = SpiralDirection.FROM_EDGE,
             /** Zamboni: oblique U-turns along the slanted borders, blocks ordered ([ZamboniOptions]). */
             zamboniOptions: ZamboniOptions = ZamboniOptions()): Preview {
        val request = CoverageRequest(zone, holes, spacing, margin, mode, includeBorders, borderPasses, noGoPasses, obstacles, robot,
            recordedBoundary, basePoint, onProgress, sweepOptions, continuous, candidateCost, observeCandidate, outerOffsetM, turnStyle,
            speedMps, cutWidthM, orientationRule, observeAutomatic, checkpoint, spiralDirection, zamboniOptions)
        val surface = CoverageSurface(request)
        val checks = CoverageChecks(request, surface)
        checks.requireDrivableBorders()
        if (request.tour) return surface.tour()
        return CoverageSearch(request, surface, checks).plan()
    }
}

/**
 * Zone and settings of one [CoveragePlanner.plan] call (documented there), checked when built, with the values the
 * steps of the plan derive from them.
 */
internal class CoverageRequest(
    val zone: List<Point>, val holes: List<List<Point>>, val spacing: Double, val margin: Double, val mode: CoverageMode,
    val includeBorders: Boolean, val borderPasses: Int, val noGoPasses: Int, val obstacles: List<ObstacleDisc>,
    val robot: RobotEnvelope, val recordedBoundary: Boolean, val basePoint: Point?, val onProgress: (Preview) -> Unit,
    val sweepOptions: SweepOptions?, val continuous: Boolean, val candidateCost: ((Preview) -> Double)?,
    val observeCandidate: ((Preview) -> Unit)?, val outerOffsetM: Double, val turnStyle: TurnStyle, val speedMps: Double,
    val cutWidthM: Double, val orientationRule: OrientationRule?, val observeAutomatic: ((Preview) -> Unit)?,
    val checkpoint: () -> Unit, val spiralDirection: SpiralDirection, val zamboniOptions: ZamboniOptions,
) {
    val tour = mode == CoverageMode.TOUR
    val withBorders = mode.isSurvey || includeBorders
    val outerPasses = if (mode.isSurvey) 1 else borderPasses
    val holePasses = if (mode.isSurvey) 0 else noGoPasses

    init {
        require(spacing.isFinite() && margin.isFinite() && spacing >= 0.05 && margin >= 0.3)
        require(outerPasses >= 0 && holePasses >= 0) { tr("Invalid number of passes", "Nombre de passages invalide") }
        require(outerOffsetM.isFinite() && outerOffsetM in 0.0..CoveragePlanner.MAX_OUTER_OFFSET_M) { tr("Outer loop offset out of range", "Retrait du tour extérieur hors plage") }
        require(obstacles.all { it.radiusM.isFinite() && it.radiusM > 0 }) { tr("Invalid reserve disc", "Disque de réserve invalide") }
    }

    // Recorded boundary = outer side of the chassis: the center of the outer loop is half a width further in.
    val outerOffset = if (recordedBoundary) RecordedBoundary.centerInsetM(robot) + outerOffsetM else outerOffsetM
    // Zamboni: the Lawn friendly objective (duration plus wear) whatever the toggle says, without the one-in-two order.
    val zamboni = mode == CoverageMode.ZAMBONI
    val centreSpiral = mode == CoverageMode.SPIRAL && spiralDirection == SpiralDirection.FROM_CENTRE
    val style = when {
        zamboni -> TurnStyle.LAWN
        mode == CoverageMode.SWEEP -> TurnStyle.SWEEP
        else -> turnStyle
    }
}

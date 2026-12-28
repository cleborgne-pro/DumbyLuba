package fr.luba.poc.simulation

import fr.luba.poc.diagnostics.MapNavFollower
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.*
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** [RETURN_TO_BASE]: local route up to the approach point in front of the base, then docking handed over to the
 * official Mammotion return (the only use of native navigation, as for every docking of a route). */
enum class RouteIntent { FOLLOW, RETURN_TO_BASE, LEAVE_BASE;
    val returnsToBase: Boolean get() = this == RETURN_TO_BASE
}

enum class RoutePhase { FOLLOWING, RETURNING, ALIGNING, DOCKING, CHARGING, RESUMING, COMPLETE, STOPPED }

data class RobotRouteUi(
    val phase: RoutePhase = RoutePhase.STOPPED, val rechargeCycles: Int = 0,
    val heightMm: Int = 60, val returnPercent: Int = 20, val resumePercent: Int = 90,
    /** Return threshold in force if it differs from the low one: floor of a mowing end below the return threshold ([FinishPolicy]). */
    val lowWatch: Int? = null,
    /** While charging: departure level if below the resume threshold (short remainder, [FinishPolicy]). */
    val chargeTarget: Int? = null,
    val running: Boolean = false, val started: Boolean = false,
    val status: String = tr("BLE route not started", "Trajet BLE non démarré"), val index: Int = 0,
    val count: Int = 0, val planned: List<Point> = emptyList(), val trail: List<Point> = emptyList(),
    /**
     * Mowing: share of the cutting metres already mowed over the whole mission (resumes included), 1 once the stripes
     * are finished. null for a route without cutting (recharge, survey, move): progress then follows the edges.
     */
    val cutProgress: Double? = null,
    /** Mowing passes of decreasing height ([fr.luba.poc.map.CutPasses]); empty for a single pass. */
    val cutHeights: List<Int> = emptyList(),
) {
    val showSupervision: Boolean get() = running || started || status.startsWith(tr("Start refused", "Départ refusé"))
}

/** Simulated time and battery are never used to command the robot. */
object RobotRoute {
    fun requireExecutable(preview: Preview) {
        require(!preview.localOnly) { tr("Experimental plan reserved for simulation", "Plan expérimental réservé à la simulation") }
    }
    fun cuttingAllowed(preview: Preview, requested: Boolean): Boolean = requested && !preview.mode.isSurvey
    /** [lanes]: history of the approach lanes of the returns ([ReturnLanes]); null: direct return. */
    fun actionEdges(engine: MowingSimulation, start: Point, heading: Double, intent: RouteIntent,
                    physical: TrajectoryPlanner? = null, lanes: ReturnLaneHistory? = null): List<SimEdge> = when(intent) {
        RouteIntent.FOLLOW -> edges(engine,start,heading,physical)
        RouteIntent.LEAVE_BASE -> emptyList()
        RouteIntent.RETURN_TO_BASE -> returning(engine,engine.routes,start,heading,lanes) { s,h,t,th -> departure(engine.routes,physical,s,h,t,th,engine.preview.rollingLinks) }
            .also { requireOutsideBaseZone(engine.routes, it) }
    }

    /** Return from [start] to the approach point in front of the base, by the lane [lanes] chooses ([ReturnLanes]). */
    fun returning(engine: MowingSimulation, routes: TrajectoryPlanner, start: Point, heading: Double, lanes: ReturnLaneHistory?,
                  link: (Point, Double, Point, Double?) -> List<SimEdge>): List<SimEdge> =
        ReturnLanes.returning(routes, start, heading, engine.base, engine.baseApproach, (engine.dockEntryHeading + 180) % 360, lanes, link).edges

    /**
     * Link from the actual robot pose, computed at launch. If the robot stopped inside the reserve of an obstacle
     * (safety margin) where pivoting is forbidden, the plan first includes a straight-line escape to a point where a
     * full pivot is allowed: this segment is checked against the physical obstacles without margin ([physical]), all
     * the rest with the margins.
     */
    /** Explicit refusal if a segment (excluding the front corridor and the escape) enters the base zone. */
    fun requireOutsideBaseZone(routes: TrajectoryPlanner, edges: List<SimEdge>) {
        val path = edges.filterNot { it.escape }
        path.firstOrNull { e -> routes.baseZoneViolation(listOf(e.a,e.b)) != null }?.let { e ->
            throw IllegalArgumentException(tr("Route refused: passes through the base safety zone (%.2f m; %.2f m) → (%.2f m; %.2f m)",
                "Trajet refusé : passage dans la zone de sécurité de la base (%.2f m ; %.2f m) → (%.2f m ; %.2f m)")
                .format(e.a.x,e.a.y,e.b.x,e.b.y))
        }
    }

    /**
     * [rolling]: sweep pattern ([Preview.rollingLinks]), a rolling curve from the robot's heading first ([rollingJoin]),
     * pivots in place only when none fits.
     */
    fun departure(
        routes: TrajectoryPlanner,
        physical: TrajectoryPlanner?,
        start: Point,
        heading: Double,
        target: Point,
        targetHeading: Double?,
        rolling: Boolean = false,
    ): List<SimEdge> {
        fun transit(points: List<Point>) = points.zipWithNext().filter { (a,b) -> a.distance(b)>1e-8 }.map { (a,b) -> SimEdge(a,b,false) }
        if (rolling && targetHeading != null) rollingJoin(routes, start, heading, target, targetHeading)?.let { return transit(it) }
        // Joining a pass near the outline: aligned with it rather than nose first ([TrajectoryPlanner.alignedArrival]).
        val failure = try {
            val path = routes.alignedArrival(routes.directJoin(routes.between(start,target,heading,targetHeading),heading,targetHeading),heading,targetHeading)
            routes.requirePath(path,heading,targetHeading)
            return transit(path)
        } catch (e: IllegalArgumentException) { e }
        val escape = physical?.let { escapePoint(routes,it,start,heading) } ?: throw failure
        val direction = Math.toDegrees(atan2(escape.y-start.y,escape.x-start.x))
        val rest = routes.alignedArrival(routes.between(escape,target,direction,targetHeading),direction,targetHeading)
        routes.requirePath(rest,direction,targetHeading)
        return listOf(SimEdge(start,escape,false,escape=true)) + transit(rest)
    }

    /**
     * Sweep pattern: link from [start] on [heading] to [target] on [targetHeading] driven as a rolling curve
     * ([RollingLink]), safe for the chassis and outside the base zone, or null. A pivot is the last resort.
     */
    fun rollingJoin(routes: TrajectoryPlanner, start: Point, heading: Double, target: Point, targetHeading: Double): List<Point>? {
        if (!heading.isFinite() || !targetHeading.isFinite() || start.distance(target) < 0.02) return null
        return RollingLink.between(start, heading, target, targetHeading) { p ->
            routes.pathSafe(p, heading, targetHeading) && routes.baseZoneViolation(p) == null
        }
    }

    /**
     * Distances along the first edge of a portion where a rolling join may meet it instead of its exact start (sweep
     * pattern): an approximate start is preferred to a pivot.
     */
    val ROLLING_ENTRY_OFFSETS_M = listOf(0.0, 0.3, 0.6, 1.0, 1.5)

    /**
     * Sweep pattern: rolling join from [start] on [heading] to the first edge of [portion], at its start or up to
     * [ROLLING_ENTRY_OFFSETS_M] along it; the link and the portion with its first edge shortened to the meeting point,
     * or null when no rolling join fits.
     */
    fun rollingEntry(routes: TrajectoryPlanner, start: Point, heading: Double, portion: List<SimEdge>): Pair<List<Point>, List<SimEdge>>? {
        val first = portion.firstOrNull() ?: return null
        val length = first.a.distance(first.b)
        if (length < 1e-6) return null
        val h = Math.toDegrees(atan2(first.b.y - first.a.y, first.b.x - first.a.x))
        for (d in ROLLING_ENTRY_OFFSETS_M) {
            if (d > 0.0 && d > length - 0.1) break
            val p = if (d == 0.0) {
                first.a
            } else {
                Point(first.a.x + (first.b.x - first.a.x) * d / length, first.a.y + (first.b.y - first.a.y) * d / length)
            }
            val join = rollingJoin(routes, start, heading, p, h) ?: continue
            return join to (if (d == 0.0) portion else listOf(first.copy(a = p)) + portion.drop(1))
        }
        return null
    }

    /** Nearest escape point: full pivot allowed with the margins, straight line clear for the chassis with the
     * physical obstacles, full pivot physically possible at the start.
     * Robot too close to an edge to pivot in place (recorded outline = chassis side): first straight ahead along its
     * axis [heading], without pivot at the start, chassis checked during the translation. */
    fun escapePoint(routes: TrajectoryPlanner, physical: TrajectoryPlanner, start: Point, heading: Double? = null): Point? {
        if (heading != null && heading.isFinite()) {
            val rad = Math.toRadians(heading)
            for (distance in listOf(0.3,0.5,0.75,1.0,1.5,2.0)) {
                val p = Point(start.x+distance*cos(rad),start.y+distance*sin(rad))
                if (!routes.safe(p,p) || !routes.supportsPivot(p)) continue
                // The chassis may already overlap the edge: allowed if the translation only moves it away ([TrajectoryPlanner.leavesStraight]).
                if (!physical.leavesStraight(start,p,heading)) break
                return p
            }
        }
        if (!physical.supportsPivot(start)) return null
        for (distance in listOf(0.3,0.5,0.75,1.0,1.5,2.0)) for (step in 0 until 24) {
            val direction = step*15.0
            val rad = Math.toRadians(direction)
            val p = Point(start.x+distance*cos(rad),start.y+distance*sin(rad))
            if (!routes.safe(p,p) || !routes.supportsPivot(p) || !physical.safe(start,p)) continue
            if (physical.motionCollision(RobotPose(start,direction),RobotPose(p,direction)) != null) continue
            return p
        }
        return null
    }

    /**
     * Height passes: range [from, end) followed at the same height, and that height. An edge without height
     * (departure, transit, bypass) keeps [current]; without cutting, the whole route stays at [current].
     */
    fun heightRange(path: List<SimEdge>, from: Int, current: Int, cutting: Boolean): Pair<Int, Int> {
        require(from in path.indices)
        val height = if (cutting) path[from].heightMm ?: current else current
        var end = from + 1
        while (end < path.size && (!cutting || (path[end].heightMm ?: height) == height)) end++
        return end to height
    }

    /** Edges up to the end of the height range starting at [from] ([heightRange]): what one tracking follows. */
    fun heightSegment(path: List<SimEdge>, from: Int, current: Int, cutting: Boolean): List<SimEdge> =
        heightRange(path, from, current, cutting).first.let { end -> if (end == path.size) path else path.subList(0, end) }

    /** A return triggered at the end of a segment must not restart its blades. */
    fun resumeIndex(edges: List<SimEdge>, index: Int, position: Point, approach: Point): Int {
        require(index in edges.indices)
        val arrival = if (edges[index].b == approach) 0.05 else MapNavFollower.ARRIVAL_M
        return if (position.distance(edges[index].b) <= arrival) index + 1 else index
    }
    fun edges(engine: MowingSimulation, start: Point, heading: Double, physical: TrajectoryPlanner? = null): List<SimEdge> =
        missionEdges(engine,start,heading,physical).edges

    /**
     * Departure link, mowing edges (all of them, or the remaining ones from [resume]) then return in front of the base.
     * The resume truncates the interrupted edge with an overlap ([MissionProgress.OVERLAP_M]).
     */
    fun missionEdges(engine: MowingSimulation, start: Point, heading: Double, physical: TrajectoryPlanner? = null,
                     resume: MissionResume? = null, lanes: ReturnLaneHistory? = null): MissionEdges {
        requireExecutable(engine.preview)
        require(start.x.isFinite() && start.y.isFinite() && heading.isFinite())
        fun transit(points: List<Point>) = points.zipWithNext().filter { (a,b) -> a.distance(b)>1e-8 }
            .map { (a,b) -> SimEdge(a,b,false) }
        fun headingOf(edge: SimEdge) = Math.toDegrees(atan2(edge.b.y-edge.a.y,edge.b.x-edge.a.x))
        val dockHeading=(engine.dockEntryHeading+180)%360
        // Reordered remainder ([SmartResume]): portions in their order, joined by blades-OFF links on the navigation.
        val reordered = resume?.takeUnless { it.linear }?.let { r -> spanRoute(engine, r) }
        val planned = reordered?.first ?: if (resume == null) engine.edges else MissionProgress.remaining(engine.edges,resume.edge,resume.point,resume.overlap)
        require(planned.any { it.cutting } || resume == null) { tr("No mowing left: use return to base", "Aucune tonte restante : utiliser le retour à la base") }
        require(planned.isNotEmpty()) { tr("Empty route", "Trajet vide") }
        val engineFrom = if (resume == null) 0 else reordered?.second?.firstOrNull { it >= 0 } ?: (engine.edges.size - planned.size)
        val rolling = engine.preview.rollingLinks
        // Sweep pattern: a rolling join meeting the first pass at or a little after its start, before any pivot.
        val rollingStart = if (rolling) rollingEntry(engine.routes, start, heading, planned) else null
        val mowing = rollingStart?.second ?: planned
        val leaving = rollingStart?.first?.let(::transit) ?: departure(engine.routes, physical, start, heading, mowing.first().a, headingOf(mowing.first()), rolling)
        // Return: rolling joins first in the sweep pattern.
        val back = returning(engine, engine.routes, mowing.last().b, headingOf(mowing.last()), lanes) { s, h, t, th ->
            transit((if (rolling && th != null) rollingJoin(engine.routes, s, h, t, th) else null) ?: engine.routes.between(s, t, h, th))
        }
        val rest = mowing + back
        // Link already validated (optional escape included); the rest with the margins, from the end of the link.
        val joined = leaving.filterNot { it.escape }
        val from = joined.firstOrNull()?.a ?: rest.first().a
        val fromHeading = leaving.lastOrNull { it.escape }?.let(::headingOf) ?: heading
        engine.routes.requirePath(listOf(from)+(joined+rest).map { it.b },fromHeading,dockHeading)
        requireOutsideBaseZone(engine.routes, leaving + rest)
        return MissionEdges(leaving + rest, leaving.size, leaving.size + mowing.size, engineFrom, reordered?.second)
    }

    /**
     * Edges of a reordered remainder ([MissionResume.spans]) and, for each one, its prepared edge (-1: link between two
     * portions, blades OFF, computed on the mission navigation like the departure and return links).
     */
    fun spanRoute(engine: MowingSimulation, resume: MissionResume): Pair<List<SimEdge>, List<Int>> {
        fun headingOf(edge: SimEdge) = Math.toDegrees(atan2(edge.b.y-edge.a.y,edge.b.x-edge.a.x))
        val edges = mutableListOf<SimEdge>(); val index = mutableListOf<Int>()
        resume.spans(engine.edges.size).forEachIndexed { k, span ->
            var piece = SmartResume.spanEdges(engine.edges, span, overlap = resume.overlap || k > 0)
            if (piece.isEmpty()) return@forEachIndexed
            edges.lastOrNull()?.let { last ->
                // Sweep pattern: the deferred portion joined by a rolling curve, meeting it a little after its start if
                // needed, before any pivot.
                val entry = if (engine.preview.rollingLinks) rollingEntry(engine.routes, last.b, headingOf(last), piece.map { it.second }) else null
                val link = entry?.first ?: engine.routes.between(last.b, piece.first().second.a, headingOf(last), headingOf(piece.first().second))
                if (entry != null) piece = listOf(piece.first().first to entry.second.first()) + piece.drop(1)
                link.zipWithNext().filter { (a, b) -> a.distance(b) > 1e-8 }.forEach { (a, b) -> edges += SimEdge(a, b, false); index += -1 }
            }
            piece.forEach { (i, e) -> edges += e; index += i }
        }
        return edges to index
    }
}

/** Telemetry older than the GATT write never confirms a transition. */
class RouteBladeGate(val label: String, private val enabled: Boolean) {
    companion object {
        /** Transits/resumes reuse indices; the label identifies a single write. */
        fun unique(prefix: String, enabled: Boolean) = RouteBladeGate("${prefix}_${UUID.randomUUID()}",enabled)
    }
    private var writtenAt: Long? = null
    fun written(completedLabel: String, at: Long) {
        if (completedLabel == label) writtenAt = at
    }
    fun confirmed(deviceAt: Long, bladeBits: Int): Boolean =
        writtenAt?.let { deviceAt > it && bladeBits == if (enabled) 1 else 0 } == true
}

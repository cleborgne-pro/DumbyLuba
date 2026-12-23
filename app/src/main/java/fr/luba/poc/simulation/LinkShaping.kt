package fr.luba.poc.simulation

import fr.luba.poc.map.*
import fr.luba.poc.simulation.TrajectoryPlanner.Companion.ALIGNED_APPROACH_ANGLES
import fr.luba.poc.simulation.TrajectoryPlanner.Companion.ALIGNED_APPROACH_M
import fr.luba.poc.simulation.TrajectoryPlanner.Companion.ALIGNED_ARRIVAL_DEGREES
import fr.luba.poc.simulation.TrajectoryPlanner.Companion.ALIGNED_ARRIVAL_EXTRA_M
import fr.luba.poc.simulation.TrajectoryPlanner.Companion.SHORT_TAIL_M
import kotlin.math.*

// Shaping of the links of a [TrajectoryPlanner] route near the drawn outline: direct join from the robot pose and
// aligned arrival on a pass. Built on the planner's checks (safe, between, pathSafe, requirePath, pathTolerant) and
// its comfort surface.

/**
 * Link from the actual robot pose (start of a route, "Recharge"): the perpendicular exit towards the comfort surface
 * ([preferredBetween]) becomes a direct oblique link to a path vertex within [SHORT_HOP_M] along the route, if this
 * segment never brings the centre closer to the drawn outline than at the start and if the whole route passes the
 * same checks ([requirePath], headings included).
 *
 * Return to base of 2026-10-13 (15:16): robot 41.5 cm from a border, heading 23°, route opened by an 8.5 cm edge at
 * 124° then the rest at 33°: 100° pivot in place then 92° in the opposite direction for 8.5 cm travelled, robot
 * protection (self-check 25) during the first pivot and route interrupted. Without a perpendicular exit (robot
 * already in the comfort surface, or start far from the border), the route is unchanged.
 */
fun TrajectoryPlanner.directJoin(path: List<Point>, initialHeading: Double?, finalHeading: Double?): List<Point> {
    if (path.size < 3) return path
    val start = path[0]
    if (start.distance(path[1]) > BORDER_CLEARANCE_M) return path
    val comfort = surfaces.comfort ?: return path
    val startDeficit = comfort.deficit(start)
    if (startDeficit <= 1e-6) return path
    // The centre never gets closer to the outline than at the start (1 cm numerical tolerance).
    fun noCloser(b: Point): Boolean {
        val steps = max(1, ceil(start.distance(b) / 0.02).toInt())
        return (1..steps).all { i -> val t = i.toDouble() / steps
            comfort.deficit(Point(start.x + (b.x - start.x) * t, start.y + (b.y - start.y) * t)) <= startDeficit + 0.01 }
    }
    var along = start.distance(path[1])
    var best: List<Point>? = null
    for (k in 2 until path.size) {
        along += path[k - 1].distance(path[k])
        if (along > SHORT_HOP_M) break
        if (!safe(start, path[k]) || !noCloser(path[k])) continue
        val candidate = listOf(start) + path.drop(k)
        if (runCatching { requirePath(candidate, initialHeading, finalHeading) }.isSuccess) best = candidate
    }
    return best ?: path
}

/**
 * Arrival on a pass near the drawn outline along its axis. A link whose last segment meets the target more than
 * [ALIGNED_ARRIVAL_DEGREES] off [finalHeading], with the target closer to the outline than the comfort distance,
 * arrives nose first: the front (35 cm ahead of the reference point) ends up over the border and the entry pivot
 * is made right at the edge. 2026-10-25 at 15:42:36, Aire de jeux: link after a contact bypass meeting the border
 * pass at 74°, robot nose into the border, footprint outside the safe corridor ("Enveloppe robot hors du couloir
 * sûr"), same on the following resumes further on. The last segment is replaced by an approach point behind the
 * target, never closer to the outline than the target, from which the robot meets the pass within
 * [ALIGNED_ARRIVAL_DEGREES]: the shortest candidate keeping the tracking tolerance ([pathTolerant]), otherwise the
 * shortest one passing the usual checks, at most [ALIGNED_ARRIVAL_EXTRA_M] longer; the link is unchanged otherwise.
 */
fun TrajectoryPlanner.alignedArrival(path: List<Point>, initialHeading: Double?, finalHeading: Double?): List<Point> {
    if (finalHeading == null || path.size < 2) return path
    val end = path.last()
    val previous = path[path.size - 2]
    if (headingGap(Math.toDegrees(atan2(end.y - previous.y, end.x - previous.x)), finalHeading) <= ALIGNED_ARRIVAL_DEGREES) return path
    val comfort = surfaces.comfort ?: return path
    val endDeficit = comfort.deficit(end)
    if (endDeficit <= 1e-6) return path
    val limit = path.length() + ALIGNED_ARRIVAL_EXTRA_M
    var tolerant: List<Point>? = null
    var safeOnly: List<Point>? = null
    for (distance in ALIGNED_APPROACH_M) {
        for (angle in ALIGNED_APPROACH_ANGLES) {
            val rad = Math.toRadians(finalHeading + angle)
            val approach = Point(end.x - distance * cos(rad), end.y - distance * sin(rad))
            if (!safe(approach, end) || comfort.deficit(approach) > endDeficit + 0.01) continue
            // From the last vertex before the end first (keeps the start of the link), then from the start.
            for (from in listOf(path.size - 2, 0).distinct()) {
                val head = try { between(path[from], approach) } catch (_: IllegalArgumentException) { continue }
                val candidate = (path.take(from) + withoutShortTail(head) + end).withoutAlignedVertices()
                val length = candidate.length()
                if (length > limit || candidate.size < 2) continue
                if ((tolerant?.length() ?: Double.POSITIVE_INFINITY) <= length) continue
                if (!pathSafe(candidate, initialHeading, finalHeading)) continue
                if (pathTolerant(candidate, initialHeading, finalHeading)) tolerant = candidate
                else if (length < (safeOnly?.length() ?: Double.POSITIVE_INFINITY)) safeOnly = candidate
            }
        }
        // Searches bounded (a drift resume tries many entries): the nearest ring with a tolerant arrival wins.
        if (tolerant != null) break
    }
    return tolerant ?: safeOnly ?: path
}
/** Last segment [from] → [end] meets [finalHeading] within [ALIGNED_ARRIVAL_DEGREES], or [end] lies in the comfort surface. */
fun TrajectoryPlanner.arrivalAligned(from: Point, end: Point, finalHeading: Double): Boolean =
    from.distance(end) < 1e-6 || headingGap(Math.toDegrees(atan2(end.y - from.y, end.x - from.x)), finalHeading) <= ALIGNED_ARRIVAL_DEGREES ||
        (surfaces.comfort?.deficit(end) ?: 0.0) <= 1e-6
private fun headingGap(a: Double, b: Double) = abs(((b - a) % 360 + 540) % 360 - 180)
/** Vertex a few cm before the approach point dropped when the shortcut is safe: no stop and pivot on a stub edge. */
private fun TrajectoryPlanner.withoutShortTail(path: List<Point>): List<Point> = with(path) {
    if (size >= 3 && this[size - 2].distance(last()) < SHORT_TAIL_M && safe(this[size - 3], last())) dropLast(2) + last() else this
}

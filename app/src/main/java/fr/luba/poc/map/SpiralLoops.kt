package fr.luba.poc.map

import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.sign
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.GeometryFactory

/**
 * Outer loops driven as one spiral ([TurnStyle.SWEEP]): each lap closes, then keeps going for [DRIFT_M] while easing
 * inwards onto the next ring, which it then follows from there. Separate rings are joined by the simulation with a
 * pivot, a sideways step of one spacing and another pivot (test area: 16 of the 29 blades-off pivots with
 * 9 loops).
 *
 * The drift follows the outer ring's own shape, blended towards the nearest point of the inner one (no corner is cut,
 * so no new pivot), and is checked with the chassis [TrajectoryEnvelope] and optional border [valid] predicate. A ring
 * that cannot be reached that way (no single ring inside, too far, collision, invalid drift) stays a separate loop.
 */
internal object SpiralLoops {
    /** Length over which a lap eases onto the next ring: 12 cm over 1.5 m is a 4.6 deg drift. */
    const val DRIFT_M = 1.5
    /** Sampling of the drift along the outer ring. */
    const val STEP_M = 0.1
    /** Furthest the next ring may be from the outer one along the drift (beyond, the drift would steer too much). */
    const val MAX_GAP_M = 0.4

    private val factory = GeometryFactory()

    fun chain(
        rings: List<List<Point>>,
        envelope: TrajectoryEnvelope?,
        drift: Double = DRIFT_M,
        valid: ((List<Point>) -> Boolean)? = null,
    ): List<List<Point>> {
        if (rings.size < 2) return rings
        val closed = rings.map(::closed)
        val sign = sign(signedArea(closed[0]))
        val oriented = closed.map { if (sign(signedArea(it)) == sign || it.size < 4) it else it.reversed() }
        val polygons = oriented.map { r ->
            runCatching { factory.createPolygon(r.map { Coordinate(it.x, it.y) }.toTypedArray()) }.getOrNull()
        }
        val used = BooleanArray(oriented.size)
        val out = mutableListOf<List<Point>>()
        for (i in oriented.indices) {
            if (used[i]) continue
            used[i] = true
            val spiral = oriented[i].toMutableList()
            var current = i
            var lap = oriented[i]
            while (true) {
                val outer = polygons[current] ?: break
                // The next ring inwards: the largest unused ring inside this one.
                val next = oriented.indices.filter { !used[it] && polygons[it]?.let { p -> outer.covers(p) } == true }
                    .maxByOrNull { polygons[it]?.area ?: Double.NEGATIVE_INFINITY } ?: break
                val easing = drift(lap, oriented[next], drift) ?: break
                val entered = restart(oriented[next], easing.last())
                val check = listOf(lap[lap.size - 2]) + easing + entered.drop(1).take(3)
                if (valid != null && !valid(check)) break
                if (envelope != null && envelope.pathCollision(check) != null) break
                spiral += easing.drop(1)
                spiral += entered.drop(1)
                used[next] = true
                current = next
                lap = entered
            }
            out += spiral.fold(mutableListOf<Point>()) { acc, p ->
                if (acc.isEmpty() || acc.last().distance(p) > 1e-6) acc.add(p)
                acc
            }
        }
        return out
    }

    /** From the start of [lap] (closed), [length] metres along it, eased onto [inner]; null when [inner] is too far. */
    private fun drift(lap: List<Point>, inner: List<Point>, length: Double): List<Point>? {
        val steps = maxOf(2, ceil(length / STEP_M).toInt())
        val points = (0..steps).map { k ->
            val s = length * k / steps
            val a = along(lap, s)
            val b = nearest(inner, a).second
            if (a.distance(b) > MAX_GAP_M) return null
            val t = s / length
            Point(a.x + t * (b.x - a.x), a.y + t * (b.y - a.y))
        }
        return points
    }

    private fun closed(r: List<Point>) = if (r.first().distance(r.last()) < 1e-9) r else r + r.first()
    private fun signedArea(r: List<Point>) = r.zipWithNext().sumOf { (a, b) -> a.x * b.y - b.x * a.y } / 2

    private fun along(r: List<Point>, s: Double): Point {
        var left = s
        for ((a, b) in r.zipWithNext()) {
            val l = a.distance(b)
            if (l > 1e-12 && left <= l) return Point(a.x + (b.x - a.x) * left / l, a.y + (b.y - a.y) * left / l)
            left -= l
        }
        return r.last()
    }

    /** Segment index and nearest point of the polyline [r] to [p]. */
    private fun nearest(r: List<Point>, p: Point): Pair<Int, Point> {
        var best = 0
        var bestPoint = r[0]
        var bestD = Double.MAX_VALUE
        for (i in 0 until r.size - 1) {
            val a = r[i]
            val b = r[i + 1]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val l2 = dx * dx + dy * dy
            val t = if (l2 < 1e-12) 0.0 else (((p.x - a.x) * dx + (p.y - a.y) * dy) / l2).coerceIn(0.0, 1.0)
            val q = Point(a.x + t * dx, a.y + t * dy)
            val d = hypot(q.x - p.x, q.y - p.y)
            if (d < bestD) {
                bestD = d
                best = i
                bestPoint = q
            }
        }
        return best to bestPoint
    }

    /** Closed ring [r] restarted at [p] (a point on it): from [p] all the way round back to [p]. */
    private fun restart(r: List<Point>, p: Point): List<Point> {
        val (segment, point) = nearest(r, p)
        val open = r.dropLast(1)
        val seq = listOf(point) + (1..open.size).map { open[(segment + it) % open.size] } + point
        return seq.fold(mutableListOf()) { acc, q ->
            if (acc.isEmpty() || acc.last().distance(q) > 1e-6) acc.add(q)
            acc
        }
    }
}

package fr.luba.poc.simulation

import fr.luba.poc.map.Point
import kotlin.math.atan2

/**
 * Sweep pattern ([fr.luba.poc.map.Preview.rollingLinks]): the order of the mowing paths arranged so that every link
 * between two of them can be driven as a rolling curve ([RollingLink]), never a pivot in place.
 *
 * Unmowed bits are preferred to pivots, which damage the lawn. With the planner's pivot U-turns refused ([fr.luba.poc.map.TurnOptimizer]), two
 * neighbouring passes by a boundary (12 to 36 cm apart, no room for a curve) still met through a link with two 90 deg
 * corners. For each next path, in order, until a rolling link reaches it:
 *
 * 1. its start, or a point up to [ENTRY_OFFSETS_M] along it, leaving the previous path at its end or up to as much before
 *    it (those bits of pass left unmowed);
 * 2. the same path driven the other way;
 * 3. the next paths, up to [LOOKAHEAD] ahead, the ones in between left unmowed ([Result.skippedM]).
 *
 * Nothing reachable: the path is kept as planned, its link pivots (last resort, counted in [Result.pivotLinks]).
 * Every skipped path and trimmed pass piece is recorded in [Result.omittedPaths] so the preview matches what will be mowed.
 */
object SweepJoins {
    val ENTRY_OFFSETS_M = RobotRoute.ROLLING_ENTRY_OFFSETS_M
    const val LOOKAHEAD = 3

    /** [paths] to mow in order, [indices] the planned path each one comes from, [omittedPaths] skipped or trimmed pieces. */
    data class Result(
        val paths: List<List<Point>>,
        val indices: List<Int>,
        val skippedM: Double,
        val shortenedM: Double,
        val reversed: Int,
        val pivotLinks: Int,
        val omittedPaths: List<List<Point>> = emptyList(),
    )

    /**
     * [paths] in their planned order, [start] and [startHeading] where the robot comes from (null: the first path starts
     * the mission). [rolls]: a rolling link from a point on a heading to a point on a heading exists and is safe.
     */
    fun arrange(
        paths: List<List<Point>>,
        start: Point? = null,
        startHeading: Double? = null,
        rolls: (Point, Double, Point, Double) -> Boolean,
    ): Result {
        val out = mutableListOf<List<Point>>()
        val indices = mutableListOf<Int>()
        val omitted = mutableListOf<List<Point>>()
        var skipped = 0.0
        var shortened = 0.0
        var reversed = 0
        var pivots = 0
        var position = start
        var heading = startHeading
        var i = 0
        while (i < paths.size) {
            val from = position
            val fromHeading = heading
            var chosen: List<Point>? = null
            var at = i
            if (from == null || fromHeading == null) {
                chosen = paths[i]
            } else {
                // The previous path may also end early (no room ahead of its end to curve): its last bit left unmowed.
                search@ for (exit in ENTRY_OFFSETS_M) {
                    val originalPrevious = out.lastOrNull()
                    val previous = originalPrevious?.let { if (exit <= 1e-9) it else after(it.reversed(), exit)?.reversed() }
                        ?: if (exit <= 1e-9) null else break
                    val leave = previous?.last() ?: from
                    val leaveHeading = previous?.let(::endHeading) ?: fromHeading
                    for (k in i until minOf(paths.size, i + 1 + LOOKAHEAD)) {
                        for (variant in listOf(paths[k], paths[k].reversed())) {
                            for (offset in ENTRY_OFFSETS_M) {
                                val entered = after(variant, offset) ?: continue
                                if (rolls(leave, leaveHeading, entered.first(), startHeading(entered))) {
                                    if (originalPrevious != null && previous != null && exit > 1e-9) {
                                        out[out.lastIndex] = previous
                                        shortened += exit
                                        before(originalPrevious.reversed(), exit)?.reversed()?.let { omitted += it }
                                    }
                                    if (offset > 1e-9) {
                                        shortened += offset
                                        before(variant, offset)?.let { omitted += it }
                                    }
                                    chosen = entered
                                    at = k
                                    if (variant !== paths[k]) reversed++
                                    break@search
                                }
                            }
                        }
                    }
                }
            }
            if (chosen == null) {
                chosen = paths[i]
                at = i
                pivots++
            }
            for (k in i until at) {
                skipped += length(paths[k])
                omitted += paths[k]
            }
            out += chosen
            indices += at
            position = chosen.last()
            heading = endHeading(chosen)
            i = at + 1
        }
        return Result(out, indices, skipped, shortened, reversed, pivots, omitted)
    }

    /** [path] from [offset] metres along it; null when that leaves less than a segment. */
    fun after(path: List<Point>, offset: Double): List<Point>? {
        if (offset <= 1e-9) return path
        var left = offset
        for (k in 0 until path.size - 1) {
            val a = path[k]
            val b = path[k + 1]
            val d = a.distance(b)
            if (left < d - 1e-6) {
                val t = left / d
                return listOf(Point(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)) + path.drop(k + 1)
            }
            left -= d
        }
        return null
    }

    /** First [offset] metres of [path]; null when [offset] is negligible or [path] has fewer than two points. */
    fun before(path: List<Point>, offset: Double): List<Point>? {
        if (offset <= 1e-9 || path.size < 2) return null
        val out = mutableListOf(path.first())
        var left = offset
        for (k in 0 until path.size - 1) {
            val a = path[k]
            val b = path[k + 1]
            val d = a.distance(b)
            if (d < 1e-9) continue
            if (left < d - 1e-6) {
                val t = left / d
                out += Point(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
                return out
            }
            out += b
            left -= d
            if (left <= 1e-6) return out
        }
        return if (out.size >= 2) out else null
    }

    private fun length(path: List<Point>) = path.zipWithNext().sumOf { (a, b) -> a.distance(b) }
    private fun startHeading(path: List<Point>): Double = path.zipWithNext().first { (a, b) -> a.distance(b) > 1e-9 }
        .let { (a, b) -> Math.toDegrees(atan2(b.y - a.y, b.x - a.x)) }
    private fun endHeading(path: List<Point>): Double = path.zipWithNext().last { (a, b) -> a.distance(b) > 1e-9 }
        .let { (a, b) -> Math.toDegrees(atan2(b.y - a.y, b.x - a.x)) }
}

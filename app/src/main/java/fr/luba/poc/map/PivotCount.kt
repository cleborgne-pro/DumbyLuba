package fr.luba.poc.map

import fr.luba.poc.simulation.PathFollower
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pivots in place of a planned route: vertices of its runs and loops where the heading changes by more than
 * [PathFollower.CORNER_DEGREES] (the follower stops and turns on the spot there; below, it steers while rolling). The
 * links between runs are planned later by the simulation and are not counted.
 */
object PivotCount {
    fun of(preview: Preview): Int = (preview.runs + preview.borders).sumOf(::of)

    fun of(path: List<Point>): Int = (1 until path.size - 1).count { k -> turn(path[k - 1], path[k], path[k + 1]) > PathFollower.CORNER_DEGREES }

    private fun turn(a: Point, b: Point, c: Point): Double {
        if (a.distance(b) < 1e-6 || b.distance(c) < 1e-6) return 0.0
        val d = atan2(c.y - b.y, c.x - b.x) - atan2(b.y - a.y, b.x - a.x)
        return abs(Math.toDegrees(atan2(sin(d), cos(d))))
    }
}

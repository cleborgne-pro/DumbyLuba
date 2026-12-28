package fr.luba.poc.simulation

import fr.luba.poc.map.Point
import fr.luba.poc.map.TurnOptimizer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Sweep pattern ([fr.luba.poc.map.TurnStyle.SWEEP]): link between two runs driven without any pivot in place, a Dubins
 * path (arc, straight, arc; or three arcs) from the end of one run, on its heading, to the start of the next, on its
 * heading. The robot then turns before or after the corner instead of on the spot (pivots tear the lawn, so they are
 * the last resort even when the link gets a bit longer); the usual link stays the fallback.
 *
 * Arcs of at least [TurnOptimizer.FOLLOW_RADIUS_M], sampled every [TurnOptimizer.ARC_STEP_DEGREES]: the tracking follows
 * them as curves ([PathFollower.CORNER_DEGREES] never reached at a vertex). The widest radius whose shortest safe path is
 * at most [WIDER_RADIUS_EXTRA] longer than the shortest safe one is kept (gentler on the lawn).
 */
object RollingLink {
    val RADII = listOf(0.8, 0.6, 0.45, TurnOptimizer.FOLLOW_RADIUS_M)
    /** A wider radius is kept while its path is at most this much longer (factor) than the shortest one. */
    const val WIDER_RADIUS_EXTRA = 1.25
    /** Longest link accepted: this factor of the straight distance plus [DETOUR_M]. */
    const val DETOUR_FACTOR = 3.0
    const val DETOUR_M = 4.0

    private fun mod2pi(a: Double) = ((a % (2 * PI)) + 2 * PI) % (2 * PI)

    /** One Dubins word: turn directions (+1 left, -1 right, 0 straight) and lengths (radians for arcs, units of r for the straight). */
    private class Word(val kinds: IntArray, val t: Double, val p: Double, val q: Double) {
        val total get() = t + p + q
    }

    private fun words(alpha: Double, beta: Double, d: Double): List<Word> {
        val sa = sin(alpha)
        val sb = sin(beta)
        val ca = cos(alpha)
        val cb = cos(beta)
        val cab = cos(alpha - beta)
        val out = mutableListOf<Word>()
        run { // LSL
            val tmp = 2 + d * d - 2 * cab + 2 * d * (sa - sb)
            if (tmp >= 0) {
                val th = atan2(cb - ca, d + sa - sb)
                out += Word(intArrayOf(1, 0, 1), mod2pi(-alpha + th), sqrt(tmp), mod2pi(beta - th))
            }
        }
        run { // RSR
            val tmp = 2 + d * d - 2 * cab + 2 * d * (sb - sa)
            if (tmp >= 0) {
                val th = atan2(ca - cb, d - sa + sb)
                out += Word(intArrayOf(-1, 0, -1), mod2pi(alpha - th), sqrt(tmp), mod2pi(-beta + th))
            }
        }
        run { // LSR
            val tmp = -2 + d * d + 2 * cab + 2 * d * (sa + sb)
            if (tmp >= 0) {
                val p = sqrt(tmp)
                val th = atan2(-ca - cb, d + sa + sb) - atan2(-2.0, p)
                out += Word(intArrayOf(1, 0, -1), mod2pi(-alpha + th), p, mod2pi(-mod2pi(beta) + th))
            }
        }
        run { // RSL
            val tmp = d * d - 2 + 2 * cab - 2 * d * (sa + sb)
            if (tmp >= 0) {
                val p = sqrt(tmp)
                val th = atan2(ca + cb, d - sa - sb) - atan2(2.0, p)
                out += Word(intArrayOf(-1, 0, 1), mod2pi(alpha - th), p, mod2pi(beta - th))
            }
        }
        run { // RLR
            val tmp = (6 - d * d + 2 * cab + 2 * d * (sa - sb)) / 8
            if (abs(tmp) <= 1) {
                val p = mod2pi(2 * PI - acos(tmp))
                val t = mod2pi(alpha - atan2(ca - cb, d - sa + sb) + p / 2)
                out += Word(intArrayOf(-1, 1, -1), t, p, mod2pi(alpha - beta - t + p))
            }
        }
        run { // LRL
            val tmp = (6 - d * d + 2 * cab + 2 * d * (-sa + sb)) / 8
            if (abs(tmp) <= 1) {
                val p = mod2pi(2 * PI - acos(tmp))
                val t = mod2pi(-alpha - atan2(ca - cb, d + sa - sb) + p / 2)
                out += Word(intArrayOf(1, -1, 1), t, p, mod2pi(mod2pi(beta) - alpha - t + p))
            }
        }
        return out
    }

    /** Points of a Dubins path from [a] heading [headingA] (degrees) to [b] heading [headingB], radius [r], shortest first. */
    fun paths(a: Point, headingA: Double, b: Point, headingB: Double, r: Double): List<List<Point>> {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val d = sqrt(dx * dx + dy * dy) / r
        val theta = atan2(dy, dx)
        val ha = Math.toRadians(headingA)
        val hb = Math.toRadians(headingB)
        return words(mod2pi(ha - theta), mod2pi(hb - theta), d).sortedBy { it.total }.mapNotNull { w ->
            val pts = mutableListOf(a)
            var x = a.x
            var y = a.y
            var h = ha
            for ((k, len) in listOf(w.t, w.p, w.q).withIndex()) {
                val kind = w.kinds[k]
                if (len < 1e-9) continue
                if (kind == 0) {
                    x += cos(h) * len * r
                    y += sin(h) * len * r
                    pts += Point(x, y)
                    continue
                }
                val steps = max(1, ceil(Math.toDegrees(len) / TurnOptimizer.ARC_STEP_DEGREES).toInt())
                val cx = x - kind * r * sin(h)
                val cy = y + kind * r * cos(h)
                repeat(steps) {
                    h += kind * len / steps
                    x = cx + kind * r * sin(h)
                    y = cy - kind * r * cos(h)
                    pts += Point(x, y)
                }
            }
            // Formulas checked on the result: the path must land on [b] with its heading.
            val landed = pts.last().distance(b) < 0.02 && abs(((Math.toDegrees(h) - headingB) % 360 + 540) % 360 - 180) < 2.0
            if (landed) pts.also { it[it.lastIndex] = b } else null
        }
    }

    /**
     * Rolling link from [a] (heading [headingA]) to [b] (heading [headingB]) accepted by [safe], or null. Among the
     * [RADII], the widest one whose shortest safe path is within [WIDER_RADIUS_EXTRA] of the shortest safe path overall.
     */
    fun between(a: Point, headingA: Double, b: Point, headingB: Double, safe: (List<Point>) -> Boolean): List<Point>? {
        val limit = a.distance(b) * DETOUR_FACTOR + DETOUR_M
        val found = RADII.mapNotNull { r ->
            paths(a, headingA, b, headingB, r).firstOrNull { p -> length(p) <= limit && safe(p) }?.let { r to it }
        }
        val shortest = found.minOfOrNull { length(it.second) } ?: return null
        return found.filter { length(it.second) <= shortest * WIDER_RADIUS_EXTRA + 1e-9 }.maxBy { it.first }.second
    }

    fun length(p: List<Point>) = p.zipWithNext().sumOf { (u, v) -> u.distance(v) }
}

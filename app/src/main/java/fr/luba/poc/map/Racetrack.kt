package fr.luba.poc.map

import kotlin.math.abs

/**
 * Order of the passes of one cell for [TurnStyle.SWEEP]: every pass, in an order where two passes driven one after the
 * other are between [minGap] (a U-turn that rolls without stopping, two follow radii) and [maxGap] apart sideways,
 * directions alternating. Unlike [TurnOrder] (one in several up, the next ones down), there is no narrow step between
 * the groups that only a pivot could take.
 *
 * Test area (12 cm spacing, 9 outer loops): 46 pivots instead of 55 over the whole route.
 *
 * Depth-first search, the pass with the fewest onward options first (Warnsdorff), the nearest one on a tie; a search
 * that gives up keeps the longest greedy chain and starts another one (a run break, joined by a link). Null when the
 * cell is not made of parallel single segments: the caller keeps its other order.
 */
object Racetrack {
    /** Search steps per chain: a cell of a hundred passes is ordered in milliseconds, a dead end does not hang the planner. */
    const val BUDGET = 200_000

    fun <T> order(
        group: List<T>,
        minGap: Double,
        maxGap: Double,
        path: (T) -> List<Point>,
        with: (T, List<Point>) -> T,
    ): List<T>? {
        val paths = group.map(path)
        if (paths.size < 3 || paths.any { it.size != 2 || it[0].distance(it[1]) < 1e-6 }) return null
        val length0 = paths[0][0].distance(paths[0][1])
        val d0 = Point((paths[0][1].x - paths[0][0].x) / length0, (paths[0][1].y - paths[0][0].y) / length0)
        val normal = Point(-d0.y, d0.x)
        // Parallel passes only (one sweep angle per cell).
        if (paths.any { p -> abs((p[1].x - p[0].x) * normal.x + (p[1].y - p[0].y) * normal.y) / p[0].distance(p[1]) > 0.02 }) return null
        val offset = paths.map { p -> (p[0].x + p[1].x) / 2 * normal.x + (p[0].y + p[1].y) / 2 * normal.y }
        val n = paths.size
        val near = (0 until n).map { a ->
            (0 until n).filter { b -> b != a && abs(offset[a] - offset[b]).let { it >= minGap - 1e-9 && it <= maxGap + 1e-9 } }
        }
        val used = BooleanArray(n)
        fun onward(c: Int) = near[c].count { !used[it] }
        fun options(last: Int) = near[last].filter { !used[it] }.sortedWith(compareBy({ onward(it) }, { abs(offset[last] - offset[it]) }))
        val chains = mutableListOf<List<Int>>()
        while (used.any { !it }) {
            // From the outermost pass left: the cell is swept from one side.
            val start = (0 until n).filter { !used[it] }.minBy { offset[it] }
            val target = used.count { !it }
            val chain = mutableListOf(start)
            used[start] = true
            var budget = BUDGET
            fun extend(): Boolean {
                if (chain.size == target) return true
                if (--budget < 0) return false
                for (c in options(chain.last())) {
                    used[c] = true
                    chain.add(c)
                    if (extend()) return true
                    used[c] = false
                    chain.removeAt(chain.size - 1)
                    if (budget < 0) return false
                }
                return false
            }
            if (!extend()) {
                while (true) {
                    val next = options(chain.last()).firstOrNull() ?: break
                    used[next] = true
                    chain.add(next)
                }
            }
            chains.add(chain.toList())
        }
        // The first chain starts the way the cell was swept; each next one from the end of its first pass nearest to where
        // the previous chain stopped (before, every chain started forward, so one-pass chains of neighbouring passes
        // all ran the same way, joined by a diagonal back with two 178 deg pivots). Directions alternate within a chain.
        val out = mutableListOf<T>()
        var stop: Point? = null
        for (chain in chains) {
            val first = paths[chain[0]]
            val firstForward = stop?.let { s -> first[0].distance(s) <= first[1].distance(s) }
                ?: ((first[1].x - first[0].x) * d0.x + (first[1].y - first[0].y) * d0.y > 0)
            chain.forEachIndexed { visit, k ->
                val p = paths[k]
                // Same direction as the first pass on even visits, opposite on odd ones.
                val alongFirst = (p[1].x - p[0].x) * (first[1].x - first[0].x) + (p[1].y - p[0].y) * (first[1].y - first[0].y) > 0
                val asFirst = alongFirst == firstForward
                val driven = if (asFirst == (visit % 2 == 0)) p else p.reversed()
                out += with(group[k], driven)
                stop = driven.last()
            }
        }
        return out
    }
}

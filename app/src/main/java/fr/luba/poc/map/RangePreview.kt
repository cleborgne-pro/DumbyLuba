package fr.luba.poc.map

import fr.luba.poc.simulation.MowRange
import kotlin.math.roundToInt

/**
 * "Part of the route" ([MowRange]) shown on the preview: the cutting left out before the start and after the stop, and
 * those two points.
 *
 * Measured along [Preview.cuttingPaths] in their order: the cutting edges of the prepared route are their segments in
 * the same order, so the percentages match the mowing's.
 */
data class RangePreview(
    val before: List<List<Point>>,
    val after: List<List<Point>>,
    val start: Point,
    val stop: Point,
    val startPercent: Int,
    val stopPercent: Int,
) {
    companion object {
        /** Null for the whole route or a route without cutting. */
        fun of(paths: List<List<Point>>, range: MowRange): RangePreview? {
            if (range.whole) return null
            val kept = paths.filter { it.size >= 2 }
            val total = kept.sumOf(::length)
            if (total <= 0.0) return null
            val from = total * range.startPercent / 100.0
            val to = total * range.stopPercent / 100.0
            val before = mutableListOf<List<Point>>()
            val after = mutableListOf<List<Point>>()
            var start: Point? = null
            var stop: Point? = null
            var walked = 0.0
            for (path in kept) {
                for ((a, b) in path.zipWithNext()) {
                    val l = a.distance(b)
                    if (l <= 1e-9) continue
                    fun at(s: Double) = (s - walked).coerceIn(0.0, l).let { d ->
                        Point(a.x + (b.x - a.x) * d / l, a.y + (b.y - a.y) * d / l)
                    }
                    val end = walked + l
                    if (walked < from) before += listOf(a, at(minOf(end, from)))
                    if (start == null && end >= from) start = at(from)
                    if (stop == null && end >= to) stop = at(to)
                    if (end > to) after += listOf(at(maxOf(walked, to)), b)
                    walked = end
                }
            }
            return RangePreview(
                merge(before),
                merge(after),
                start ?: kept.first().first(),
                stop ?: kept.last().last(),
                range.startPercent.roundToInt(),
                range.stopPercent.roundToInt(),
            )
        }

        private fun length(path: List<Point>) = path.zipWithNext().sumOf { (a, b) -> a.distance(b) }

        /** Consecutive segments sharing their ends joined into polylines (fewer paths to draw). */
        private fun merge(segments: List<List<Point>>): List<List<Point>> = segments.fold(mutableListOf<MutableList<Point>>()) { out, s ->
            val last = out.lastOrNull()
            if (last != null && last.last().distance(s.first()) < 1e-9) last += s.last() else out += s.toMutableList()
            out
        }.filter { it.size >= 2 && length(it) > 1e-9 }
    }
}

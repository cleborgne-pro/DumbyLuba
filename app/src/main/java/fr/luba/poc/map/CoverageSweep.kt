package fr.luba.poc.map

import fr.luba.poc.i18n.tr
import fr.luba.poc.map.CoveragePlanner.factory
import fr.luba.poc.map.CoveragePlanner.parts
import fr.luba.poc.map.CoveragePlanner.points
import kotlin.math.*
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Geometry as JtsGeometry
import org.locationtech.jts.geom.LineString
import org.locationtech.jts.geom.util.AffineTransformation

/** One pass of a sweep and the id of its cell (a sweep numbers its cells angle × 100,000 + rank: [fr.luba.poc.planning.LocalMowingOrder] reads the angle back). */
internal data class SweepLine(val path: List<Point>, val cell: Int)

/**
 * Passes of one zone in one direction for [CoveragePlanner.plan]: parallel rows cut by the area of the pass ends
 * ([sweep]), or the bands of the Optimized mode reoriented where it saves U-turns ([mixed]); every pass checked by
 * [CoverageChecks.valid].
 */
internal class CoverageSweep(request: CoverageRequest, private val inset: JtsGeometry, private val checks: CoverageChecks) {
    private val spacing = request.spacing
    private val sweepOptions = request.sweepOptions

    /**
     * Passes in the direction [angle], one row every [spacing] at [phase] of it, grouped into cells (those of the
     * [SweepOptions.decompose] decomposer, otherwise a segment stays in the cell of the segment of the row before when
     * each overlaps only the other), every other pass of a cell reversed: a zigzag per cell.
     */
    fun sweep(angle: Int, phase: Double = sweepOptions?.phase ?: 0.5): List<SweepLine> {
        val radians = Math.toRadians(angle.toDouble())
        val rotated = AffineTransformation.rotationInstance(-radians).transform(inset)
        val inverse = AffineTransformation.rotationInstance(radians)
        if (sweepOptions?.decompose != null) {
            return sweepOptions.decompose.invoke(rotated).flatMapIndexed { cell, geometry ->
                val bounds=geometry.envelopeInternal
                val count=max(1,ceil(bounds.height/spacing).toInt())
                (0 until count).flatMap { row ->
                    val y=bounds.minY+(row+phase)*bounds.height/count
                    val intersection=clip(geometry,factory.createLineString(arrayOf(Coordinate(bounds.minX-1,y),Coordinate(bounds.maxX+1,y))))
                    parts(intersection).filterIsInstance<LineString>().filter { it.length>0.01 }.sortedBy { it.envelopeInternal.minX }.map { segment ->
                        val path=points(inverse.transform(segment) as LineString).let { if(row%2==0) it else it.reversed() }
                        require(checks.valid(path)) { tr("Unsafe cell segment", "Segment de cellule non sûr") }
                        SweepLine(path,angle*100000+cell)
                    }
                }
            }
        }
        val box = rotated.envelopeInternal
        val rows = max(1,ceil(box.height/spacing).toInt())
        val step = box.height/rows
        data class Interval(val low:Double,val high:Double,val cell:Int)
        val cells=mutableListOf<MutableList<List<Point>>>()
        var previous=emptyList<Interval>()
        for (row in 0 until rows) {
            val y=box.minY+(row+phase)*step
            val cut=clip(rotated,factory.createLineString(arrayOf(Coordinate(box.minX-1,y),Coordinate(box.maxX+1,y))))
            val segments=parts(cut).filterIsInstance<LineString>().filter { it.length>0.01 }.sortedBy { it.envelopeInternal.minX }
            val matches=segments.map { segment -> previous.indices.filter { k ->
                min(segment.envelopeInternal.maxX,previous[k].high)-max(segment.envelopeInternal.minX,previous[k].low)>1e-7 } }
            val next=segments.mapIndexed { index,segment ->
                val parents=matches[index]
                val cell=if(parents.size==1 && matches.count { parents[0] in it }==1) previous[parents[0]].cell
                    else cells.size.also { cells.add(mutableListOf()) }
                cells[cell].add(points(inverse.transform(segment) as LineString))
                Interval(segment.envelopeInternal.minX,segment.envelopeInternal.maxX,cell)
            }
            previous=next
        }
        return cells.flatMapIndexed { cell, paths -> paths.mapIndexed { row,path ->
            val run=if(row%2==0) path else path.reversed()
            require(checks.valid(run)) { tr("Unsafe coverage segment", "Segment de couverture non sûr") }
            SweepLine(run,angle*100000+cell)
        } }
    }
    /**
     * Optimized mode: bands of the [angle] sweep; a band changes orientation only if it clearly saves U-turns (extra link
     * included). Bands kept at the base orientation and adjacent in their passage keep a continuous zigzag.
     * Null if no band gains by changing (the simple candidate is then identical).
     */
    fun mixed(angle: Int): List<SweepLine>? {
        val radians = Math.toRadians(angle.toDouble())
        val rotated = AffineTransformation.rotationInstance(-radians).transform(inset)
        val inverse = AffineTransformation.rotationInstance(radians)
        val layout = MixedSweep.layout(rotated, spacing, sweepOptions?.phase ?: 0.5, max(1.5, 4 * spacing))
        val strips = layout.strips
        fun original(row: MixedSweep.Row) = points(inverse.transform(factory.createLineString(
            arrayOf(Coordinate(row.low, row.y), Coordinate(row.high, row.y)))) as LineString)
        // All the orientations of the computation: a band slightly overlapping its neighbour does not always have its own
        // axis among its edges or its minimum width.
        val searched = (0 until 180 step 15).toList() + sweepOptions?.angles.orEmpty()
        val chained = BooleanArray(strips.size)
        strips.forEachIndexed { i, strip -> strip.chainParent?.let { chained[i] = true; chained[it] = true } }
        val choices = strips.mapIndexed { i, strip ->
            if (strip.rows.size < MixedSweep.MIN_TURNS_SAVED + 1) return@mapIndexed null
            val cell = inverse.transform(MixedSweep.area(strip, layout.step, rotated))
            // A reoriented crumb gains nothing and disorganizes the order of the neighbouring cells.
            if (cell.isEmpty || cell.area < MixedSweep.MIN_AREA_M2) return@mapIndexed null
            var best: Pair<Int, List<List<List<Point>>>>? = null
            var bestCost = MixedSweep.cost(strip.rows.map(::original)) - if (chained[i]) MixedSweep.SWITCH_COST_M else 0.0
            for (alternative in MixedSweep.alternatives(cell, angle, searched)) {
                val cells = try { MixedSweep.fill(cell, alternative, spacing) }
                    catch (e: org.locationtech.jts.geom.TopologyException) { continue }
                if (cells.isEmpty()) continue
                val value = cells.sumOf { MixedSweep.cost(it) } + (cells.size - 1) * MixedSweep.SWITCH_COST_M
                val saved = strip.rows.size - cells.sumOf { it.size }
                if (saved >= MixedSweep.MIN_TURNS_SAVED && value < bestCost && cells.all { it.all(checks::valid) }) {
                    best = alternative to cells; bestCost = value
                }
            }
            best
        }
        // A single orientation overall: already evaluated as the simple candidate.
        if (choices.map { it?.first ?: angle }.distinct().size < 2) return null
        // Consecutive base bands in their passage: a single cell, like the simple sweep.
        val group = IntArray(strips.size)
        strips.forEachIndexed { i, strip ->
            group[i] = strip.chainParent?.takeIf { choices[i] == null && choices[it] == null }?.let { group[it] } ?: i
        }
        val lines = mutableListOf<SweepLine>()
        var nextId = 0
        for (first in strips.indices.filter { group[it] == it }) {
            val alternative = choices[first]
            if (alternative != null) {
                alternative.second.forEach { cell ->
                    val id = angle * 100000 + nextId++
                    cell.forEachIndexed { row, path -> lines.add(SweepLine(if (row % 2 == 0) path else path.reversed(), id)) }
                }
            } else {
                val id = angle * 100000 + nextId++
                strips.indices.filter { group[it] == first }.flatMap { strips[it].rows }.forEachIndexed { row, raw ->
                    val path = original(raw).let { if (row % 2 == 0) it else it.reversed() }
                    require(checks.valid(path)) { tr("Unsafe coverage segment", "Segment de couverture non sûr") }
                    lines.add(SweepLine(path, id))
                }
            }
        }
        return lines
    }

    /**
     * Row cut in the area: the classic JTS overlay sometimes fails on a rotated area ("non-noded intersection", Enfer with
     * a 1 m offset); retried with the robust overlay.
     */
    private fun clip(surface: JtsGeometry, row: LineString): JtsGeometry =
        try { surface.intersection(row) } catch (e: org.locationtech.jts.geom.TopologyException) {
            org.locationtech.jts.operation.overlayng.OverlayNGRobust.overlay(surface, row, org.locationtech.jts.operation.overlayng.OverlayNG.INTERSECTION)
        }
}

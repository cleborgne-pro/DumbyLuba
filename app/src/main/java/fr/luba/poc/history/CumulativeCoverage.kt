package fr.luba.poc.history

import fr.luba.poc.map.Geometry
import fr.luba.poc.map.RobotMap
import fr.luba.poc.map.ShapeKind
import fr.luba.poc.map.excludes
import fr.luba.poc.map.kind

/** A recorded mowing replayed into a [CumulativeCoverage]: its zones, its track and whether it went to the end. */
class CoverageRun(val zoneIds: Collection<Long>, val samples: List<TrackSample>, val complete: Boolean)

/**
 * Real coverage accumulated over the successive mowings of one map, drawn by the "Real coverage" layer: each mowing
 * adds what it mowed to what the previous ones mowed. A zone starts afresh when a mowing targets it after a mowing that
 * went to the end of its route there (new mowing cycle); after an interrupted mowing, the next mowing of the zone, a
 * finishing pass or a painted zone add to it. Only the zones mowed in their current cycle are measured. Not
 * thread-safe: fed and read from one thread.
 */
class CumulativeCoverage(val map: RobotMap, cutWidthM: Double = Geometry.CUT_WIDTH_M) {
    private val builder = CoverageBuilder(map, emptyList(), cutWidthM)
    /** Zones of their current cycle: measured and shown. */
    private val active = LinkedHashSet<Long>()
    /** Zones whose last mowing went to the end: their next mowing starts afresh. */
    private val closed = HashSet<Long>()
    /** Zones begun since this coverage was created, for [absorb]. */
    private val begun = HashSet<Long>()

    /**
     * Map zones of the mowing begun last; empty for a finishing pass or a painted zone, whose temporary zones are not
     * zones of the map.
     */
    var taskZones: Set<Long> = emptySet()
        private set

    /** Start of a mowing of [zoneIds]: the zones it completed last are cleared, the others keep what was mowed. */
    fun begin(zoneIds: Collection<Long>) {
        val zones = zoneIds.filterTo(LinkedHashSet()) { it in builder.zoneIds }
        val restart = zones.filter { it in closed }
        builder.clear(restart)
        closed -= restart.toSet()
        active += zones; begun += zones; taskZones = zones
        builder.newRun()
    }

    /** Next position of the mowing in progress. */
    fun add(sample: TrackSample) = builder.add(sample)

    /** Positions saved before a resume of the mowing in progress, swept on their own. */
    fun addRun(samples: List<TrackSample>) = builder.addRun(samples)

    /** End of the mowing begun last; [complete] when it went to the end of its route. */
    fun end(complete: Boolean) {
        if (complete) closed += taskZones
    }

    /**
     * Adds what the mowings recorded before this coverage was created mowed ([previous], same zones): a zone begun here
     * after [previous] completed it keeps only what was mowed here. Ignored when the zones differ.
     */
    fun absorb(previous: CumulativeCoverage) {
        if (!sameZones(previous.map)) return
        val kept = previous.active.filter { it !in begun || it !in previous.closed }
        builder.merge(previous.builder, kept)
        active += kept
        closed += kept.filter { it in previous.closed && it !in begun }
    }

    /** Coverage of the zones of their current cycle; null before any mowing of a zone of the map. */
    fun snapshot(): CoverageMap? = builder.snapshot(active)

    /** Same zones and no-go zones as [other]: the grids match and the positions can be swept into this one. */
    fun sameZones(other: RobotMap): Boolean = sameZones(map, other)

    companion object {
        /** [a] and [b] have the same zones and no-go zones: a track recorded on one is measured on the other. */
        fun sameZones(a: RobotMap, b: RobotMap): Boolean = outlines(a) == outlines(b)
        private fun outlines(map: RobotMap) = map.shapes.filter { it.kind == ShapeKind.ZONE || it.excludes }

        /** Coverage left on [map] by the recorded mowings [runs], oldest first. */
        fun of(map: RobotMap, runs: Sequence<CoverageRun>, cutWidthM: Double = Geometry.CUT_WIDTH_M): CumulativeCoverage =
            CumulativeCoverage(map, cutWidthM).also { coverage ->
                runs.forEach { run ->
                    coverage.begin(run.zoneIds)
                    run.samples.forEach(coverage::add)
                    coverage.end(run.complete)
                }
            }
    }
}

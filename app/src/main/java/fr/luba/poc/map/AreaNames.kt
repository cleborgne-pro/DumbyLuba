package fr.luba.poc.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import fr.luba.poc.Clock
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.GeometryFactory

/**
 * Area names kept on the phone, for every zone whatever its source (recorded on the robot, driven or drawn in the app).
 * The robot only lets an app read the names of its zones (there is no command to set one), so a name chosen in the app
 * is kept here and shown in place of the robot's.
 *
 * Every area can be renamed in the app, and a remapped area takes its name from the app. A remapped area is a new zone
 * for the robot (new identifier, its own name): every zone seen on a complete map is remembered with its outline, and a new zone whose outline overlaps one that has disappeared
 * ([INHERIT_OVERLAP], intersection over union) takes that one's name and keeps it as an app name.
 *
 * App names (renamed, or inherited) win over the robot's name; the others follow the robot's name.
 */
object AreaNames {
    private const val FILE = "area-names.json"
    /** Overlap (intersection over union) of a new zone with a vanished one for the new zone to take its name. */
    const val INHERIT_OVERLAP = 0.5
    /** A vanished zone is forgotten after this long. */
    const val FORGET_MS = 180L * 24 * 3600 * 1000

    /** [firstSeenMs]: when the zone was first seen; [seenAtMs]: last seen. */
    data class Entry(val id: Long, val name: String, val manual: Boolean, val outline: List<Point>, val seenAtMs: Long,
                     val firstSeenMs: Long = seenAtMs)

    @Volatile var entries: Map<Long, Entry> = emptyMap()
        private set
    @Volatile private var dir: File? = null
    /** List of the area names opened from the Map sheet ([AreaNamesHost]). */
    var editorOpen by mutableStateOf(false)

    fun load(filesDir: File) {
        dir = filesDir
        entries = runCatching { decode(File(filesDir, FILE).takeIf { it.exists() }?.readText() ?: return) }.getOrDefault(emptyMap())
    }

    /** App name of zone [id], or null when it follows the robot's name. */
    fun appName(id: Long): String? = entries[id]?.takeIf { it.manual }?.name

    /** [map] with the app names on its zones (also on [RobotMap.mammotionShapes]); the same instance when none applies. */
    fun over(map: RobotMap, known: Map<Long, Entry> = entries): RobotMap {
        fun renamed(shapes: List<MapShape>): List<MapShape>? {
            var changed = false
            val out = shapes.map { s ->
                val name = known[s.id]?.takeIf { it.manual && s.kind == ShapeKind.ZONE }?.name
                if (name != null && name != s.name) { changed = true; s.copy(name = name) } else s
            }
            return if (changed) out else null
        }
        val shapes = renamed(map.shapes)
        val robot = map.mammotionShapes?.let(::renamed)
        if (shapes == null && robot == null) return map
        return map.copy(shapes = shapes ?: map.shapes, mammotionShapes = robot ?: map.mammotionShapes)
    }

    fun over(corrected: CorrectedMap): CorrectedMap = over(corrected.map).let { if (it === corrected.map) corrected else corrected.copy(map = it) }

    /** Sets the app name of zone [id] ([outline]: its current outline, for a later remap). False when not written. */
    @Synchronized
    fun rename(id: Long, name: String, outline: List<Point>): Boolean {
        val title = name.trim().take(MapCorrections.MAX_NAME_LENGTH)
        if (title.isEmpty()) return false
        val now = Clock.now()
        return write(entries + (id to Entry(id, title, true, outline, now, entries[id]?.firstSeenMs ?: now)))
    }

    /**
     * Zone [id] recorded by the sync in place of [replaced] (its former identifiers): it takes their app name (or their
     * name), before the former zone is deleted. False when nothing was taken over or it could not be written.
     */
    @Synchronized
    fun transfer(id: Long, replaced: Collection<Long>, outline: List<Point>): Boolean {
        val sources = replaced.mapNotNull { entries[it] }
        val source = sources.firstOrNull { it.manual } ?: sources.firstOrNull { it.name.isNotBlank() } ?: return false
        val now = Clock.now()
        return write(entries + (id to Entry(id, source.name, true, outline, now, entries[id]?.firstSeenMs ?: now)))
    }

    /**
     * Remembers the zones of a complete map (the robot's and those added on the phone) and gives each new zone the name
     * of a vanished zone it overlaps ([inherit]). Writes only when something changed.
     */
    @Synchronized
    fun observe(map: RobotMap, corrections: List<MapCorrection>) {
        // Not loaded (unit tests, before the app's start): nothing remembered across maps. Zones added on the phone are
        // remembered under their map identifier ([AddedZone.shapeId]), the one [over] and the Area names list use.
        if (!map.complete || dir == null) return
        val zones = map.originalShapes.filter { it.kind == ShapeKind.ZONE && it.points.size >= 3 }.map { Triple(it.id, it.name, it.points) } +
            corrections.filterIsInstance<AddedZone>().filter { it.enabled && it.points.size >= 3 }.map { Triple(it.shapeId, it.name, it.points) }
        val next = inherit(entries, zones, Clock.now())
        if (next != entries) write(next)
    }

    /** Pure step of [observe]: the remembered zones after seeing [zones] (id, robot or phone name, outline) at [now]. */
    fun inherit(known: Map<Long, Entry>, zones: List<Triple<Long, String, List<Point>>>, now: Long): Map<Long, Entry> {
        val present = zones.map { it.first }.toSet()
        val vanished = known.values.filter { it.id !in present }.toMutableList()
        val next = known.toMutableMap()
        for ((id, name, outline) in zones) {
            val entry = known[id]
            if (entry != null) {
                // Same zone: outline kept up to date, the robot's name followed unless the app named it.
                next[id] = entry.copy(name = if (entry.manual) entry.name else name.trim(), outline = outline, seenAtMs = now)
                continue
            }
            val source = vanished.map { it to overlap(it.outline, outline) }.filter { it.second >= INHERIT_OVERLAP }
                .maxByOrNull { it.second }?.first?.takeIf { it.name.isNotBlank() }
            if (source != null) {
                vanished.remove(source); next.remove(source.id)
                next[id] = Entry(id, source.name, true, outline, now)
            } else next[id] = Entry(id, name.trim(), false, outline, now)
        }
        // Replaced while both existed: the sync records the new zone, reads the map (both there), then deletes the former
        // one; recorded again in the Mammotion app before deleting the old one, the same. A zone that appeared while an
        // overlapping one still existed, and still follows the robot's name, takes that one's name once it has gone.
        for (old in vanished.toList()) {
            if (old.name.isBlank()) continue
            val heir = zones.mapNotNull { (id, _, outline) -> next[id]?.takeIf { e ->
                !e.manual && e.firstSeenMs > old.firstSeenMs && e.firstSeenMs <= old.seenAtMs } }
                .map { it to overlap(old.outline, it.outline) }.filter { it.second >= INHERIT_OVERLAP }.maxByOrNull { it.second }?.first ?: continue
            vanished.remove(old); next.remove(old.id)
            next[heir.id] = heir.copy(name = old.name, manual = true)
        }
        vanished.filter { now - it.seenAtMs > FORGET_MS }.forEach { next.remove(it.id) }
        return next
    }

    private val factory = GeometryFactory()
    /** Intersection over union of two outlines; 0 when degenerate. */
    fun overlap(a: List<Point>, b: List<Point>): Double = try {
        fun poly(p: List<Point>) = factory.createPolygon((p + p[0]).map { Coordinate(it.x, it.y) }.toTypedArray()).buffer(0.0)
        val pa = poly(a); val pb = poly(b)
        val union = pa.union(pb).area
        if (union <= 1e-9) 0.0 else pa.intersection(pb).area / union
    } catch (_: RuntimeException) { 0.0 }

    private fun write(next: Map<Long, Entry>): Boolean {
        val d = dir
        if (d != null) {
            val ok = runCatching {
                val f = File(d, FILE); val tmp = File(d, "$FILE.tmp")
                tmp.writeText(encode(next)); check(tmp.renameTo(f))
            }.isSuccess
            if (!ok) return false
        }
        entries = next
        return true
    }

    fun encode(known: Map<Long, Entry>): String {
        val zones = JSONArray()
        known.values.forEach { e ->
            zones.put(JSONObject().put("id", e.id.toString()).put("name", e.name).put("manual", e.manual).put("seenAt", e.seenAtMs).put("firstSeen", e.firstSeenMs)
                .put("outline", JSONArray().apply { e.outline.forEach { put(JSONArray().put(it.x).put(it.y)) } }))
        }
        return JSONObject().put("schemaVersion", 1).put("zones", zones).toString()
    }

    fun decode(text: String): Map<Long, Entry> {
        val zones = JSONObject(text).getJSONArray("zones")
        return (0 until zones.length()).associate { i ->
            val o = zones.getJSONObject(i)
            val pts = o.getJSONArray("outline")
            val id = o.getString("id").toLong()
            id to Entry(id, o.getString("name"), o.getBoolean("manual"),
                (0 until pts.length()).map { j -> pts.getJSONArray(j).let { Point(it.getDouble(0), it.getDouble(1)) } }, o.getLong("seenAt"),
                o.optLong("firstSeen", o.getLong("seenAt")))
        }
    }
}

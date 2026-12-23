package fr.luba.poc.map

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import fr.luba.poc.i18n.tr
import fr.luba.poc.obstacles.ObstacleKind
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Handle grabbed at the start of a drag. */
internal sealed interface Grab {
    data class Vertex(val index: Int) : Grab
    data class Insert(val after: Int) : Grab
    data class Center(val dx: Double, val dy: Double) : Grab
    data object Resize : Grab
    data object Rotate : Grab
}

/** Map (m) ↔ screen (px) mapping of the editor: framing of the Mammotion map then camera (zoom, rotation, panning). */
internal class EditorView(val projection: MapProjection, val camera: MapCamera, val center: Point) {
    val pxPerMeter: Double get() = projection.scale * camera.zoom
    fun screen(p: Point): Offset {
        val l = projection.screen(p)
        val a = Math.toRadians(camera.rotation)
        val dx = (l.x - center.x) * camera.zoom
        val dy = (l.y - center.y) * camera.zoom
        return Offset((center.x + camera.offset.x + dx * cos(a) - dy * sin(a)).toFloat(),
            (center.y + camera.offset.y + dx * sin(a) + dy * cos(a)).toFloat())
    }
    fun map(o: Offset): Point {
        val l = camera.inverse(Point(o.x.toDouble(), o.y.toDouble()), center)
        return projection.map(Offset(l.x.toFloat(), l.y.toFloat()))
    }
}

/**
 * Edit in progress in the corrections editor ([MapCorrectionEditor]), kept across compositions: the shape and its tool or
 * the addition in progress, the boundary being drawn with its history, the simple shape being placed, the panels and the
 * message, the framing of the map. Its functions are the edits the gestures and the panels make.
 */
@Stable
internal class CorrectionEditState {
    var selectedId by mutableStateOf<Long?>(null)
    var tool by mutableStateOf(EditTool.POINTS)
    var creating by mutableStateOf<Creating?>(null)
    var editingId by mutableStateOf<Long?>(null)
    // Boundary being edited (Points, Edge, no-go drawing), its starting point and the history for ↶.
    var draft by mutableStateOf<List<Point>?>(null)
    var draftBase by mutableStateOf<List<Point>?>(null)
    var history by mutableStateOf(listOf<List<Point>>())
    var usedPoints by mutableStateOf(false)
    var usedEdge by mutableStateOf(false)
    var edgeLine by mutableStateOf(listOf<Point>())
    var otherSide by mutableStateOf(false)
    var selectedVertex by mutableStateOf<Int?>(null)
    var primitive by mutableStateOf<PrimitiveShape?>(null)
    var removing by mutableStateOf(false)
    var offset by mutableFloatStateOf(0f)
    var obstacleKind by mutableStateOf(ObstacleKind.TREE)
    var listOpen by mutableStateOf(false)
    var showOriginal by mutableStateOf(false)
    var undoList by mutableStateOf<List<MapCorrection>?>(null)
    var notice by mutableStateOf<String?>(null)
    var confirmReset by mutableStateOf(false)
    var camera by mutableStateOf(MapCamera())
    var size by mutableStateOf(IntSize.Zero)
    var dragging by mutableStateOf(false)

    /** Editor state a preview is computed for ([EditorPreview.key]): a preview of an earlier state cannot be validated. */
    fun previewKey(corrections: List<MapCorrection>, raw: RobotMap) =
        listOf<Any?>(corrections, raw, selectedId, tool, creating, editingId, draft, draftBase, primitive, removing, offset, obstacleKind)

    /** A boundary is drawn or edited point by point: drawn over the map, its shape hidden from it. */
    fun drafting(target: MapShape?) = creating == Creating.TRACE || (target != null && (tool == EditTool.POINTS || tool == EditTool.EDGE))

    /** A simple shape is being placed: a new no-go shape or obstacle, or a shape added to or removed from [target]. */
    fun primitiveShown(target: MapShape?) =
        primitive != null && (creating == Creating.SHAPE || creating == Creating.OBSTACLE || (target != null && tool == EditTool.SHAPE))

    fun resetEdit() {
        selectedId = null; tool = EditTool.POINTS; creating = null; editingId = null
        draft = null; draftBase = null; history = emptyList(); usedPoints = false; usedEdge = false
        edgeLine = emptyList(); otherSide = false; selectedVertex = null; primitive = null; removing = false; offset = 0f
    }

    /** [list] saved by [save]: its [message] shown, with "Undo" back to [before] when [undoable], and the edit closed. */
    fun commit(save: (List<MapCorrection>) -> Boolean, before: List<MapCorrection>, list: List<MapCorrection>, message: String, undoable: Boolean) {
        if (save(list)) {
            undoList = if (undoable) before else null
            notice = message
            resetEdit()
        } else notice = tr("Could not save", "Enregistrement impossible")
    }

    /** Primitive placed at the center of the screen, at a readable size. */
    fun newPrimitive(kind: PrimitiveKind, sizeM: Double, view: EditorView): PrimitiveShape {
        val c = view.map(Offset(view.center.x.toFloat(), (size.height * 0.30f)))
        return PrimitiveShape(kind, c, sizeM, sizeM)
    }

    fun startTool(t: EditTool, shape: MapShape?, view: EditorView) {
        if (shape == null) return
        val pointTools = setOf(EditTool.POINTS, EditTool.EDGE)
        if (t !in pointTools && tool in pointTools && draft != null && draft != draftBase) {
            notice = tr("Validate or discard the current edit before changing tools", "Validez ou abandonnez la retouche en cours avant de changer d'outil"); return
        }
        if (t != EditTool.SHAPE) primitive = null
        if (t != EditTool.OFFSET) offset = 0f
        if (t !in pointTools) { draft = null; draftBase = null; history = emptyList() }
        tool = t; selectedVertex = null; edgeLine = emptyList()
        if ((t == EditTool.POINTS || t == EditTool.EDGE) && draft == null) { draft = shape.points; draftBase = shape.points }
        if (t == EditTool.SHAPE && primitive == null) primitive = newPrimitive(PrimitiveKind.SQUARE, 1.0, view)
    }

    fun pushHistory() { draft?.let { history = history + listOf(it) } }

    fun reopen(c: MapCorrection) {
        resetEdit(); listOpen = false; editingId = c.id
        when (c) {
            is ShapeOffset -> { selectedId = c.target; tool = EditTool.OFFSET; offset = c.distanceM.toFloat() }
            is ShapePatch -> { selectedId = c.target; tool = EditTool.SHAPE; primitive = c.primitive; removing = c.removing }
            is AddedNoGo -> when (c.origin) {
                NoGoOrigin.TRACE -> { creating = Creating.TRACE; draft = c.points }
                NoGoOrigin.SHAPE -> { creating = Creating.SHAPE; primitive = c.primitive }
                NoGoOrigin.OBSTACLE -> {
                    creating = Creating.OBSTACLE; primitive = c.primitive
                    obstacleKind = ObstacleKind.entries.firstOrNull { it.matches(c.label) } ?: ObstacleKind.OTHER
                }
            }
            // DumbyLuba zone or passage: not reopened (its outline is edited by tapping it on the map, as a new correction).
            is AddedZone, is AddedPassage -> Unit
        }
    }

    /** New drawn no-go zone, simple-shape no-go zone or round obstacle, placed by the next taps. */
    fun startNoGo() { creating = Creating.TRACE; draft = emptyList(); history = emptyList() }
    fun startShape(view: EditorView) { creating = Creating.SHAPE; primitive = newPrimitive(PrimitiveKind.SQUARE, 1.0, view) }
    fun startObstacle(view: EditorView) {
        creating = Creating.OBSTACLE; obstacleKind = ObstacleKind.TREE
        primitive = newPrimitive(PrimitiveKind.CIRCLE, ObstacleKind.TREE.defaultRadiusM * 2 + 0.2, view)
    }

    fun changeKind(k: PrimitiveKind) { primitive = primitive?.let { PrimitiveShape(k, it.center, it.widthM, it.heightM, it.rotationDeg) } }
    fun chooseObstacle(k: ObstacleKind) {
        obstacleKind = k; primitive = primitive?.let { it.copy(widthM = k.defaultRadiusM * 2 + 0.2, heightM = k.defaultRadiusM * 2 + 0.2) }
    }
    fun changeRadius(r: Double) { primitive = primitive?.copy(widthM = r * 2, heightM = r * 2) }

    /** ↶ of a drawing: the point placed last, or the move before it. */
    fun undoDrawing() { history.lastOrNull()?.let { draft = it; history = history.dropLast(1) } ?: run { draft = draft?.dropLast(1) } }
    /** ↶ of a boundary edit: the boundary before the last move, insertion or edge. */
    fun undoEdit() { history.lastOrNull()?.let { draft = it; history = history.dropLast(1); selectedVertex = null } }

    /** The edge drawn replaces the part of the boundary between its ends. */
    fun applyEdge() {
        val replaced = draft?.let { EdgeRedraw.replace(it, edgeLine, otherSide) }
        if (replaced != null) { pushHistory(); draft = replaced; usedEdge = true; edgeLine = emptyList(); otherSide = false }
        else notice = tr("Edge not possible: ends too close", "Bord impossible : extrémités trop proches")
    }

    fun deleteVertex(i: Int) { draft?.let { PointEditing.remove(it, i) }?.let { pushHistory(); draft = it; usedPoints = true; selectedVertex = null } }

    /**
     * Tap at [m] on the map: a point of the drawing, the centre of the shape being placed, a point of the edge being
     * redrawn, a handle of [target] ([grab]); with nothing selected, the shape of [shapes] to correct.
     */
    fun tap(m: Point, target: MapShape?, shapes: List<MapShape>, view: EditorView, grab: () -> Grab?) {
        notice = null
        when {
            creating == Creating.TRACE -> { pushHistory(); draft = (draft ?: emptyList()) + m }
            creating == Creating.SHAPE || creating == Creating.OBSTACLE -> primitive = primitive?.copy(center = m)
            target != null && tool == EditTool.EDGE -> edgeLine = edgeLine + m
            target != null && tool == EditTool.SHAPE -> primitive = primitive?.copy(center = m)
            target != null && tool == EditTool.POINTS -> {
                val g = grab()
                selectedVertex = when (g) {
                    is Grab.Vertex -> g.index
                    is Grab.Insert -> { pushHistory(); draft = PointEditing.insertAfter(requireNotNull(draft), g.after); usedPoints = true; g.after + 1 }
                    else -> null
                }
            }
            target != null -> Unit
            else -> {
                // Selection: a (smaller) no-go zone before the zone containing it.
                val pick = shapes.filter { it.kind == ShapeKind.NO_GO && it.points.size >= 3 && Geometry.inside(m, it.points) }
                    .minByOrNull { MapCorrections.polygonArea(it.points) }
                    ?: shapes.filter { it.kind == ShapeKind.ZONE && it.points.size >= 3 && Geometry.inside(m, it.points) }
                        .minByOrNull { MapCorrections.polygonArea(it.points) }
                if (pick != null) { selectedId = pick.id; listOpen = false; tool = EditTool.POINTS; startTool(EditTool.POINTS, pick, view) }
            }
        }
    }

    fun dragStart(g: Grab): Grab {
        dragging = true
        return when (g) {
            is Grab.Insert -> { pushHistory(); draft = PointEditing.insertAfter(requireNotNull(draft), g.after); usedPoints = true; Grab.Vertex(g.after + 1) }
            is Grab.Vertex -> { pushHistory(); usedPoints = true; g }
            else -> g
        }
    }

    fun drag(g: Grab, m: Point) {
        val p = primitive
        when (g) {
            is Grab.Vertex -> draft = draft?.let { PointEditing.move(it, g.index, m) }
            is Grab.Center -> if (p != null) primitive = p.copy(center = Point(m.x - g.dx, m.y - g.dy))
            Grab.Resize -> if (p != null) {
                val local = p.toLocal(m)
                val minS = PrimitiveShape.MIN_SIZE_M
                val maxS = PrimitiveShape.MAX_SIZE_M
                primitive = if (p.kind == PrimitiveKind.CIRCLE) {
                    val d = (2 * m.distance(p.center)).coerceIn(minS, maxS)
                    p.copy(widthM = d, heightM = d)
                } else p.copy(widthM = (2 * abs(local.x)).coerceIn(minS, maxS), heightM = (2 * abs(local.y)).coerceIn(minS, maxS))
            }
            Grab.Rotate -> if (p != null) {
                val deg = Math.toDegrees(atan2(m.y - p.center.y, m.x - p.center.x)) - 90.0
                primitive = p.copy(rotationDeg = MapCamera.signedDegrees(deg))
            }
            is Grab.Insert -> Unit
        }
    }

    /** Camera framing [points] in the upper part of the map, seen through [view]. */
    fun focus(points: List<Point>, view: EditorView) {
        if (points.isEmpty() || size.width == 0) return
        val c = Point((points.minOf { it.x } + points.maxOf { it.x }) / 2, (points.minOf { it.y } + points.maxOf { it.y }) / 2)
        val extent = max(points.maxOf { it.x } - points.minOf { it.x }, points.maxOf { it.y } - points.minOf { it.y }).coerceAtLeast(1.0)
        val zoom = (size.width * 0.6 / (extent * view.projection.scale)).coerceIn(0.5, 20.0)
        val layer = view.projection.screen(c)
        val screenTarget = Point(view.center.x, size.height * 0.30)
        camera = MapCamera(zoom, camera.rotation).following(Point(layer.x.toDouble(), layer.y.toDouble()), view.center, screenTarget)
    }
}

/**
 * Handles of the edit on screen, as the editor draws them and the gestures grab them: the points of the boundary (thinned
 * out when they crowd), the "+" marks between two of them, the centre, size and rotation handles of the simple shape.
 */
internal class EditorHandles(val view: EditorView, private val handlePx: Float, private val spacingPx: Float, private val rotateExtraPx: Float) {
    fun vertexHandles(points: List<Point>): List<Int> =
        PointEditing.handles(points, spacingPx.toDouble()) { p -> view.screen(p).let { Point(it.x.toDouble(), it.y.toDouble()) } }

    fun insertMarks(points: List<Point>, handles: List<Int>): List<Pair<Int, Point>> {
        val n = points.size
        return handles.mapNotNull { i ->
            val j = (i + 1) % n
            if (j !in handles) return@mapNotNull null
            val a = view.screen(points[i]); val b = view.screen(points[j])
            if ((a - b).getDistance() < spacingPx * 2.2f) null else i to Point((points[i].x + points[j].x) / 2, (points[i].y + points[j].y) / 2)
        }
    }

    fun rotateHandle(p: PrimitiveShape): Point = p.toMap(Point(0.0, p.heightM / 2 + rotateExtraPx / view.pxPerMeter))
    fun resizeHandle(p: PrimitiveShape): Point = if (p.kind == PrimitiveKind.CIRCLE) p.toMap(Point(p.widthM / 2, 0.0)) else p.corner()

    /** Handle of the edit [edit] of [target] under [o]: of the simple shape being placed first, then of the boundary. */
    fun hit(o: Offset, edit: CorrectionEditState, target: MapShape?): Grab? {
        val reach = handlePx * 1.2f
        edit.primitive?.takeIf { edit.primitiveShown(target) }?.let { p ->
            if (p.kind != PrimitiveKind.CIRCLE && (view.screen(rotateHandle(p)) - o).getDistance() <= reach) return Grab.Rotate
            if ((view.screen(resizeHandle(p)) - o).getDistance() <= reach) return Grab.Resize
            val m = view.map(o)
            if (Geometry.inside(m, p.polygon()) || (view.screen(p.center) - o).getDistance() <= reach) return Grab.Center(m.x - p.center.x, m.y - p.center.y)
        }
        val points = edit.draft
        if (points != null && (edit.creating == Creating.TRACE || (target != null && edit.tool == EditTool.POINTS))) {
            val handles = if (edit.creating == Creating.TRACE) points.indices.toList() else vertexHandles(points)
            handles.filter { (view.screen(points[it]) - o).getDistance() <= reach }
                .minByOrNull { (view.screen(points[it]) - o).getDistance() }?.let { return Grab.Vertex(it) }
            if (points.size >= 3) insertMarks(points, handles).firstOrNull { (view.screen(it.second) - o).getDistance() <= reach }
                ?.let { return Grab.Insert(it.first) }
        }
        return null
    }
}

package fr.luba.poc.map

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import fr.luba.poc.Clock
import fr.luba.poc.i18n.tr
import fr.luba.poc.obstacles.ObstacleKind
import fr.luba.poc.ui.components.LubaDialog
import fr.luba.poc.ui.components.PrimaryPillButton
import fr.luba.poc.ui.components.SecondaryPillButton
import fr.luba.poc.ui.theme.Dimens
import fr.luba.poc.ui.theme.LubaColors
import fr.luba.poc.ui.theme.MammotionColors
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Edit tool of the selected shape. */
internal enum class EditTool(private val en: String, private val fr: String) {
    POINTS("Points", "Points"), EDGE("Edge", "Bord"), SHAPE("Shape", "Forme"), OFFSET("Offset", "Décalage");
    val label: String get() = tr(en, fr)
}

/** Addition in progress: drawn no-go zone, simple-shape no-go zone, round obstacle. */
internal enum class Creating { TRACE, SHAPE, OBSTACLE }

/** Preview computed off the UI thread: candidate correction, resulting map, added / removed areas. */
internal class EditorPreview(
    val candidate: MapCorrection?,
    val result: CorrectedMap,
    val added: List<List<Point>>,
    val removed: List<List<Point>>,
    val beforeArea: Double?,
    val afterArea: Double?,
    val outsideM2: Double,
    /** Refused draft (self-crossing, too small): reason displayed, nothing to validate. */
    val refusal: String? = null,
    /** Editor state that produced this preview: a preview of an earlier state cannot be validated. */
    val key: List<Any?> = emptyList(),
)

/** Gesture functions of the last composition (the gesture block, started once, reads them again on each event). */
private class GestureHandlers(
    val view: EditorView,
    val hit: (Offset) -> Grab?,
    val dragStart: (Grab) -> Grab,
    val drag: (Grab, Point) -> Unit,
    val dragEnd: () -> Unit,
    val tap: (Offset) -> Unit,
)

/**
 * Full-screen editor of the map's **local corrections**: edit of a zone or a no-go zone (points, redrawn edge, shape
 * added or removed, offset), new no-go zones (drawing, shape, obstacle) and list of corrections (disable, show, edit,
 * delete, restore all). The Mammotion map [raw] is never modified: [onSave] receives the full list of corrections and
 * returns false if it could not be saved.
 */
@Composable
fun MapCorrectionEditor(
    raw: RobotMap,
    corrections: List<MapCorrection>,
    onSave: (List<MapCorrection>) -> Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MammotionColors
    val density = LocalDensity.current
    val corrected = remember(raw, corrections) { MapCorrections.apply(raw, corrections) }
    val edit = remember { CorrectionEditState() }

    val target: MapShape? = edit.selectedId?.let { id -> corrected.map.shapes.firstOrNull { it.id == id } }
    val editing: MapCorrection? = edit.editingId?.let { id -> corrections.firstOrNull { it.id == id } }
    val bounds = remember(raw) { MapBounds.of(raw.shapes.flatMap { it.points }) }
    val view = run {
        val w = edit.size.width.toFloat().coerceAtLeast(1f)
        val h = edit.size.height.toFloat().coerceAtLeast(1f)
        val top = with(density) { 96.dp.toPx() }
        val proj = mapScreenProjection(bounds, Size(w, h), top, h * 0.40f)
        EditorView(proj, edit.camera, Point(w / 2.0, h / 2.0))
    }
    val handles = EditorHandles(view, with(density) { 22.dp.toPx() }, with(density) { 26.dp.toPx() }, with(density) { 36.dp.toPx() })

    // Candidate correction and resulting map, recomputed after a short pause (smooth dragging).
    val previewKey = edit.previewKey(corrections, raw)
    val preview by produceEditorPreview(edit, previewKey, raw, corrections, corrected, target, editing)
    val freshPreview = preview?.takeIf { it.key == previewKey }

    fun commit(list: List<MapCorrection>, message: String, undoable: Boolean) = edit.commit(onSave, corrections, list, message, undoable)

    val handlers = GestureHandlers(view, { o -> handles.hit(o, edit, target) }, edit::dragStart, edit::drag, { edit.dragging = false }) { o ->
        edit.tap(view.map(o), target, corrected.map.shapes, view) { handles.hit(o, edit, target) }
    }

    BackHandler {
        when {
            edit.listOpen -> edit.listOpen = false
            target != null || edit.creating != null -> edit.resetEdit()
            else -> onClose()
        }
    }

    Box(modifier.fillMaxSize().background(colors.MapBackground)) {
        CorrectionEditorMap(edit, handlers, handles, raw, corrected, preview, target)

        EditorHeader(corrections.count { it.enabled }, onBack = { if (target != null || edit.creating != null) edit.resetEdit() else onClose() },
            onOriginal = { edit.showOriginal = it }, onList = { edit.listOpen = !edit.listOpen; if (edit.listOpen) edit.resetEdit() },
            modifier = Modifier.align(Alignment.TopCenter))

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(Dimens.Md),
            verticalArrangement = Arrangement.spacedBy(Dimens.Sm)) {
            edit.notice?.let { text ->
                NoticeBar(text, edit.undoList?.let { previous ->
                    { if (onSave(previous)) { edit.notice = tr("Correction restored", "Correction rétablie"); edit.undoList = null } }
                }, onDismiss = { edit.notice = null; edit.undoList = null })
            }
            EditorPanel { CorrectionPanel(edit, raw, corrections, corrected, target, editing, freshPreview, view, ::commit) }
        }
    }

    if (edit.confirmReset) ResetCorrectionsDialog(corrections.size, onKeep = { edit.confirmReset = false }) {
        edit.confirmReset = false; commit(emptyList(), tr("Mammotion map restored", "Carte Mammotion rétablie"), true); edit.listOpen = true
    }

    LaunchedEffect(edit.notice) { if (edit.notice != null && edit.undoList == null) { delay(4000); edit.notice = null } }
}

/**
 * Preview of the edit in progress ([editorPreview]), computed off the UI thread after a short pause; not recomputed while
 * a handle is dragged.
 */
@Composable
private fun produceEditorPreview(edit: CorrectionEditState, key: List<Any?>, raw: RobotMap, corrections: List<MapCorrection>, corrected: CorrectedMap,
                                 target: MapShape?, editing: MapCorrection?): State<EditorPreview?> =
    produceState<EditorPreview?>(null, corrections, raw, edit.selectedId, edit.tool, edit.creating, edit.editingId, edit.draft, edit.draftBase,
        edit.primitive, edit.removing, edit.offset, edit.obstacleKind, edit.dragging) {
        if (edit.dragging) return@produceState
        delay(40)
        value = withContext(Dispatchers.Default) {
            runCatching { editorPreview(edit, key, raw, corrections, corrected, target, editing) }.getOrNull()
        }
    }

/** Candidate correction of the edit [edit] of [target], the map it gives, the areas it adds and removes, or its refusal. */
private fun editorPreview(edit: CorrectionEditState, key: List<Any?>, raw: RobotMap, corrections: List<MapCorrection>, corrected: CorrectedMap,
                          target: MapShape?, editing: MapCorrection?): EditorPreview {
    val creating = edit.creating
    val draftKind = if (creating == Creating.TRACE) ShapeKind.NO_GO else target?.kind ?: ShapeKind.ZONE
    val drafted = creating == Creating.TRACE || (creating == null && target != null && (edit.tool == EditTool.POINTS || edit.tool == EditTool.EDGE))
    val refusal = edit.draft?.takeIf { drafted && it.size >= 3 }?.let { (MapCorrections.check(it, draftKind) as? ShapeResult.Refused)?.reason }
    val candidate = if (refusal != null) null else candidate(corrections, raw, target, editing, edit.editingId, edit.tool, creating, edit.draft,
        edit.draftBase, edit.usedPoints, edit.usedEdge, edit.primitive, edit.removing, edit.offset.toDouble(), edit.obstacleKind)
    val list = when {
        candidate == null -> corrections
        edit.editingId != null -> corrections.map { if (it.id == candidate.id) candidate else it }
        else -> corrections + candidate
    }
    val result = if (candidate == null) corrected else MapCorrections.apply(raw, list)
    val shapeId = candidate?.let(MapCorrections::shapeOf)
    val after = shapeId?.let { id -> result.map.shapes.firstOrNull { it.id == id } }
    val original = shapeId?.let { id -> raw.shapes.firstOrNull { it.id == id } }
    val before = shapeId?.let { id -> corrected.map.shapes.firstOrNull { it.id == id } }
    val (add, cut) = if (after != null && original != null) MapCorrections.diff(original.points, after.points) else "" to ""
    return EditorPreview(candidate, result, MapCorrections.rings(add), MapCorrections.rings(cut),
        before?.points?.let(MapCorrections::polygonArea), after?.points?.let(MapCorrections::polygonArea),
        if (after != null && original != null && after.kind == ShapeKind.ZONE) MapCorrections.outside(after.points, original.points) else 0.0,
        refusal, key)
}

/**
 * Map of the editor: the lawn as corrected (or the Mammotion map), the areas the candidate adds and removes, the boundary
 * being edited with its handles, the simple shape being placed. One finger drags a handle or moves the map, two fingers
 * zoom and rotate, a tap goes to [GestureHandlers.tap].
 */
@Composable
private fun CorrectionEditorMap(edit: CorrectionEditState, handlers: GestureHandlers, handles: EditorHandles, raw: RobotMap, corrected: CorrectedMap,
                                preview: EditorPreview?, target: MapShape?) {
    val colors = MammotionColors
    // Read by the gesture block (started once): always the functions of the last composition.
    val current by rememberUpdatedState(handlers)
    val view = handles.view
    val drafting = edit.drafting(target)
    val draftedId = when {
        edit.creating == Creating.TRACE -> edit.editingId?.let(MapCorrections::shapeId)
        drafting -> edit.selectedId
        else -> null
    }
    val shownMap = when {
        edit.showOriginal -> raw
        drafting -> corrected.map.copy(shapes = corrected.map.shapes.filter { it.id != draftedId })
        else -> preview?.result?.map ?: corrected.map
    }
    Canvas(Modifier.fillMaxSize().onSizeChanged { edit.size = it }.pointerInput(Unit) { editorGestures(edit) { current } }) {
        val unit = 1.dp.toPx()
        fun path(points: List<Point>, closed: Boolean) = Path().apply {
            points.forEachIndexed { i, p -> val s = view.screen(p); if (i == 0) moveTo(s.x, s.y) else lineTo(s.x, s.y) }
            if (closed) close()
        }
        drawLawn(shownMap, { it.id == edit.selectedId }, ::path, unit, colors)
        if (!edit.showOriginal) drawCorrectionMarks(raw, corrected, edit.selectedId, ::path, unit, colors)
        preview?.takeIf { !edit.showOriginal && !drafting }?.let { drawAreas(it.added, it.removed, ::path, unit, colors) }
        raw.station?.let { s -> drawCircle(colors.Ink, 6 * unit, view.screen(s.point)); drawCircle(Color.White, 3 * unit, view.screen(s.point)) }
        if (edit.showOriginal) return@Canvas
        // Boundary being edited: filled according to its kind, green edging, handles.
        val points = edit.draft
        if (drafting && points != null) drawDraft(points, edit, target, handles, ::path, unit, colors)
        edit.primitive?.takeIf { edit.primitiveShown(target) }?.let { p ->
            drawPrimitive(p, if (edit.removing && edit.creating == null) colors.Danger else colors.Green, handles, ::path, unit)
        }
    }
}

/**
 * Gestures of the editor map: two fingers zoom, rotate and pan; one finger drags the handle it went down on, or pans the
 * map; a touch that does not move is a tap. The functions of [handlers] are read again on each event.
 */
private suspend fun PointerInputScope.editorGestures(edit: CorrectionEditState, handlers: () -> GestureHandlers) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val grabbed = handlers().hit(down.position)
        var active: Grab? = null
        var moved = false
        var multi = false
        do {
            val event = awaitPointerEvent()
            if (event.changes.count { it.pressed } > 1) {
                multi = true
                val centroid = event.calculateCentroid(useCurrent = false)
                if (centroid != Offset.Unspecified) {
                    val pan = event.calculatePan()
                    edit.camera = edit.camera.transform(Point(centroid.x.toDouble(), centroid.y.toDouble()), handlers().view.center,
                        Point(pan.x.toDouble(), pan.y.toDouble()), event.calculateZoom().toDouble(), event.calculateRotation().toDouble())
                }
            } else if (!multi) {
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change != null && change.pressed) {
                    if (!moved && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                        moved = true
                        if (grabbed != null) active = handlers().dragStart(grabbed)
                    }
                    if (moved) {
                        val a = active
                        if (a != null) handlers().drag(a, handlers().view.map(change.position))
                        else edit.camera = edit.camera.copy(offset = Point(edit.camera.offset.x + change.positionChange().x,
                            edit.camera.offset.y + change.positionChange().y))
                    }
                }
            }
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
        if (active != null) handlers().dragEnd()
        if (!moved && !multi) handlers().tap(down.position)
    }
}

/** Panel of the editor: the list of corrections, the addition or the shape being edited, or the choice of what to correct. */
@Composable
private fun CorrectionPanel(edit: CorrectionEditState, raw: RobotMap, corrections: List<MapCorrection>, corrected: CorrectedMap, target: MapShape?,
                            editing: MapCorrection?, preview: EditorPreview?, view: EditorView, commit: (List<MapCorrection>, String, Boolean) -> Unit) {
    // A validated correction replaces the one reopened, or is added.
    fun validate(c: MapCorrection) = commit(if (edit.editingId != null) corrections.map { if (it.id == c.id) c else it } else corrections + c,
        tr("Correction saved: ${c.label}", "Correction enregistrée : ${c.label}") + stationWarning(raw, c), false)
    val pendingCreation = edit.creating
    when {
        edit.listOpen -> CorrectionList(corrections, corrected, onToggle = { c, on ->
            commit(corrections.map { if (it.id == c.id) it.withEnabled(on) else it },
                if (on) tr("Correction enabled again", "Correction réactivée") else tr("Correction disabled", "Correction désactivée"), false)
            edit.listOpen = true
        }, onShow = { c ->
            val id = MapCorrections.shapeOf(c)
            corrected.map.shapes.firstOrNull { it.id == id }?.let { edit.focus(it.points, view) }
        }, onEdit = { edit.reopen(it) }, onDelete = { c ->
            val n = MapCorrections.dependents(corrections, c.id)
            commit(MapCorrections.remove(corrections, c.id), if (n > 1) tr("Correction and ${n - 1} linked edit(s) deleted",
                "Correction et ${n - 1} retouche(s) liée(s) supprimées") else tr("Correction deleted", "Correction supprimée"), true)
            edit.listOpen = true
        }, onResetAll = { edit.confirmReset = true })
        pendingCreation != null -> CreatePanel(pendingCreation, editing != null, edit.draft, edit.primitive, edit.obstacleKind, preview,
            onKind = edit::changeKind, onObstacle = edit::chooseObstacle, onRadius = edit::changeRadius, onUndo = edit::undoDrawing,
            onCancel = edit::resetEdit, onValidate = ::validate)
        target != null -> ShapePanel(target, edit.tool, editing != null, edit.draft, edit.draftBase, edit.edgeLine, edit.otherSide,
            edit.selectedVertex, edit.primitive, edit.removing, edit.offset, preview, edit.history.isNotEmpty(),
            onTool = { edit.startTool(it, target, view) }, onEdgeApply = edit::applyEdge, onEdgeUndo = { edit.edgeLine = edit.edgeLine.dropLast(1) },
            onOtherSide = { edit.otherSide = !edit.otherSide }, onDeleteVertex = edit::deleteVertex, onUndo = edit::undoEdit,
            onKind = edit::changeKind, onRemoving = { edit.removing = it }, onOffset = { edit.offset = it }, onCancel = edit::resetEdit,
            onValidate = ::validate)
        else -> BrowsePanel(corrections.size, onNoGo = edit::startNoGo, onShape = { edit.startShape(view) },
            onObstacle = { edit.startObstacle(view) }, onList = { edit.listOpen = true })
    }
}

/** "Restore everything?": [count] local corrections deleted, the next message offering to undo it. */
@Composable
private fun ResetCorrectionsDialog(count: Int, onKeep: () -> Unit, onRestore: () -> Unit) {
    LubaDialog(onDismissRequest = onKeep, title = tr("Restore everything?", "Tout rétablir ?"), content = {
        Text(tr("The $count local corrections are deleted: the map becomes the Mammotion one again. " +
            "\"Undo\" in the next message restores them.",
            "Les $count corrections locales sont supprimées : la carte redevient celle de Mammotion. " +
            "« Annuler » dans le message suivant les rétablit."), style = MaterialTheme.typography.bodyMedium)
    }, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.Sm)) {
            SecondaryPillButton(tr("Keep", "Garder"), onKeep, Modifier.weight(1f))
            PrimaryPillButton(tr("Restore everything", "Tout rétablir"), onRestore, Modifier.weight(1f))
        }
    })
}

/** Warning if a correction brings a no-go zone close to the station (docking hindered). */
private fun stationWarning(raw: RobotMap, c: MapCorrection): String {
    val station = raw.station?.point ?: return ""
    val map = MapCorrections.apply(raw, listOf(c)).map
    val shapeId = MapCorrections.shapeOf(c) ?: return ""
    val shape = map.shapes.firstOrNull { it.id == shapeId && it.kind == ShapeKind.NO_GO } ?: return ""
    val near = Geometry.inside(station, shape.points) ||
        shape.points.indices.any { i -> Geometry.distance(station, shape.points[i], shape.points[(i + 1) % shape.points.size]) < 1.0 }
    return if (near) tr(" · warning: no-go zone less than 1 m from the station", " · attention : no-go à moins de 1 m de la station") else ""
}

/** Builds the correction described by the editor state; null as long as nothing has changed. */
private fun candidate(
    corrections: List<MapCorrection>, raw: RobotMap, target: MapShape?, editing: MapCorrection?, editingId: Long?,
    tool: EditTool, creating: Creating?, draft: List<Point>?, draftBase: List<Point>?, usedPoints: Boolean, usedEdge: Boolean,
    primitive: PrimitiveShape?, removing: Boolean, offset: Double, obstacleKind: ObstacleKind,
): MapCorrection? {
    val id = editingId ?: MapCorrections.nextId(corrections)
    val created = editing?.createdAtMs ?: Clock.now()
    val enabled = editing?.enabled ?: true
    if (creating != null) return when (creating) {
        Creating.TRACE -> draft?.takeIf { it.size >= 3 }?.let {
            val areaText = MapCorrections.squareMeters(MapCorrections.polygonArea(it))
            AddedNoGo(id, created, tr("Drawn no-go · $areaText", "No-go tracée · $areaText"), it, NoGoOrigin.TRACE, enabled = enabled)
        }
        Creating.SHAPE -> primitive?.let {
            val label = tr("${it.kind.label} no-go · ${it.sizeText()}", "No-go ${it.kind.label.lowercase()} · ${it.sizeText()}")
            AddedNoGo(id, created, label, it.polygon(), NoGoOrigin.SHAPE, it, enabled)
        }
        Creating.OBSTACLE -> primitive?.let { AddedNoGo(id, created, "${obstacleKind.label} · ${it.sizeText()}", it.polygon(), NoGoOrigin.OBSTACLE, it, enabled) }
    }
    val shape = target ?: return null
    val name = MapCorrections.shapeName(shape)
    val fingerprint = raw.shapes.firstOrNull { it.id == shape.id }?.let(MapCorrections::fingerprint)
    return when (tool) {
        EditTool.SHAPE -> primitive?.let { p ->
            val wkt = MapCorrections.primitiveWkt(p)
            ShapePatch(id, created, if (removing) tr("$name · ${p.kind.label.lowercase()} removed ${p.sizeText()}", "$name · ${p.kind.label.lowercase()} retiré ${p.sizeText()}")
                else tr("$name · ${p.kind.label.lowercase()} added ${p.sizeText()}", "$name · ${p.kind.label.lowercase()} ajouté ${p.sizeText()}"), shape.id, fingerprint,
                if (removing) "" else wkt, if (removing) wkt else "", CorrectionTool.SHAPE, p, removing, enabled)
        }
        EditTool.OFFSET -> offset.takeIf { abs(it) >= 0.01 }?.let {
            val label = tr("$name · offset ${MapCorrections.centimeters(it)}", "$name · décalage ${MapCorrections.centimeters(it)}")
            ShapeOffset(id, created, label, shape.id, fingerprint, it, enabled)
        }
        EditTool.POINTS, EditTool.EDGE -> {
            val before = draftBase ?: return null
            val after = draft ?: return null
            if (after == before) return null
            // Self-crossing boundary: refusal shown by the preview, no correction offered.
            if (MapCorrections.check(after, shape.kind) is ShapeResult.Refused) return null
            val (add, cut) = MapCorrections.diff(before, after)
            if (add.isEmpty() && cut.isEmpty()) return null
            val what = when {
                usedEdge && usedPoints -> tr("boundary edited", "contour retouché")
                usedEdge -> tr("edge redrawn", "bord redessiné")
                else -> tr("points moved", "points modifiés")
            }
            ShapePatch(id, created, "$name · $what (${MapCorrections.balance(add, cut)})", shape.id, fingerprint, add, cut,
                if (usedEdge && !usedPoints) CorrectionTool.EDGE else CorrectionTool.POINTS, enabled = enabled)
        }
    }
}

// ------------------------------------------------------------------------------------------------ drawing

/** Boundary being edited: filled according to its kind, green edging, then the edge being redrawn or the point handles. */
private fun DrawScope.drawDraft(points: List<Point>, edit: CorrectionEditState, target: MapShape?, handles: EditorHandles,
                                path: (List<Point>, Boolean) -> Path, unit: Float, colors: LubaColors) {
    val view = handles.view
    val noGo = edit.creating == Creating.TRACE || target?.kind == ShapeKind.NO_GO
    if (points.size >= 3) drawPath(path(points, true), (if (noGo) colors.NoGoFill else colors.ZoneFillSelected).copy(alpha = 0.85f))
    if (points.size >= 2) drawPath(path(points, points.size >= 3), colors.Green, style = Stroke(2.5f * unit))
    if (edit.tool == EditTool.EDGE && edit.creating == null) drawEdgeLine(points, edit.edgeLine, edit.otherSide, path, view::screen, unit, colors)
    else {
        val vertices = if (edit.creating == Creating.TRACE) points.indices.toList() else handles.vertexHandles(points)
        if (points.size >= 3) handles.insertMarks(points, vertices).forEach { (_, p) ->
            drawCircle(Color.White.copy(alpha = 0.9f), 8 * unit, view.screen(p))
            drawCircle(colors.Green, 8 * unit, view.screen(p), style = Stroke(1.5f * unit))
            val s = view.screen(p)
            drawLine(colors.Green, s - Offset(4 * unit, 0f), s + Offset(4 * unit, 0f), 1.5f * unit)
            drawLine(colors.Green, s - Offset(0f, 4 * unit), s + Offset(0f, 4 * unit), 1.5f * unit)
        }
        vertices.forEach { i ->
            val s = view.screen(points[i])
            val chosen = i == edit.selectedVertex
            drawCircle(Color.White, (if (chosen) 11f else 8f) * unit, s)
            drawCircle(if (chosen) colors.Warning else colors.Green, (if (chosen) 11f else 8f) * unit, s, style = Stroke(2.5f * unit))
        }
    }
}

/** Simple shape being placed, in [tone]: dashed outline, centre and size handles and, unless round, the rotation handle. */
private fun DrawScope.drawPrimitive(p: PrimitiveShape, tone: Color, handles: EditorHandles, path: (List<Point>, Boolean) -> Path, unit: Float) {
    val view = handles.view
    drawPath(path(p.polygon(), true), tone.copy(alpha = 0.18f))
    drawPath(path(p.polygon(), true), tone, style = Stroke(2.5f * unit, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8 * unit, 5 * unit))))
    drawCircle(Color.White, 9 * unit, view.screen(p.center)); drawCircle(tone, 9 * unit, view.screen(p.center), style = Stroke(2.5f * unit))
    val r = view.screen(handles.resizeHandle(p))
    drawRect(Color.White, r - Offset(8 * unit, 8 * unit), Size(16 * unit, 16 * unit))
    drawRect(tone, r - Offset(8 * unit, 8 * unit), Size(16 * unit, 16 * unit), style = Stroke(2.5f * unit))
    if (p.kind != PrimitiveKind.CIRCLE) {
        val top = view.screen(p.toMap(Point(0.0, p.heightM / 2)))
        val rot = view.screen(handles.rotateHandle(p))
        drawLine(tone, top, rot, 1.5f * unit)
        drawCircle(Color.White, 9 * unit, rot); drawCircle(tone, 9 * unit, rot, style = Stroke(2.5f * unit))
        drawArc(tone, -150f, 120f, false, rot - Offset(5 * unit, 5 * unit), Size(10 * unit, 10 * unit), style = Stroke(1.5f * unit))
    }
}

private fun DrawScope.drawCorrectionMarks(raw: RobotMap, corrected: CorrectedMap, selectedId: Long?, path: (List<Point>, Boolean) -> Path, unit: Float,
                                          colors: LubaColors) {
    // Original Mammotion boundary as grey dashes under each corrected shape.
    corrected.edited.keys.forEach { id ->
        raw.shapes.firstOrNull { it.id == id }?.let { original ->
            drawPath(path(original.points, true), colors.TextSecondary, style = Stroke(1.5f * unit,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6 * unit, 4 * unit))))
        }
    }
    selectedId?.let { id -> corrected.map.shapes.firstOrNull { it.id == id } }?.let { shape ->
        drawPath(path(shape.points, true), colors.Green, style = Stroke(3f * unit))
    }
}

private fun DrawScope.drawAreas(added: List<List<Point>>, removed: List<List<Point>>, path: (List<Point>, Boolean) -> Path, unit: Float,
                                colors: LubaColors) {
    fun fill(rings: List<List<Point>>, tone: Color) {
        if (rings.isEmpty()) return
        val p = Path().apply { fillType = PathFillType.EvenOdd; rings.filter { it.size >= 3 }.forEach { addPath(path(it, true)) } }
        drawPath(p, tone.copy(alpha = 0.30f))
        drawPath(p, tone, style = Stroke(1.5f * unit))
    }
    fill(added, colors.Green)
    fill(removed, colors.Danger)
}

private fun DrawScope.drawEdgeLine(ring: List<Point>, line: List<Point>, otherSide: Boolean, path: (List<Point>, Boolean) -> Path,
                                   screen: (Point) -> Offset, unit: Float, colors: LubaColors) {
    if (line.isEmpty()) return
    val snapped = line.toMutableList()
    if (ring.size >= 3) {
        snapped[0] = EdgeRedraw.project(ring, line.first()).point
        if (line.size >= 2) snapped[snapped.lastIndex] = EdgeRedraw.project(ring, line.last()).point
    }
    if (line.size >= 2) EdgeRedraw.replace(ring, line, otherSide)?.let { result ->
        drawPath(path(result, true), colors.Warning, style = Stroke(2f * unit, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6 * unit, 4 * unit))))
    }
    drawPath(path(snapped, false), colors.Ink, style = Stroke(2.5f * unit))
    snapped.forEach { drawCircle(Color.White, 7 * unit, screen(it)); drawCircle(colors.Ink, 7 * unit, screen(it), style = Stroke(2f * unit)) }
}

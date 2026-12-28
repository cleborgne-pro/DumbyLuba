package fr.luba.poc.map

import android.graphics.Picture
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import fr.luba.poc.ble.RobotUi
import fr.luba.poc.camera.ObstaclePhoto
import fr.luba.poc.difficulty.DifficultyUi
import fr.luba.poc.history.CoverageMap
import fr.luba.poc.history.drawRealCoverage
import fr.luba.poc.i18n.tr
import fr.luba.poc.obstacles.LocalObstacle
import fr.luba.poc.simulation.MapBase
import fr.luba.poc.simulation.MissionTrail
import fr.luba.poc.simulation.MowRange
import fr.luba.poc.simulation.SimPhase
import fr.luba.poc.simulation.SimulationUi
import fr.luba.poc.simulation.TrajectoryPlanner
import fr.luba.poc.ui.theme.MammotionColors
import kotlin.math.min

/**
 * Static and dynamic layers of the map ([MapScreen]): lawn, base safety zone, zone being painted, route stripes and
 * center lines, obstacles, heatmap, real coverage, accesses, station, simulation, real trace, resume, move to a point,
 * zone order and names. The camera is applied via `graphicsLayer` on the container box and read cleanly so 5 Hz
 * telemetry emissions, pans, and rotations never redraw [MapStaticLayer]. The animated effects are drawn by [MapFxLayer].
 */
@Composable
internal fun MapRouteCanvas(
    map: RobotMap,
    selected: Set<Long>,
    camera: () -> MapCamera,
    follow: RobotFollow,
    bounds: MapBounds,
    viewportTop: Float,
    viewportBottom: Float,
    state: RobotUi,
    sim: SimulationUi,
    preview: Preview?,
    mapBase: MapBase?,
    cutWidth: Float,
    extraLayers: Set<MapExtraLayer>,
    heatShown: Boolean,
    signalView: SignalReliefView,
    accesses: List<List<Point>>,
    draftAccess: List<Point>,
    showingRobotRoute: Boolean,
    simWheels: WheelTravel,
    resumeSkip: ResumeSkipView?,
    pointMove: PointMoveState,
    pointTarget: PointTarget,
    demo: Boolean,
    recoveryPoints: List<KnownPoint>,
    zoneNameLabels: List<ZoneLabel>,
    routeGeometry: LiveGeometry,
    /** Real coverage of the current or last mowing ([fr.luba.poc.history.realCoverageLayer]), null when hidden. */
    coverageLayer: Pair<CoverageMap, ImageBitmap>?,
    /** Zone being painted during the zone choice ([ZonePaintState]), null otherwise. */
    paint: ZonePaintState? = null,
    /** "Part of the route" of the next mowing ([RangePreview]), null for the whole route. */
    range: MowRange? = null,
    /** Sweep pattern passes skipped or shortened to avoid pivots ([fr.luba.poc.simulation.SweepJoins]). */
    sweepOmitted: List<List<Point>> = emptyList(),
    /** Test hook invoked whenever [MapStaticLayer] executes its draw pass. */
    onStaticDraw: () -> Unit = {},
) {
    val cameraState = rememberUpdatedState(camera)
    val currentCamera = remember { { cameraState.value() } }
    val zoomState = remember { derivedStateOf { cameraState.value().zoom.toFloat().coerceAtLeast(0.01f) } }
    val staticZoom = remember { { zoomState.value } }
    val staticDrawRef = remember { StaticDrawHookRef(onStaticDraw) }
    staticDrawRef.value = onStaticDraw
    val staticDrawHook = remember { { staticDrawRef.value() } }

    val activePreview = sim.engine?.preview ?: preview
    val stationPoint = sim.engine?.base ?: mapBase?.point
    val stationHeading = sim.engine?.dockEntryHeading ?: mapBase?.entryHeadingDegrees
    val approachDistanceM = mapBase?.approachDistanceM ?: 1.5
    val safetyRadius = sim.engine?.routes?.baseSafety?.third
        ?: stationHeading?.let { TrajectoryPlanner.baseSafetyRadius(approachDistanceM) }
    val display = MapDisplaySettings.current

    Box(
        Modifier
            .fillMaxSize()
            .mapAppear(map.shapes)
            .graphicsLayer {
                val c = currentCamera()
                scaleX = c.zoom.toFloat()
                scaleY = c.zoom.toFloat()
                rotationZ = c.rotation.toFloat()
                val shown = follow.view(c)
                translationX = shown.offset.x.toFloat()
                translationY = shown.offset.y.toFloat()
            },
    ) {
        if (display.backdrop == MapBackdrop.GRID) {
            MapGridLayer(camera = currentCamera, follow = follow, bounds = bounds, viewportTop = viewportTop, viewportBottom = viewportBottom)
        }
        MapStaticLayer(
            map = map,
            selected = selected,
            bounds = bounds,
            viewportTop = viewportTop,
            viewportBottom = viewportBottom,
            activePreview = activePreview,
            stationPoint = stationPoint,
            stationHeading = stationHeading,
            approachDistanceM = approachDistanceM,
            safetyRadius = safetyRadius,
            cutWidth = cutWidth,
            obstacles = state.obstacles,
            difficulties = state.difficulties,
            extraLayers = extraLayers,
            obstaclePhotos = state.obstaclePhoto.photos,
            heatShown = heatShown,
            signalView = signalView,
            accesses = accesses,
            draftAccess = draftAccess,
            coverageLayer = coverageLayer,
            paint = paint,
            routeGeometry = routeGeometry,
            zoom = staticZoom,
            onStaticDraw = staticDrawHook,
        )
        MapDynamicLayer(
            map = map,
            selected = selected,
            camera = currentCamera,
            bounds = bounds,
            viewportTop = viewportTop,
            viewportBottom = viewportBottom,
            state = state,
            sim = sim,
            activePreview = activePreview,
            showingRobotRoute = showingRobotRoute,
            simWheels = simWheels,
            resumeSkip = resumeSkip,
            pointMove = pointMove,
            pointTarget = pointTarget,
            demo = demo,
            recoveryPoints = recoveryPoints,
            zoneNameLabels = zoneNameLabels,
            showZoneNames = display.zoneNames,
            cutWidth = cutWidth,
            range = range,
            sweepOmitted = sweepOmitted,
        )
    }
}

private class StaticDrawHookRef(var value: () -> Unit)

private fun routeCanvasProjection(
    bounds: MapBounds,
    size: Size,
    viewportTop: Float,
    viewportBottom: Float,
): MapProjection {
    val availableHeight = (size.height - viewportTop - viewportBottom).coerceAtLeast(120f)
    val scale = min((size.width - 40) / bounds.width, availableHeight / bounds.height)
    val ox = (size.width - bounds.width * scale) / 2
    val oy = viewportBottom + (availableHeight - bounds.height * scale) / 2
    return MapProjection(bounds.minX, bounds.minY, scale, ox, oy, size.height)
}

@Composable
private fun MapGridLayer(
    camera: () -> MapCamera,
    follow: RobotFollow,
    bounds: MapBounds,
    viewportTop: Float,
    viewportBottom: Float,
) {
    val colors = MammotionColors
    Canvas(Modifier.fillMaxSize()) {
        val c = camera()
        val projection = routeCanvasProjection(bounds, size, viewportTop, viewportBottom)
        val screenUnit = 1.dp.toPx() / c.zoom.toFloat().coerceAtLeast(0.01f)
        drawMetricGrid(projection, follow.view(c), screenUnit, colors)
    }
}

@Composable
private fun MapStaticLayer(
    map: RobotMap,
    selected: Set<Long>,
    bounds: MapBounds,
    viewportTop: Float,
    viewportBottom: Float,
    activePreview: Preview?,
    stationPoint: Point?,
    stationHeading: Double?,
    approachDistanceM: Double,
    safetyRadius: Double?,
    cutWidth: Float,
    obstacles: List<LocalObstacle>,
    difficulties: DifficultyUi,
    extraLayers: Set<MapExtraLayer>,
    obstaclePhotos: List<ObstaclePhoto>,
    heatShown: Boolean,
    signalView: SignalReliefView,
    accesses: List<List<Point>>,
    draftAccess: List<Point>,
    coverageLayer: Pair<CoverageMap, ImageBitmap>?,
    paint: ZonePaintState?,
    routeGeometry: LiveGeometry,
    zoom: () -> Float,
    onStaticDraw: () -> Unit,
) {
    val colors = MammotionColors
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer()
            .drawWithCache {
                val w = size.width.toInt()
                val h = size.height.toInt()
                if (w <= 0 || h <= 0) return@drawWithCache onDrawBehind {}
                val zoomValue = zoom()
                onStaticDraw()
                val picture = Picture()
                val recording = picture.beginRecording(w, h)
                CanvasDrawScope().draw(this, layoutDirection, ComposeCanvas(recording), size) {
                    val projection = routeCanvasProjection(bounds, size, viewportTop, viewportBottom)
                    val scale = projection.scale
                    val screenUnit = 1.dp.toPx() / zoomValue
                    fun screen(p: Point): Offset = projection.screen(p)
                    fun screenStroke(width: Float) = Stroke(width = width * screenUnit, cap = StrokeCap.Round, join = StrokeJoin.Round)

                    routeGeometry.begin(projection)
                    val routePath = routeGeometry::path
                    drawLawn(map, { selected.isEmpty() || it.id in selected }, routePath, screenUnit, colors)
                    if (stationPoint != null && safetyRadius != null) {
                        drawBaseSafetyZone(screen(stationPoint), (safetyRadius * scale).toFloat(), screenUnit, colors.BaseSafety)
                    }
                    val cutPx = (cutWidth * scale).toFloat().coerceAtLeast(1f)
                    val bandStroke = Stroke(width = cutPx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    paint?.let { drawZonePaint(it, map, routeGeometry.surface(map, null), routePath, ::screen, scale, screenUnit, colors) }
                    activePreview?.passes?.forEach { drawPath(routePath(it, false), colors.BandPass, style = bandStroke) }
                    activePreview?.borders?.forEach { drawPath(routePath(it, true), colors.BandBorder, style = bandStroke) }

                    val centerStroke = screenStroke(0.75f)
                    activePreview?.runs?.forEach { drawPath(routePath(it, false), colors.LinePass, style = centerStroke) }
                    activePreview?.borders?.forEach { drawPath(routePath(it, true), colors.LineBorder, style = centerStroke) }

                    coverageLayer?.let { (coverage, image) -> drawRealCoverage(coverage, image, ::screen) }
                    drawLocalObstacles(obstacles, ::screen, scale, colors, unit = screenUnit)
                    drawDifficultyLayers(difficulties, extraLayers, obstaclePhotos, ::screen, scale, colors, unit = screenUnit)
                    if (heatShown) {
                        signalView.cells.forEach { cell ->
                            val color = signalView.color(cell)
                            val corner = screen(Point(cell.point.x - 0.5, cell.point.y + 0.5))
                            drawRect(color, corner, Size(scale.toFloat(), scale.toFloat()))
                        }
                    }
                    accesses.forEach { drawTransitPath(routePath(it, false), screenUnit, colors, 1.75f) }
                    if (draftAccess.size >= 2) drawTransitPath(routePath(draftAccess, false), screenUnit, colors, 2.5f)
                    routeGeometry.end()
                    stationPoint?.let { p ->
                        val o = screen(p)
                        drawStation(o, scale, stationHeading, null, colors.Ink, approachDistanceM, (1.5 / zoomValue).toFloat())
                        if (stationNeedsBadge(scale, screenUnit)) drawStationBadge(o, screenUnit, colors.Ink, colors.OnInk)
                    }
                }
                picture.endRecording()
                onDrawBehind {
                    drawIntoCanvas { it.nativeCanvas.drawPicture(picture) }
                }
            },
    )
}

@Composable
private fun MapDynamicLayer(
    map: RobotMap,
    selected: Set<Long>,
    camera: () -> MapCamera,
    bounds: MapBounds,
    viewportTop: Float,
    viewportBottom: Float,
    state: RobotUi,
    sim: SimulationUi,
    activePreview: Preview?,
    showingRobotRoute: Boolean,
    simWheels: WheelTravel,
    resumeSkip: ResumeSkipView?,
    pointMove: PointMoveState,
    pointTarget: PointTarget,
    demo: Boolean,
    recoveryPoints: List<KnownPoint>,
    zoneNameLabels: List<ZoneLabel>,
    showZoneNames: Boolean,
    cutWidth: Float,
    range: MowRange?,
    sweepOmitted: List<List<Point>>,
) {
    val colors = MammotionColors
    Canvas(Modifier.fillMaxSize()) {
        val currentCamera = camera()
        val projection = routeCanvasProjection(bounds, size, viewportTop, viewportBottom)
        val scale = projection.scale
        fun screen(p: Point): Offset = projection.screen(p)
        fun path(points: List<Point>, closed: Boolean): Path {
            val out = Path()
            var start = true
            points.forEach { p ->
                if (MissionTrail.isBreak(p)) { start = true; return@forEach }
                val o = screen(p)
                if (start) out.moveTo(o.x, o.y) else out.lineTo(o.x, o.y)
                start = false
            }
            if (closed) out.close()
            return out
        }

        val screenUnit = 1.dp.toPx() / currentCamera.zoom.toFloat()
        fun screenStroke(width: Float) = Stroke(width = width * screenUnit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val completedColor = colors.Mowed
        val bandStroke = Stroke(width = (cutWidth * scale).toFloat().coerceAtLeast(1f), cap = StrokeCap.Round, join = StrokeJoin.Round)

        sim.state?.takeIf { !showingRobotRoute }?.let { s ->
            sim.engine?.edges?.take(s.edge)?.filter { it.cutting }?.forEach { e ->
                drawPath(path(listOf(e.a, e.b), false), completedColor.copy(alpha = 0.32f), style = bandStroke)
            }
            sim.engine?.edges?.getOrNull(s.edge)?.takeIf { it.cutting && s.offset > 0 }?.let { e ->
                val fraction = s.offset / e.meters
                val end = Point(e.a.x + (e.b.x - e.a.x) * fraction, e.a.y + (e.b.y - e.a.y) * fraction)
                drawPath(path(listOf(e.a, end), false), completedColor.copy(alpha = 0.32f), style = bandStroke)
            }
            drawPath(path(s.trail, false), completedColor.copy(alpha = 0.22f), style = screenStroke(6f))
            drawPath(path(s.trail, false), completedColor, style = screenStroke(1.75f))
            if (s.phase in setOf(SimPhase.LEAVING_DOCK, SimPhase.RETURNING, SimPhase.DEPARTING, SimPhase.ALIGNING)) {
                drawTransitPath(path(s.transit, false), screenUnit, colors)
            }
            drawLuba(screen(s.position), scale, s.heading, simWheels, casterFront = state.robotProfile.casterFront)
        }
        if (showingRobotRoute) {
            drawPath(path(state.robotRoute.planned, false), colors.LinePass.copy(alpha = 0.9f), style = screenStroke(1.25f))
            drawPath(path(state.robotRoute.trail, false), completedColor.copy(alpha = 0.25f), style = screenStroke(7f))
            drawPath(path(state.robotRoute.trail, false), completedColor, style = screenStroke(2f))
        }
        activePreview?.let { route ->
            if (sim.state == null && !showingRobotRoute) {
                sweepOmitted.forEach { piece -> drawLeftOut(path(piece, false), bandStroke, screenUnit, colors) }
            }
            // Part of the route only ([RangePreview]): drawn in the dynamic layer so MapStaticLayer stays cached.
            val part = range?.takeIf { sim.state == null && !showingRobotRoute }?.let { RangePreview.of(route.cuttingPaths, it) }
            if (part != null) {
                (part.before + part.after).forEach { piece -> drawLeftOut(path(piece, false), bandStroke, screenUnit, colors) }
                drawRouteStart(
                    screen(part.start),
                    currentCamera.zoom.toFloat(),
                    currentCamera.rotation.toFloat(),
                    label = tr("Start ${part.startPercent} %", "Départ ${part.startPercent} %"),
                )
                if (part.stopPercent < 100) {
                    drawRouteStart(
                        screen(part.stop),
                        currentCamera.zoom.toFloat(),
                        currentCamera.rotation.toFloat(),
                        label = tr("Stop ${part.stopPercent} %", "Arrêt ${part.stopPercent} %"),
                        purple = colors.Danger,
                    )
                }
            } else {
                route.cuttingPaths.firstOrNull { it.size >= 2 }?.let { first ->
                    drawRouteStart(
                        screen(first.first()),
                        currentCamera.zoom.toFloat(),
                        currentCamera.rotation.toFloat(),
                        toward = routeStartAhead(first)?.let(::screen),
                    )
                }
            }
        }
        resumeSkip?.let { v ->
            fun segments(list: List<Pair<Point, Point>>) = Path().also { out ->
                list.forEach { (a, b) -> val oa = screen(a); val ob = screen(b); out.moveTo(oa.x, oa.y); out.lineTo(ob.x, ob.y) }
            }
            drawPath(segments(v.ahead), colors.LinePass, style = screenStroke(1.25f))
            if (v.skipped.isNotEmpty()) {
                val skipped = segments(v.skipped)
                drawPath(skipped, colors.Warning.copy(alpha = 0.35f), style = bandStroke)
                drawPath(skipped, colors.Warning, style = screenStroke(2f))
            }
            drawCircle(colors.Danger, 5 * screenUnit, screen(v.stop))
            drawCircle(Color.White, 5 * screenUnit, screen(v.stop), style = screenStroke(1.5f))
            drawRouteStart(screen(v.target), currentCamera.zoom.toFloat(), currentCamera.rotation.toFloat(), label = tr("Resume", "Reprise"))
        }
        state.gatewayDrop?.takeIf { !demo }?.let { drop ->
            drawRouteStart(
                screen(Point(drop.x, drop.y)),
                currentCamera.zoom.toFloat(),
                currentCamera.rotation.toFloat(),
                label = tr("Gateway", "Passerelle"),
                purple = colors.Danger,
            )
        }
        if (pointMove.pointMode) {
            val points = if (state.navTest.running) state.navTest.planned else pointTarget.pointPlan?.points.orEmpty()
            if (points.size > 1) drawTransitPath(path(points, false), screenUnit, colors, 3f)
            val exitLine = if (state.navTest.running) state.navTest.plannedExit
                else pointTarget.pointPlan?.departure?.let { listOf(it.from, it.approach) }.orEmpty()
            if (exitLine.size > 1) drawTransitPath(path(exitLine, false), screenUnit, colors, 3f)
            (if (state.navTest.running) state.navTest.plannedOffMap else pointTarget.pointPlan?.offMap.orEmpty())
                .forEach { if (it.size > 1) drawOffMapPath(path(it, false), screenUnit, colors) }
            pointTarget.destination?.let { drawMapTarget(screen(it), screenUnit, colors) }
            val trail = state.navTest.trail.map { Point(it.x, it.y) }
            if (trail.size > 1) drawPath(path(trail, false), colors.RobotMarker, style = screenStroke(2f))
        }
        if (!demo) {
            recoveryPoints.zipWithNext().filter { (a, b) -> b.at - a.at <= 5000 }.forEach { (a, b) ->
                drawPath(path(listOf(Point(a.x, a.y), Point(b.x, b.y)), false), colors.RobotMarker.copy(alpha = 0.6f), style = screenStroke(2f))
            }
        }
        drawZoneOrder(map, selected.toList(), ::screen, screenUnit, currentCamera.rotation.toFloat())
        if (showZoneNames) {
            drawZoneNames(zoneNameLabels, selected.toList(), ::screen, scale, screenUnit, currentCamera.rotation.toFloat(), colors)
        }
    }
}

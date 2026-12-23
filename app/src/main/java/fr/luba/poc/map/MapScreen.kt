package fr.luba.poc.map

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.luba.poc.Clock
import fr.luba.poc.auth.CloudReturnUi
import fr.luba.poc.ble.RobotUi
import fr.luba.poc.camera.LiveCameraButton
import fr.luba.poc.camera.LiveCameraWindow
import fr.luba.poc.history.MowingCalibration
import fr.luba.poc.history.MowingForecaster
import fr.luba.poc.history.realCoverageLayer
import fr.luba.poc.i18n.tr
import fr.luba.poc.planning.*
import fr.luba.poc.protocol.Telemetry
import fr.luba.poc.simulation.*
import fr.luba.poc.ui.RobotModel
import fr.luba.poc.ui.components.*
import fr.luba.poc.ui.theme.Dimens
import fr.luba.poc.ui.theme.MammotionColors
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Full-screen map: touch gestures (zoom, rotation, panning), zone selection and local route preparation, simulation
 * and supervision of the real BLE tracking.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    state: RobotUi,
    simulation: SimulationSession,
    onFetchMap: () -> Unit,
    onOpenRobot: () -> Unit,
    onOpenAccount: () -> Unit,
    openMowing: Boolean = false,
    onMowingOpened: () -> Unit = {},
    /** Dedicated survey route requested from Service → Signal surveys: zone choice in survey mode. */
    openSurvey: Boolean = false,
    onSurveyOpened: () -> Unit = {},
    cloud: Boolean = false,
    apiPosition: Telemetry? = null,
    apiKnown: LastKnownPosition? = null,
    onPreview: (Preview) -> Unit = {},
    onSimulationPreparation: (String, Map<String, Any?>) -> Unit = { _, _ -> },
    onStartRobotRoute: (MowingSimulation, Boolean, Int) -> Boolean = { _, _, _ -> false },
    onBaseAction: (MowingSimulation, Boolean) -> Boolean = { _, _ -> false },
    onResumeRobotRoute: (MowingSimulation, MissionResume?) -> Boolean = { _, _ -> false },
    onBackOffBeforeResume: (MowingSimulation) -> Unit = {},
    onStopBackOff: () -> Unit = {},
    onDiscardMissionCheckpoint: () -> Unit = {},
    onStopMammotionTask: () -> Unit = {},
    /** Native return through the Mammotion account (null if the account does not follow this robot). */
    cloudReturn: CloudReturnUi? = null,
    onCloudReturn: () -> Unit = {},
    onCancelCloudReturn: () -> Unit = {},
    cloudRobotName: String? = null,
    onTrajectorySpeed: (Int) -> Unit = {},
    onStartPointNavigation: (Point) -> Unit = {},
    onStopPointNavigation: () -> Unit = {},
    onDiscardPointResume: () -> Unit = {},
    onUnlockRobot: () -> Unit = {},
    onStop: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    onOpenManual: () -> Unit = {},
    /** Dedicated "record by driving" page (zone, passage or no-go driven with the joysticks). */
    onOpenDrivenRecord: () -> Unit = onOpenManual,
    /** Detail of a history task (replay of the real route) and full history (Service). */
    onOpenTask: (String) -> Unit = {},
    onOpenAllTasks: () -> Unit = {},
    /** Saves the full list of local map corrections; false if refused (route in progress…). */
    onSaveCorrections: (List<MapCorrection>) -> Boolean = { false },
    /** Opened from the first-launch assistant ("Explore without a robot"): the demo map is shown at once. */
    startDemo: Boolean = false,
    /** Headlamp switch of the side bar (true = on), through the robot link. */
    onHeadlamp: (Boolean) -> Unit = {},
    /** Pause of the mowing: robot and blades stopped, link and progress kept; the resume panel continues it. */
    onPause: () -> Unit = {},
) {
    // One parameter object for the body: see [MapScreenArgs] (Dalvik register limit).
    MapScreenContent(state, simulation, MapScreenArgs(
        onFetchMap, onOpenRobot, onOpenAccount, openMowing, onMowingOpened, openSurvey, onSurveyOpened, cloud,
        apiPosition, apiKnown, onPreview, onSimulationPreparation, onStartRobotRoute, onBaseAction, onResumeRobotRoute,
        onBackOffBeforeResume, onStopBackOff, onDiscardMissionCheckpoint, onStopMammotionTask, cloudReturn,
        onCloudReturn, onCancelCloudReturn, cloudRobotName, onTrajectorySpeed, onStartPointNavigation,
        onStopPointNavigation, onDiscardPointResume, onUnlockRobot, onStop, onBack, onOpenManual, onOpenDrivenRecord,
        onOpenTask, onOpenAllTasks, onSaveCorrections, startDemo, onHeadlamp, onPause))
}

/** Map screen body: a single parameter object ([MapScreenArgs]) keeps its Dalvik registers low (see [MapScreenArgs]). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MapScreenContent(state: RobotUi, simulation: SimulationSession, args: MapScreenArgs) {
    // Demo map and map view size; view and zone selection of this map; "Resume further on" ([MapScreenState.kt]).
    val mapView = remember { MapViewState(args.startDemo) }
    val sim by simulation.ui.collectAsStateWithLifecycle()
    val simWheels = remember { WheelOdometer() }.advance(sim.state?.let { DisplayPose(it.position, it.heading) })
    val showingRobotRoute = state.robotRoute.started && !sim.playing
    val map = if (state.robotRoute.running || (state.ready && !mapView.demo)) state.robotMap
        else sim.engine?.map ?: if (mapView.demo) Geometry.demo() else state.robotMap
    LaunchedEffect(state.ready, state.robotMap, mapView.demo) {
        if (state.ready && !mapView.demo && sim.engine?.map?.let { it != state.robotMap } == true) simulation.clear()
    }
    val context = LocalContext.current
    val baseStore = remember(map) { BaseStore(context, map) }
    var mapBase by remember(map, mapView.demo) {
        mutableStateOf(
            run {
                val saved = baseStore.read()
                if (mapView.demo) saved ?: MapBase(Point(1.0, 1.0), "Démonstration")
                else baseStore.resolve(map, saved)
            },
        )
    }
    var accesses by remember(map) { mutableStateOf(baseStore.accesses()) }
    val mowingTaskStore = remember { MowingTaskStore(context) }
    val form = rememberMowingTaskForm(remember { mowingTaskStore.read() })
    val sheets = rememberMapSheets()
    val pointMove = remember { PointMoveState() }
    val pointTarget = remember(map) { PointTarget() }
    val prep = remember { RoutePreparationState() }
    val actions = remember { MapActionState() }
    val layers = remember {
        MapLayersState(
            MapLayerSettings.read(context),
            ReliefSettings.mount(context),
            ReliefSettings.calibration(context),
            sim.engine != null && !state.robotRoute.started,
        )
    }
    val known = state.lastKnown
    var positionClock by remember { mutableLongStateOf(Clock.now()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); positionClock = Clock.now() } }
    // Last BLE position seen: a gateway reconnection does not send the robot back to an old FIX (the base).
    var lastBle by remember(state.selected?.address) { mutableStateOf<DisplayedRobot?>(null) }
    val marker = RobotPositionDisplay.resolve(
        if (args.cloud) Telemetry.EMPTY else state.telemetry,
        known,
        args.apiPosition,
        args.apiKnown,
        positionClock,
        recentBle = lastBle.takeIf { !args.cloud },
    )
    if (!args.cloud && marker?.source == "BLE" && marker != lastBle) SideEffect { lastBle = marker }
    val recoveryPoints = if (!mapView.demo && sim.engine == null) known?.points.orEmpty() else emptyList()
    val pointIdle = state.ready && !mapView.demo && !args.cloud && !state.robotRoute.running &&
        !state.manualActive && !state.campaign.running && !state.bladeTestActive && !state.bladeHeightPending &&
        !state.teach.running && !state.mapLoading && sim.engine == null
    DisposableEffect(pointMove.pointMode) {
        onDispose { if (pointMove.pointMode) args.onStopPointNavigation() }
    }
    PointPlanEffect(pointTarget, pointMove, state, map, mapBase, accesses)
    val frame = remember(map.originalShapes) { MapFrameState() }
    val paint = rememberZonePaint(map, frame, marker?.point ?: mapBase?.point)
    val previewState = remember(map.shapes, frame.selected) { mutableStateOf<Preview?>(null) }
    val zoneStarts = remember { ZoneStartsState(ZoneStartStore(context)) }
    val start = remember(map.shapes, frame.selected) { PreviewStartState() }
    val minimumCoverage = if (mapView.demo) 0.65f else if (paint.painting) PaintedZone.MIN_COVERAGE.toFloat() else 0.95f
    val passHeights = CutPasses.heights(form.mowingHeight.roundToInt(), form.firstPassHeight.roundToInt(), form.heightPasses, state.cutHeights)
    val cuttingHeight = passHeights.last()
    val signalHistoryStore = remember { SignalSurveyStore(context.filesDir) }
    LaunchedEffect(simulation) { simulation.storeSurveys(signalHistoryStore) }
    val signals = rememberMapSignals(map, state, sim, layers, mapView.demo)
    SaveMapLayers(context, layers.choice())
    LaunchedEffect(form.mode) { if (!form.mode.isSurvey) form.mowingMode = form.mode }
    SaveMowingTask(mowingTaskStore, form.settings())
    val follow = rememberRobotFollow()
    val cloudStation = !state.ready && !mapView.demo && args.cloudReturn != null
    fun selectTask(survey: Boolean) {
        sheets.surveyTask = survey
        if (survey && !form.mode.isSurvey) form.mode = CoverageMode.TOUR
        if (!survey && form.mode.isSurvey) form.mode = form.mowingMode
        sheets.selectingZones = true
    }
    LaunchedEffect(args.openMowing) { if (args.openMowing) { selectTask(false); args.onMowingOpened() } }
    LaunchedEffect(args.openSurvey) {
        if (args.openSurvey) {
            if (!state.robotRoute.running && sim.engine == null) selectTask(true)
            args.onSurveyOpened()
        }
    }
    val localObstacles = state.planningObstacles
    val transitAvoid = state.difficulties.transitAvoidance
    val planningMap = paint.planningMap(map)
    val currentPlanningMap by rememberUpdatedState(planningMap)
    val currentPlanningSelection by rememberUpdatedState(frame.selected.toList())
    val currentPlanningObstacles by rememberUpdatedState(localObstacles)
    val outerOffset by OuterOffsetSetting.flow.collectAsStateWithLifecycle()
    val surveyOffset by SurveyOffsetSetting.flow.collectAsStateWithLifecycle()
    val planningInputs = listOf(
        planningMap, localObstacles, frame.selected.toList(), form.mode, form.spacing, form.margin,
        form.cutWidth, minimumCoverage, form.mowingSpeed, form.borders, form.borderPasses, form.noGoPasses,
        form.bordersFirst, form.nearbyNoGo, form.turnStyle, form.signalGridSpacing, mapBase, accesses,
        outerOffset, surveyOffset, passHeights.takeIf { !form.mode.isSurvey }, form.orientation, form.manualAngle,
        form.spiralDirection.takeIf { form.mode == CoverageMode.SPIRAL },
        form.zamboniBlocks.takeIf { form.mode == CoverageMode.ZAMBONI },
        state.zoneOrientations.takeIf { form.orientation == OrientationMode.EACH_SESSION && form.mode.usesOrientation },
    )
    val currentPlanningInputs by rememberUpdatedState(planningInputs)
    LaunchedEffect(planningInputs) { previewState.value = null; prep.planningReport = null; prep.estimate = null }
    val ctx = MapPlanningContext(
        state, simulation, sim, args, map, planningMap, mapBase, accesses, mapView, form, sheets, actions, prep,
        frame, start, zoneStarts, localObstacles, transitAvoid, marker, passHeights, cuttingHeight,
        minimumCoverage, planningInputs, previewState, showingRobotRoute = showingRobotRoute,
    )
    val route = rememberMapRouteController(
        ctx,
        { currentPlanningInputs },
        { currentPlanningMap },
        { currentPlanningObstacles },
        { currentPlanningSelection },
    )
    AutoRouteComputation(
        prep,
        sheets.mowingDialog && !state.robotRoute.running && map.complete && frame.selected.isNotEmpty(),
        planningInputs,
        route.onCompute,
    )
    MapViewport(
        ctx, route, follow, layers, signals, marker, recoveryPoints, paint, simWheels, pointIdle, pointMove, pointTarget,
        cloudStation, selectTask = { selectTask(false) },
        onSaveAccess = { draft -> accesses = accesses + listOf(draft); baseStore.saveAccesses(accesses) },
    )
    MapAllSheets(
        ctx, route, layers, signals, signalHistoryStore, marker, pointIdle, cloudStation,
        onToggleDemo = { mapView.demo = !mapView.demo; previewState.value = null },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MapViewport(
    ctx: MapPlanningContext,
    route: MapRouteController,
    follow: RobotFollow,
    layers: MapLayersState,
    signals: MapSignals,
    marker: DisplayedRobot?,
    recoveryPoints: List<KnownPoint>,
    paint: ZonePaintState,
    simWheels: WheelTravel,
    pointIdle: Boolean,
    pointMove: PointMoveState,
    pointTarget: PointTarget,
    cloudStation: Boolean,
    selectTask: () -> Unit,
    onSaveAccess: (List<Point>) -> Unit,
) {
    val colors = MammotionColors
    val state = ctx.state
    val sim = ctx.sim
    val map = ctx.map
    val mapView = ctx.mapView
    val sheets = ctx.sheets
    val actions = ctx.actions
    val frame = ctx.frame
    val density = LocalDensity.current
    val viewportTop = with(density) { 80.dp.toPx() }
    val viewportBottom = with(density) {
        (if (actions.placingAccess || pointMove.pointMode) 280.dp else if (sim.engine != null) 220.dp else 150.dp).toPx()
    }
    val framingPoints = listOfNotNull(sim.engine?.base ?: ctx.mapBase?.point, marker?.point.takeIf { !mapView.demo }) +
        ctx.accesses.flatten() + actions.draftAccess
    val currentViewportMap = if (framingPoints.isNotEmpty()) map.copy(shapes = map.shapes + MapShape(-1, 2, framingPoints)) else map
    val viewportMap = if (recoveryPoints.isNotEmpty()) {
        currentViewportMap.copy(shapes = currentViewportMap.shapes + MapShape(-2, 2, recoveryPoints.map { Point(it.x, it.y) }))
    } else {
        currentViewportMap
    }
    val gestureViewport by rememberUpdatedState(viewportMap)
    val zoneSelectionAllowed = !actions.placingAccess
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { mapView.mapSize = it }
                .clipToBounds()
                .background(colors.MapBackground)
                .mapDotGrid(colors.TextTertiary.copy(alpha = 0.16f))
                .pointerInput(
                    map, actions.placingAccess, pointMove.pointMode, sheets.selectingZones,
                    state.navTest.running, pointIdle, sim.engine, viewportTop, viewportBottom,
                ) {
                    val tapPaint: () -> MapPaintInput? = {
                        paint.input(map).takeIf {
                            sheets.selectingZones && !pointMove.pointMode && !actions.placingAccess && sim.engine == null
                        }
                    }
                    mapViewGestures(
                        frame, follow, { gestureViewport }, viewportTop, viewportBottom,
                        tapEnabled = { !ctx.prep.computing && sim.engine == null }, painter = tapPaint,
                    ) { p, scale ->
                        if (route.resumeSkipTap(p)) Unit
                        else if (pointMove.pointMode) {
                            if (pointIdle && !state.navTest.running) {
                                pointTarget.destination = p
                                pointMove.pointConfirmed = false
                                pointMove.pointAttempted = false
                            }
                        } else if (actions.placingAccess) {
                            actions.draftAccess = actions.draftAccess + p
                        } else if (zoneSelectionAllowed && sheets.selectingZones && !paint.active) {
                            map.shapes.firstOrNull { it.kind == ShapeKind.ZONE && Geometry.inside(p, it.points) }?.id?.let { id ->
                                frame.selected = if (id in frame.selected) frame.selected - id else frame.selected + id
                            }
                        } else if (!sheets.selectingZones) {
                            MapExtraLayers.tap(p, scale * frame.camera.zoom)
                        }
                    }
                },
        ) {
            IsolatedBox {
                MapViewportLayers(
                    ctx, route, follow, layers, signals, marker, recoveryPoints, paint, simWheels, pointIdle,
                    pointMove, pointTarget, viewportMap, viewportTop, viewportBottom, cloudStation, selectTask, onSaveAccess,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoxScope.MapViewportLayers(
    ctx: MapPlanningContext,
    route: MapRouteController,
    follow: RobotFollow,
    layers: MapLayersState,
    signals: MapSignals,
    marker: DisplayedRobot?,
    recoveryPoints: List<KnownPoint>,
    paint: ZonePaintState,
    simWheels: WheelTravel,
    pointIdle: Boolean,
    pointMove: PointMoveState,
    pointTarget: PointTarget,
    viewportMap: RobotMap,
    viewportTop: Float,
    viewportBottom: Float,
    cloudStation: Boolean,
    selectTask: () -> Unit,
    onSaveAccess: (List<Point>) -> Unit,
) {
    val state = ctx.state
    val sim = ctx.sim
    val map = ctx.map
    val mapView = ctx.mapView
    val sheets = ctx.sheets
    val actions = ctx.actions
    val frame = ctx.frame
    val args = ctx.args
    val scope = rememberCoroutineScope()
    val preview = ctx.previewState.value
    val extraLayers by MapExtraLayers.flow.collectAsStateWithLifecycle()
    val coverageLayer = realCoverageLayer(map, MapExtraLayer.COVERAGE in extraLayers)
    val bounds = remember(viewportMap) { MapBounds.of(viewportMap.shapes.flatMap { it.points }) }
    val routeGeometry = remember { LiveGeometry() }
    val zoneNameLabels = remember(map) { zoneLabels(map) }
    MapRouteCanvas(
        map, frame.selected, { frame.camera }, follow, bounds, viewportTop, viewportBottom, state, sim, preview,
        ctx.mapBase, ctx.form.cutWidth, extraLayers, layers.showSignalHeat && signals.surveyMatches,
        signals.signalView, ctx.accesses, actions.draftAccess, ctx.showingRobotRoute, simWheels, route.resumeSkip,
        pointMove, pointTarget, mapView.demo, recoveryPoints, zoneNameLabels, routeGeometry,
        coverageLayer, paint.takeIf { sheets.selectingZones && it.active },
    )
    val fxRoute = (sim.engine?.preview ?: preview)?.takeIf { sim.state == null && !ctx.showingRobotRoute }?.cuttingPaths.orEmpty()
    val fxRobot = marker?.takeIf { !mapView.demo }?.let { m ->
        DisplayPose.published(m.point, m.heading).let { it.copy(heading = it.heading ?: 0.0) }
    }
    MapFxLayer(
        { frame.camera },
        { mapScreenProjection(bounds, it, viewportTop, viewportBottom) },
        Modifier.fillMaxSize().mapAppear(map.shapes),
        robot = fxRobot,
        robotFresh = marker?.fresh == true,
        route = fxRoute.takeIf { MapDisplaySettings.current.routeAnimation }.orEmpty(),
        routeStart = fxRoute.firstOrNull { it.size >= 2 }?.first(),
        map = map,
        selected = frame.selected,
        followOffset = { follow.offset?.takeIf { follow.enabled } },
    )
    RobotFollowDriver(follow, frame.camera, fxRobot, mapView.mapSize, viewportTop, viewportBottom) {
        mapScreenProjection(bounds, it, viewportTop, viewportBottom)
    }
    if (!mapView.demo) LiveCameraWindow(Modifier.padding(end = Dimens.Md + 44.dp + Dimens.Sm, top = 72.dp))
    LiveCameraButton(Modifier.align(Alignment.TopEnd).padding(end = Dimens.Md, top = 72.dp), enabled = !mapView.demo)
    if (MapDisplaySettings.current.scaleBar && mapView.mapSize.width > 0) {
        MapScaleBar(
            mapScreenProjection(
                bounds,
                Size(mapView.mapSize.width.toFloat(), mapView.mapSize.height.toFloat()),
                viewportTop,
                viewportBottom,
            ).scale * frame.camera.zoom,
            Modifier.align(Alignment.TopStart).padding(start = Dimens.Md, top = 72.dp),
        )
    }
    MapHeader(
        state, state.telemetry, mapView.demo, args.cloud, args.apiPosition, args.apiKnown,
        state.lastKnown, ctx.form, sheets, args.onBack, Modifier.align(Alignment.TopCenter),
    )
    MapOverlayLayout(
        sideTop = 72.dp + 44.dp + Dimens.Md, sideEnd = Dimens.Md, horizontal = Dimens.Md,
        bottom = Dimens.Sm, gap = Dimens.Sm, modifier = Modifier.fillMaxSize(),
        side = {
            MapSideBar(
                { frame.camera }, { frame.camera = it }, follow, scope, sheets, layers, actions,
                pointMove, pointTarget,
                stationEnabled = !mapView.demo && (cloudStation || (ctx.mapBase != null && !args.cloud)),
                followEnabled = !mapView.demo && marker != null,
                moveEnabled = pointIdle && !state.navTest.running && map.complete,
                layersEnabled = !mapView.demo || signals.simulatedSurvey,
                layersShown = signals.displayedSignalSamples.isNotEmpty(),
                headlampOn = state.camera.headlampOn,
                headlampEnabled = headlampEnabled(state, mapView.demo),
                onHeadlamp = args.onHeadlamp,
            )
        },
        panels = {
            MapOverlayPanels(
                ctx, route, layers, signals, paint, pointIdle, pointMove, pointTarget,
                selectTask, onSaveAccess,
            )
        },
    )
}

@Composable
private fun MapOverlayPanels(
    ctx: MapPlanningContext,
    route: MapRouteController,
    layers: MapLayersState,
    signals: MapSignals,
    paint: ZonePaintState,
    pointIdle: Boolean,
    pointMove: PointMoveState,
    pointTarget: PointTarget,
    selectTask: () -> Unit,
    onSaveAccess: (List<Point>) -> Unit,
) {
    val state = ctx.state
    val sim = ctx.sim
    val map = ctx.map
    val sheets = ctx.sheets
    val actions = ctx.actions
    val frame = ctx.frame
    val prep = ctx.prep
    val args = ctx.args
    val protection = RobotProtection(state, ctx.mapView.demo, args.cloud)
    val robotBlocked = protection.robotBlocked
    RobotProtectionPanel(
        protection,
        state,
        blockedCheckpoint = state.missionCheckpoint?.takeIf {
            !state.robotRoute.running && sim.engine == null && !pointMove.pointMode && !actions.placingAccess
        },
        pointMode = pointMove.pointMode,
        onDiscard = { sheets.discardConfirm = true },
        onUnlockRobot = args.onUnlockRobot,
    )
    if (pointMove.pointMode) {
        PointMovePanel(
            state, pointTarget.destination, pointTarget.pointPlan, pointMove.pointComputing, pointTarget.pointError,
            pointMove.pointAttempted, pointMove.pointConfirmed, { pointMove.pointConfirmed = it }, pointIdle,
            args.onTrajectorySpeed, args.onStopPointNavigation,
            onStart = { pointMove.pointAttempted = true; pointTarget.destination?.let(args.onStartPointNavigation) },
            onClose = { args.onStopPointNavigation(); pointMove.pointMode = false; pointTarget.destination = null },
        )
    }
    ManualAccessPanel(actions, onSaveAccess)
    val checkpoint = state.missionCheckpoint
    val interruptedShown = checkpoint != null && !robotBlocked && !state.robotRoute.running &&
        !ctx.mapView.demo && !args.cloud && !pointMove.pointMode && !actions.placingAccess && sim.engine == null
    val problemShown = interruptedShown || (robotBlocked && !protection.noteOnly)
    if (checkpoint != null && interruptedShown) {
        InterruptedMowingPanel(
            checkpoint, map, state, actions.resumeBusy, actions.resumeError,
            resumeEnabled = state.ready && ctx.mapBase != null && map.complete && !actions.resumeBusy &&
                !prep.computing && !prep.simBuilding && !state.campaign.running && !state.navTest.running &&
                !state.bladeTestActive && !state.teach.running && !state.mapLoading && !state.manualActive &&
                !state.silenceTest.running && !state.backOffPending && !state.unlockPending,
            skip = if (route.skipState.skipMode) route.resumeSkip else null,
            skipOpen = route.skipState.skipMode,
            skipMeters = route.skipState.skipMeters,
            onSkipMeters = { route.skipState.skipMeters = it },
            onOpenSkip = route.onOpenSkip,
            onCloseSkip = { route.skipState.skipMode = false; route.skipState.skipMeters = 0f },
            onBackOff = route.onBackOff,
            onStopBackOff = args.onStopBackOff,
            onDiscard = { sheets.discardConfirm = true },
            onResume = route.onResume,
        )
    } else if (!state.robotRoute.running && !state.navTest.running && !ctx.mapView.demo &&
        !args.cloud && !pointMove.pointMode && !actions.placingAccess && sim.engine == null
    ) {
        state.pointResume?.takeIf { it.robotId == state.selected?.address }?.let { resume ->
            InterruptedPointPanel(
                resume, state, enabled = pointIdle && !state.navTest.running && map.complete,
                onResume = {
                    pointMove.pointMode = true
                    pointTarget.destination = resume.target
                    pointMove.pointConfirmed = false
                    pointMove.pointAttempted = false
                },
                onDiscard = args.onDiscardPointResume,
            )
        }
    }
    val heat = signals.surveyMatches && signals.displayedSignalSamples.isNotEmpty()
    val layerBar = layers.layersOpen && (heat || (
        !ctx.mapView.demo && sim.engine == null && !pointMove.pointMode && !actions.placingAccess && !sheets.selectingZones
        ))
    if (layerBar && !problemShown) {
        MapLayerBar(
            if (heat) availableLayers(signals.displayedSignalSamples, signals.signalView.relief != null, layers.surveySignal) else emptyList(),
            layers.surveySignal,
            visible = layers.showSignalHeat,
            simulated = signals.simulatedSurvey,
            onSelect = { layers.surveySignal = it; layers.showSignalHeat = true },
            onToggleVisible = { layers.showSignalHeat = !layers.showSignalHeat },
            onSettings = { if (heat) sheets.signalPanel = true else { ctx.simulation.pause(); sheets.signalHistoryOpen = true } },
            source = signals.pinnedSurvey?.takeIf { !signals.simulatedSurvey && it === signals.overlaySurvey }?.let { surveyShortLabel(it) },
            onClearSource = { SignalOverlay.clear() },
        )
    }
    if (state.robotRoute.showSupervision && (state.robotRoute.running || !problemShown)) {
        MowingLiveBar(state, args.onStop, args.onPause) { sheets.signalPanel = true }
    } else if (sim.engine != null && !ctx.mapView.demo && !args.cloud && !heat) {
        SimulatedRouteBar(sheets)
    }
    sim.state?.takeIf { !ctx.showingRobotRoute }?.let { s ->
        val total = sim.engine?.total ?: return@let
        SimulationBar(s, total, sim, ctx.simulation, sheets, state.robotRoute.running)
    }
    RouteComputationPanels(prep, sheets)
    if (sheets.selectingZones && !pointMove.pointMode && !actions.placingAccess && sim.engine == null) {
        ZoneChoicePanel(sheets, ctx.form, prep, map, frame.selected, paint) { frame.selected = it }
    }
    val showActions = !pointMove.pointMode && !actions.placingAccess && !sheets.selectingZones && sim.engine == null && !state.robotRoute.running
    if (showActions) {
        MapActions(
            state, ctx.mapView.demo, args.cloud, map, ctx.previewState.value != null, sheets, ctx.form,
            onChooseZones = selectTask,
            onFetchMap = { ctx.mapView.demo = false; args.onFetchMap() },
            onOpenAccount = args.onOpenAccount,
            onOpenManual = args.onOpenManual,
        )
    }
}

@Composable
private fun MapAllSheets(
    ctx: MapPlanningContext,
    route: MapRouteController,
    layers: MapLayersState,
    signals: MapSignals,
    signalHistoryStore: SignalSurveyStore,
    marker: DisplayedRobot?,
    pointIdle: Boolean,
    cloudStation: Boolean,
    onToggleDemo: () -> Unit,
) {
    val state = ctx.state
    val sim = ctx.sim
    val map = ctx.map
    val sheets = ctx.sheets
    val args = ctx.args
    val preview = ctx.previewState.value
    val demo = ctx.mapView.demo
    MapSignalsSheet(
        sheets, layers, state, sim, ctx.simulation, signals.signalView, signals.displayedSignalSamples,
        signals.simulatedSurvey, signals.surveyMatches, demo, args.cloud, ctx.cuttingHeight,
        args.onStartRobotRoute, args.onTrajectorySpeed, args.onStop,
    )
    val mapSource = when {
        sim.engine != null -> MapSource.SIMULATION
        demo -> MapSource.DEMO
        args.cloud -> MapSource.ACCOUNT
        else -> MapSource.ROBOT
    }
    MapInfoSheets(
        sheets, state, if (args.cloud) args.apiPosition ?: Telemetry.EMPTY else state.telemetry, mapSource, ctx.showingRobotRoute,
        marker.takeIf { !demo }, state.lastKnown.takeIf { !demo && sim.engine == null }, args.onOpenTask, args.onOpenAllTasks, args.onOpenRobot,
    )
    MapTerrainDialogs(
        sheets, layers, signals.relief, signals.simulatedSurvey, signalHistoryStore, map,
        if (signals.simulatedSurvey) sim.engine?.map ?: map else map,
        signals.signalView, signals.displayedSignalSamples, state.signalSurvey.sessionId,
    )
    MapSettingsDialogs(
        sheets, layers, state, map, mapSource, signals.signalView, signals.displayedSignalSamples,
        signals.surveyMatches, signals.simulatedSurvey, simulating = sim.engine != null, demo = demo,
        cloud = args.cloud, prep = ctx.prep, onToggleDemo = onToggleDemo,
        onFetchMap = { ctx.mapView.demo = false; args.onFetchMap() }, onOpenAccount = args.onOpenAccount,
        onOpenDrivenRecord = args.onOpenDrivenRecord, onSaveCorrections = args.onSaveCorrections,
    )
    MapSimulationDialog(
        sheets, ctx.form, sim, ctx.simulation, preview.takeIf { route.preparedSimulation != null }, ctx.mapBase,
        ctx.planningMap, ctx.frame.selected, { ctx.frame.selected = it }, demo, !ctx.actions.placingAccess,
        ctx.prep, state.robotRoute.running, route.onSimulate,
    )
    MowingTaskPages(
        sheets, ctx.form, ctx.prep, state, map, ctx.planningMap, preview, ctx.frame.selected, ctx.localObstacles,
        demo, args.cloud, ctx.passHeights, ctx.cuttingHeight, ctx.start, ctx.zoneStarts,
        prepared = route.preparedSimulation != null && ctx.mapBase != null, simulateEnabled = route.simulateEnabled,
        onCompute = route.onCompute, onSimulate = route.onSimulate, onStartRobot = route.onStartRobot,
        onStop = args.onStop, onTrajectorySpeed = args.onTrajectorySpeed,
    )
    MapStationDialogs(
        sheets, ctx.actions, ctx.prep, state, cloudStation, args.cloudReturn, args.cloudRobotName, args.onCloudReturn,
        args.onCancelCloudReturn, stationEnabled = pointIdle && !state.navTest.running && ctx.mapBase != null,
        onBaseAction = route.onBaseAction, onStopMammotionTask = args.onStopMammotionTask,
        onDiscardMissionCheckpoint = args.onDiscardMissionCheckpoint,
    )
}

/** Mowing task settings written whenever one of them changes (kept from one task to the next, [MowingTaskStore]). */
@Composable
private fun SaveMowingTask(store: MowingTaskStore, settings: MowingTaskSettings) {
    LaunchedEffect(settings) { store.write(settings) }
}

/** Layer choice written whenever it changes (kept until the next change, [MapLayerSettings]). */
@Composable
private fun SaveMapLayers(context: Context, choice: MapLayerChoice) {
    LaunchedEffect(choice) { MapLayerSettings.save(context, choice) }
}

/** Recharges of the task: current or done over the total planned at start ("1 / ≈ 2"), or just the number done. */
internal fun rechargeLine(state: RobotUi): String {
    val record = state.mowingRecord
    val done = record?.recharges ?: state.robotRoute.rechargeCycles
    return record?.let { "$done / ≈ ${maxOf(done, it.forecast.recharges)}" } ?: "$done"
}

/** Line "1. Aire de jeux → 2. Piscine": actual mowing order; a no-break space keeps each number with its zone. */
internal fun selectedZoneLine(map: RobotMap, order: List<Long>): String =
    order.mapIndexedNotNull { index, id -> map.shapes.firstOrNull { it.id == id }?.let { "${index + 1}.\u00A0${MapCorrections.zoneTitle(it, "Zone ${it.id}")}" } }
        .joinToString(" → ").ifBlank { tr("none", "aucune") }

/** Calibration taken from the robot's real mowing history (none in demo). */
internal fun estimateCalibration(state: RobotUi, demo: Boolean): MowingCalibration? =
    if (demo) null else MowingCalibration.from(state.mowingHistory, state.selected?.address)

/** Real mowing estimate: battery of the connected robot (setting otherwise), parameters adjusted by the history. */
internal fun realEstimate(state: RobotUi, demo: Boolean, meters: Double, speed: Float, autonomy: Float, charge: Float,
                         battery: Float, low: Float, high: Float): MowingEstimate =
    MowingForecaster.estimate(meters, speed.toDouble(), autonomy.toDouble(), charge.toDouble(),
        state.telemetry.battery?.takeIf { state.ready && !demo }?.toDouble() ?: battery.toDouble(), low.toDouble(), high.toDouble(),
        estimateCalibration(state, demo))

/**
 * Map content compiled in its own class (non-inline composable lambda).
 * MapScreen exceeded 256 Dalvik registers: D8 reused the Composer register there as an integer and ART rejected the
 * whole class (VerifyError when opening the map). Inline blocks (Box, Row, Column) copied all their content into the
 * method; this boundary keeps MapScreenContent far from the limit (136 registers on 2026-10-21, threshold 224 of
 * checkFoldDexRegisters). New states go into the holders of MapScreenState.kt, new panels and sheets into named
 * composables taking them. Build check: tools/check-dex-registers.py.
 */
@Composable
private fun BoxScope.IsolatedBox(content: @Composable BoxScope.() -> Unit) = content()

/**
 * Headlamp button of the side bar: always enabled for a model with a headlamp ([RobotModel.headlamp], or the robot
 * already answered a headlamp read), even before the link is up or on the account map (a tap without the robot link
 * says so); other models only once the robot link is ready. Off on the demo map.
 */
internal fun headlampEnabled(state: RobotUi, demo: Boolean): Boolean = !demo &&
    (RobotModel.detect(state.selected?.name).headlamp || state.camera.headlampOn != null || state.ready)

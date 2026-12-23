package fr.luba.poc.map

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import fr.luba.poc.ble.RobotUi
import fr.luba.poc.history.MowingForecaster
import fr.luba.poc.i18n.tr
import fr.luba.poc.obstacles.LocalObstacle
import fr.luba.poc.planning.BoundaryMeaning
import fr.luba.poc.planning.DockClearance
import fr.luba.poc.planning.PlanningConfig
import fr.luba.poc.planning.PlanningNavigation
import fr.luba.poc.planning.PlanningRequest
import fr.luba.poc.planning.RoutePlanning
import fr.luba.poc.planning.StartRequest
import fr.luba.poc.planning.ZoneOrientation
import fr.luba.poc.planning.ZoneStart
import fr.luba.poc.simulation.AdaptiveSpeed
import fr.luba.poc.simulation.MapBase
import fr.luba.poc.simulation.MissionCheckpoint
import fr.luba.poc.simulation.MissionProgress
import fr.luba.poc.simulation.MowingSimulation
import fr.luba.poc.simulation.SimConfig
import fr.luba.poc.simulation.SimulationSession
import fr.luba.poc.simulation.SimulationUi
import fr.luba.poc.simulation.TrajectoryPlanner
import fr.luba.poc.ui.components.latestAction
import fr.luba.poc.ui.components.latestAction1
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.GeometryFactory

/** Immutable per-composition snapshot of route planning, simulation and station inputs for [rememberMapRouteController]. */
internal class MapPlanningContext(
    val state: RobotUi,
    val simulation: SimulationSession,
    val sim: SimulationUi,
    val args: MapScreenArgs,
    val map: RobotMap,
    val planningMap: RobotMap,
    val mapBase: MapBase?,
    val accesses: List<List<Point>>,
    val mapView: MapViewState,
    val form: MowingTaskForm,
    val sheets: MapSheets,
    val actions: MapActionState,
    val prep: RoutePreparationState,
    val frame: MapFrameState,
    val start: PreviewStartState,
    val zoneStarts: ZoneStartsState,
    val localObstacles: List<LocalObstacle>,
    val transitAvoid: List<List<Point>>,
    val marker: DisplayedRobot?,
    val passHeights: List<Int>,
    val cuttingHeight: Int,
    val minimumCoverage: Float,
    val planningInputs: List<Any?>,
    val previewState: MutableState<Preview?>,
    val showingRobotRoute: Boolean,
)

/** Actions and derived route/resume state owned by [MapScreenContent] and exposed to viewport/panels/sheets. */
@Stable
internal class MapRouteController(
    val preparedSimulation: MowingSimulation?,
    val simulateEnabled: Boolean,
    val skipState: ResumeSkipState,
    val resumeSkip: ResumeSkipView?,
    val resumeSkipTap: (Point) -> Boolean,
    val onBaseAction: (Boolean) -> Unit,
    val onSimulate: () -> Unit,
    val onCompute: () -> Unit,
    val onStartRobot: () -> Unit,
    val onResume: () -> Unit,
    val onBackOff: () -> Unit,
    val onOpenSkip: () -> Unit,
)

internal fun mapSimulationConfig(form: MowingTaskForm, base: MapBase): SimConfig = SimConfig(
    form.initialProgress.toDouble(),
    form.initialBattery.toDouble(),
    form.autonomy.toDouble(),
    speedMps = form.mowingSpeed.toDouble(),
    chargeMinutes = form.chargeTime.toDouble(),
    instantCharging = true,
    returnPercent = form.chargeLow.toDouble(),
    resumePercent = form.chargeHigh.toDouble(),
    returnReservePercent = form.returnReserve.toDouble(),
    baseEntryHeadingDegrees = base.entryHeadingDegrees,
    baseApproachMeters = base.approachDistanceM,
)

internal fun buildMissionRoutes(ctx: MapPlanningContext, base: MapBase): TrajectoryPlanner = RoutePlanning.mission(
    ctx.map,
    ctx.localObstacles,
    ctx.accesses,
    base,
    recordedBoundary = !ctx.mapView.demo,
    avoidAreas = ctx.transitAvoid,
)

private fun buildMowingSimulation(
    ctx: MapPlanningContext,
    plan: Preview,
    base: MapBase,
    progress: (String) -> Unit = {},
): MowingSimulation = MowingSimulation(
    buildMissionRoutes(ctx, base),
    base.point,
    plan,
    ctx.map,
    mapSimulationConfig(ctx.form, base),
    PaintedZone.bladeZones(ctx.planningMap, plan.zoneIds),
    onPreparationProgress = progress,
)

@Composable
internal fun rememberMapRouteController(
    ctx: MapPlanningContext,
    currentInputsProvider: () -> List<Any?>,
    currentMapProvider: () -> RobotMap,
    currentObstaclesProvider: () -> List<LocalObstacle>,
    currentSelectionProvider: () -> List<Long>,
): MapRouteController {
    val scope = rememberCoroutineScope()
    val preview = ctx.previewState.value
    var preparedSimulation by remember(
        preview,
        ctx.planningMap,
        ctx.mapBase,
        ctx.accesses,
        ctx.localObstacles,
        ctx.transitAvoid,
        ctx.mapView.demo,
    ) { mutableStateOf<MowingSimulation?>(null) }

    val simulateEnabled = preparedSimulation != null && ctx.mapBase != null &&
        (ctx.mapView.demo || ctx.mapBase.entryHeadingDegrees != null) &&
        !ctx.prep.computing && !ctx.prep.simBuilding && !ctx.state.robotRoute.running

    MapPreparationEffects(ctx, simulateEnabled, preparedSimulation) { preparedSimulation = it }

    val currentRouteStatus by rememberUpdatedState(ctx.state.robotRoute.status)
    val resumeKey = ctx.state.missionCheckpoint?.let { listOf(it.robotId, it.startedAt, it.planFingerprint) }
    var resumeEngine by remember(resumeKey, ctx.mapBase, ctx.map, ctx.state.obstacles, ctx.accesses) {
        mutableStateOf<MowingSimulation?>(null)
    }
    val skipState = remember(resumeKey) { ResumeSkipState() }
    val resumeSkip = ctx.state.missionCheckpoint?.takeIf { skipState.skipMode }?.let { cp ->
        resumeEngine?.let { ResumeSkipView.of(it.edges, cp, skipState.skipMeters.toDouble()) }
    }
    val resumeSkipTapState = rememberUpdatedState<(Point) -> Boolean> { p ->
        val cp = ctx.state.missionCheckpoint
        val engine = resumeEngine
        if (!skipState.skipMode || cp == null || engine == null) {
            false
        } else {
            MissionProgress.skipToward(engine.edges, cp.edge, cp.point, p)?.let { skip ->
                skipState.skipMeters = skip.coerceIn(0.0, ResumeSkipView.maxMeters(engine.edges, cp)).toFloat()
            }
            true
        }
    }
    val resumeSkipTap = remember { { p: Point -> resumeSkipTapState.value(p) } }

    fun startSimulation() = startPreparedSimulation(ctx, preparedSimulation)
    fun startRobot() = startRobotRoute(ctx, preparedSimulation)
    fun launchBase(leave: Boolean) = runBaseAction(ctx, scope, leave)
    fun resume() = withResumeEngine(ctx, scope, resumeEngine, { resumeEngine = it }) { cp, engine ->
        val skipTo = if (skipState.skipMode && skipState.skipMeters > 0f) {
            ResumeSkipView.of(engine.edges, cp, skipState.skipMeters.toDouble())?.resume
                ?: error(tr("resume point not found on the remaining stripes", "point de reprise introuvable sur les bandes restantes"))
        } else {
            null
        }
        ctx.simulation.pause()
        if (ctx.args.onResumeRobotRoute(engine, skipTo)) {
            skipState.skipMode = false
            skipState.skipMeters = 0f
        } else {
            ctx.actions.resumeError = currentRouteStatus
        }
    }
    fun backOff() = withResumeEngine(ctx, scope, resumeEngine, { resumeEngine = it }) { _, engine ->
        ctx.args.onBackOffBeforeResume(engine)
    }
    fun openSkip() {
        skipState.skipMode = true
        if (resumeEngine == null) withResumeEngine(ctx, scope, null, { resumeEngine = it }) { _, _ -> }
    }
    fun compute() = startMowingPreviewComputation(
        ctx = ctx,
        scope = scope,
        currentInputs = currentInputsProvider,
        currentMap = currentMapProvider,
        currentObstacles = currentObstaclesProvider,
        currentSelection = currentSelectionProvider,
    )

    return MapRouteController(
        preparedSimulation = preparedSimulation,
        simulateEnabled = simulateEnabled,
        skipState = skipState,
        resumeSkip = resumeSkip,
        resumeSkipTap = resumeSkipTap,
        onBaseAction = latestAction1(::launchBase),
        onSimulate = latestAction(::startSimulation),
        onCompute = latestAction(::compute),
        onStartRobot = latestAction(::startRobot),
        onResume = latestAction(::resume),
        onBackOff = latestAction(::backOff),
        onOpenSkip = latestAction(::openSkip),
    )
}

@Composable
private fun MapPreparationEffects(
    ctx: MapPlanningContext,
    simulateEnabled: Boolean,
    preparedSimulation: MowingSimulation?,
    onPrepared: (MowingSimulation?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val prep = ctx.prep
    // Measure after applying the composition that actually enables the button.
    SideEffect {
        if (ctx.sheets.mowingDialog && ctx.form.mowingStep == 2 && simulateEnabled && prep.preparationStartedNanos != 0L) {
            val elapsedMs = (SystemClock.elapsedRealtimeNanos() - prep.preparationStartedNanos) / 1_000_000.0
            Log.i(
                "PathPreparationTiming",
                JSONObject(prep.preparationTimingInputs)
                    .put("event", "SIMULATE_ENABLED")
                    .put("elapsedMs", elapsedMs)
                    .put("planHash", prep.planningReport?.selected?.planHash)
                    .put("snapshotHash", prep.planningReport?.snapshotHash)
                    .toString(),
            )
            prep.preparationStartedNanos = 0L
        }
    }
    val plan = ctx.previewState.value
    val base = ctx.mapBase
    LaunchedEffect(
        plan,
        ctx.planningMap,
        base,
        ctx.accesses,
        ctx.localObstacles,
        ctx.transitAvoid,
        ctx.mapView.demo,
        prep.computing,
    ) {
        if (prep.computing || plan == null || base == null || preparedSimulation != null ||
            (plan.localOnly && prep.planningReport?.selected?.valid != true)
        ) {
            return@LaunchedEffect
        }
        prep.simBuilding = true
        val diagnostic = mapOf(
            "selectedZoneIds" to plan.zoneIds,
            "transitZoneIds" to ctx.map.shapes.filter { it.kind == ShapeKind.ZONE }.map { it.id },
            "baseX" to base.point.x,
            "baseY" to base.point.y,
            "baseHeading" to base.entryHeadingDegrees,
            "passagePointCounts" to ctx.map.shapes.filter { it.kind == ShapeKind.PASSAGE }.map { it.points.size },
        )
        try {
            val built = withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                buildMowingSimulation(ctx, plan, base) { stage ->
                    context.ensureActive()
                    scope.launch { prep.simulationPreparationStage = stage }
                }.also { prep.slowed = AdaptiveSpeed.slowedMeters(it.edges, it.speedCaps) }
            }
            onPrepared(built)
            val preparationMs = prep.preparationStartedNanos.takeIf { it > 0 }
                ?.let { (SystemClock.elapsedRealtimeNanos() - it) / 1_000_000.0 }
            ctx.args.onSimulationPreparation(
                tr("Route preparation succeeded", "Préparation du trajet réussie"),
                diagnostic + mapOf("result" to "READY", "elapsedMs" to preparationMs),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            prep.error = e.message ?: tr("Route preparation failed", "Préparation du trajet impossible")
            ctx.args.onSimulationPreparation(prep.error, diagnostic + mapOf("result" to "FAILED", "exception" to e.stackTraceToString()))
        } finally {
            prep.simBuilding = false
        }
    }
    LaunchedEffect(
        preparedSimulation,
        ctx.form.mowingSpeed,
        ctx.form.chargeLow,
        ctx.form.chargeHigh,
        ctx.form.returnReserve,
        ctx.form.initialBattery,
        ctx.form.autonomy,
        ctx.form.chargeTime,
    ) {
        val prepared = preparedSimulation ?: return@LaunchedEffect
        val surveyBase = base ?: return@LaunchedEffect
        if (!prepared.preview.mode.isSurvey) return@LaunchedEffect
        try {
            prep.estimate = withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                MowingEstimate.fromSimulation(prepared.withConfig(mapSimulationConfig(ctx.form, surveyBase).copy(initialProgress = 0.0))) {
                    context.ensureActive()
                }
            }
            prep.estimateError = tr(
                "Simulated estimate: links, pivots, returns to base and recharges included.",
                "Estimation simulée : raccords, pivots, retours à la base et recharges inclus.",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            prep.estimate = null
            prep.estimateError = tr("Estimate unavailable: ${e.message}", "Estimation indisponible : ${e.message}")
        }
    }
}

private fun runBaseAction(ctx: MapPlanningContext, scope: CoroutineScope, leave: Boolean) {
    val base = ctx.mapBase ?: return
    ctx.actions.baseBusy = true
    scope.launch {
        try {
            val start = Point(requireNotNull(ctx.state.telemetry.x), requireNotNull(ctx.state.telemetry.y))
            val engine = withContext(Dispatchers.Default) {
                RoutePlanning.station(buildMissionRoutes(ctx, base), ctx.map, base, start, mapSimulationConfig(ctx.form, base))
            }
            if (ctx.args.onBaseAction(engine, leave)) {
                ctx.sheets.mapActions = false
                ctx.sheets.baseDialog = false
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            ctx.prep.error = tr("Base: ${e.message}", "Base : ${e.message}")
        } finally {
            ctx.actions.baseBusy = false
        }
    }
}

private fun startPreparedSimulation(ctx: MapPlanningContext, prepared: MowingSimulation?) {
    val base = ctx.mapBase
    if (prepared == null || base == null || ctx.state.robotRoute.running || ctx.prep.simBuilding || ctx.prep.computing) return
    // The click triggers no geometric computation: only the scenario and its position.
    try {
        val engine = prepared.withConfig(mapSimulationConfig(ctx.form, base))
        ctx.simulation.start(engine, engine.start())
        ctx.prep.error = ""
        ctx.sheets.mowingDialog = false
        ctx.sheets.simulationDialog = false
    } catch (e: Exception) {
        ctx.prep.error = e.message ?: tr("Could not start the simulation", "Démarrage de simulation impossible")
    }
}

private fun startRobotRoute(ctx: MapPlanningContext, prepared: MowingSimulation?) {
    try {
        val engine = requireNotNull(prepared).withConfig(mapSimulationConfig(ctx.form, requireNotNull(ctx.mapBase)))
        ctx.simulation.pause()
        val cutHeight = engine.preview.cutHeights.firstOrNull() ?: ctx.cuttingHeight
        if (ctx.args.onStartRobotRoute(engine, !engine.preview.mode.isSurvey, cutHeight)) {
            ctx.prep.error = ""
            ctx.sheets.mowingDialog = false
        }
    } catch (e: Exception) {
        ctx.prep.error = e.message ?: tr("Could not start mowing", "Démarrage de tonte impossible")
    }
}

private fun withResumeEngine(
    ctx: MapPlanningContext,
    scope: CoroutineScope,
    cached: MowingSimulation?,
    onCached: (MowingSimulation) -> Unit,
    action: (MissionCheckpoint, MowingSimulation) -> Unit,
) {
    val checkpoint = ctx.state.missionCheckpoint ?: return
    val base = ctx.mapBase
    if (base == null) {
        ctx.actions.resumeError = tr("Unknown base: place the base before resuming", "Base inconnue : placez la base avant de reprendre")
        return
    }
    if (ctx.state.robotRoute.running || ctx.actions.resumeBusy) return
    ctx.actions.resumeBusy = true
    ctx.actions.resumeError = ""
    scope.launch {
        try {
            val engine = cached ?: withContext(Dispatchers.Default) {
                RoutePlanning.resume(
                    checkpoint,
                    ctx.map,
                    base,
                    ctx.accesses,
                    ctx.state.obstacles,
                    ctx.state.difficulties,
                    mapSimulationConfig(ctx.form, base),
                    recordedBoundary = !ctx.mapView.demo,
                )
            }.also(onCached)
            action(checkpoint, engine)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            ctx.actions.resumeError = tr("Resume failed: ${e.message ?: "route preparation"}", "Reprise impossible : ${e.message ?: "préparation du trajet"}")
            ctx.args.onSimulationPreparation(
                ctx.actions.resumeError,
                mapOf(
                    "result" to "RESUME_FAILED",
                    "edge" to checkpoint.edge,
                    "savedAvoidance" to (checkpoint.avoidance != null),
                    "exception" to e.stackTraceToString(),
                ),
            )
        } finally {
            ctx.actions.resumeBusy = false
        }
    }
}

private fun startMowingPreviewComputation(
    ctx: MapPlanningContext,
    scope: CoroutineScope,
    currentInputs: () -> List<Any?>,
    currentMap: () -> RobotMap,
    currentObstacles: () -> List<LocalObstacle>,
    currentSelection: () -> List<Long>,
) {
    val form = ctx.form
    if (form.mode.isSurvey) form.initialProgress = 0f
    val calculationInputs = ctx.planningInputs
    val calculationMap = ctx.planningMap
    val calculationObstacles = ctx.localObstacles
    val calculationNavigation = PlanningNavigation(ctx.accesses.map { it.toList() }, ctx.mapBase)
    val zones = ctx.frame.selected.mapNotNull { id -> calculationMap.shapes.firstOrNull { it.kind == ShapeKind.ZONE && it.id == id } }
    if (zones.isEmpty()) return
    val startRequest = ZoneStart.requested(calculationMap, zones.map { it.id }, ctx.start.startOverride, ctx.zoneStarts.starts)
    ctx.start.previewStart = startRequest
    ctx.sheets.pickingStart = false
    val prep = ctx.prep
    prep.preparationStartedNanos = SystemClock.elapsedRealtimeNanos()
    prep.preparationTimingInputs = JSONObject().put("startedNanos", prep.preparationStartedNanos)
        .put("zones", JSONArray(zones.map { it.name.trim() }))
        .put("zoneIds", JSONArray(zones.map { it.id }))
        .put("spacingM", form.spacing.toDouble()).put("marginM", form.margin.toDouble())
        .put("cutWidthM", form.cutWidth.toDouble()).put("minimumCoverage", ctx.minimumCoverage.toDouble())
        .put("speedMps", form.mowingSpeed.toDouble()).put("mode", form.mode.name)
        .put("borderPasses", form.borderPasses).put("noGoPasses", form.noGoPasses)
        .put("borders", form.borders).put("bordersFirst", form.bordersFirst)
        .put("nearbyNoGo", form.nearbyNoGo).put("turnStyle", form.turnStyle.name)
        .put("orientation", form.orientation.name).put("manualAngleDeg", form.manualAngle)
        .put("spiralDirection", form.spiralDirection.name).put("zamboniBlocks", form.zamboniBlocks.name)
        .put("demo", ctx.mapView.demo).put("baseX", ctx.mapBase?.point?.x).put("baseY", ctx.mapBase?.point?.y)
        .put("baseHeading", ctx.mapBase?.entryHeadingDegrees).put("startSource", startRequest.source.name).toString()
    Log.i("PathPreparationTiming", JSONObject(prep.preparationTimingInputs).put("event", "BEGIN").toString())
    val planSpacing = if (form.mode == CoverageMode.SURVEY_GRID) form.signalGridSpacing.toDouble() else form.spacing.toDouble()
    val planMode = form.mode
    val planMapBase = ctx.mapBase
    // Start nearest to the robot (fresh BLE position); base if it is charging or unknown.
    val planRobot = if (ctx.mapView.demo || ctx.args.cloud) null else ctx.marker?.takeIf { it.fresh && it.source == "BLE" }?.point
    val planDocked = ctx.state.telemetry.chargeState in setOf(1, 2)
    val planHeights = if (form.mode.isSurvey) emptyList() else ctx.passHeights
    val planOrientationMemory = if (form.orientation == OrientationMode.EACH_SESSION && planMode.usesOrientation) {
        ctx.state.zoneOrientations
    } else {
        emptyMap()
    }
    prep.progress = Triple(0, zones.size, tr("Preparing the zones", "Préparation des zones"))
    prep.error = ""
    ctx.previewState.value = null
    prep.estimate = null
    prep.estimateError = ""
    prep.planningReport = null
    val requestConfig = buildPlanningConfig(form, planMode, planSpacing, ctx.minimumCoverage, ctx.mapView.demo)
    val zoneIds = zones.map { it.id }
    prep.begin(calculationInputs) {
        scope.launch {
            try {
                val result = computePreviewResult(
                    ctx = ctx,
                    calculationMap = calculationMap,
                    calculationObstacles = calculationObstacles,
                    calculationNavigation = calculationNavigation,
                    firstZone = zones.first(),
                    zoneIds = zoneIds,
                    startRequest = startRequest,
                    planMode = planMode,
                    planMapBase = planMapBase,
                    planRobot = planRobot,
                    planDocked = planDocked,
                    planHeights = planHeights,
                    planOrientationMemory = planOrientationMemory,
                    requestConfig = requestConfig,
                    scope = scope,
                    inputsChanged = {
                        currentInputs() != calculationInputs ||
                            currentMap() != calculationMap ||
                            currentObstacles() != calculationObstacles ||
                            currentSelection() != zoneIds
                    },
                )
                ctx.previewState.value = result
                ctx.args.onPreview(result)
                prep.estimate = realEstimate(
                    ctx.state,
                    ctx.mapView.demo,
                    result.meters,
                    form.mowingSpeed,
                    form.autonomy,
                    form.chargeTime,
                    form.initialBattery,
                    form.chargeLow,
                    form.chargeHigh,
                )
                prep.estimateError = MowingForecaster.note(estimateCalibration(ctx.state, ctx.mapView.demo))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                prep.error = e.message ?: tr("Computation failed", "Calcul impossible")
            } finally {
                prep.end(coroutineContext[Job])
            }
        }
    }
}

private fun buildPlanningConfig(
    form: MowingTaskForm,
    planMode: CoverageMode,
    planSpacing: Double,
    minimumCoverage: Float,
    demo: Boolean,
): PlanningConfig = PlanningConfig(
    spacingM = planSpacing.coerceAtLeast(0.05),
    marginM = form.margin.toDouble(),
    cutWidthM = form.cutWidth.toDouble(),
    minimumCoverage = minimumCoverage.toDouble(),
    speedMps = form.mowingSpeed.toDouble(),
    borders = form.borders,
    borderPasses = form.borderPasses,
    noGoPasses = form.noGoPasses,
    bordersFirst = form.bordersFirst,
    nearbyNoGo = form.nearbyNoGo,
    boundary = if (demo) BoundaryMeaning.PHYSICAL else BoundaryMeaning.RECORDED_TRACE,
    outerOffsetM = if (planMode.isSurvey) SurveyOffsetSetting.meters else OuterOffsetSetting.meters,
    // Zamboni always weighs duration and wear, Spiral has no U-turns between its rings (their toggle is disabled):
    // the configuration says so too (the zigzag of the Spiral pockets and fallback zones takes the fast U-turns).
    turnStyle = when {
        planMode.isSurvey || planMode == CoverageMode.SPIRAL -> TurnStyle.FAST
        planMode == CoverageMode.ZAMBONI -> TurnStyle.LAWN
        else -> form.turnStyle
    },
    orientation = if (planMode.usesOrientation) form.orientation else OrientationMode.AUTOMATIC,
    manualAngleDeg = foldAngle(form.manualAngle),
    spiralDirection = if (planMode == CoverageMode.SPIRAL) form.spiralDirection else SpiralDirection.FROM_EDGE,
    zamboniBlocks = if (planMode == CoverageMode.ZAMBONI) form.zamboniBlocks else ZamboniBlocks.LARGE,
)

private suspend fun computePreviewResult(
    ctx: MapPlanningContext,
    calculationMap: RobotMap,
    calculationObstacles: List<LocalObstacle>,
    calculationNavigation: PlanningNavigation,
    firstZone: MapShape,
    zoneIds: List<Long>,
    startRequest: StartRequest,
    planMode: CoverageMode,
    planMapBase: MapBase?,
    planRobot: Point?,
    planDocked: Boolean,
    planHeights: List<Int>,
    planOrientationMemory: Map<Long, ZoneOrientation>,
    requestConfig: PlanningConfig,
    scope: CoroutineScope,
    inputsChanged: () -> Boolean,
): Preview {
    val result = withContext(Dispatchers.Default) {
        val coroutine = currentCoroutineContext()
        val startRoutes = planMapBase?.let { b ->
            RoutePlanning.mission(ctx.map, calculationObstacles, calculationNavigation.accesses, b, recordedBoundary = !ctx.mapView.demo, avoidAreas = ctx.transitAvoid)
        }
        // Chosen or saved start: nearest free point where the robot can pivot.
        val robotStart = startRequest.point?.let { requested ->
            if (startRoutes == null) {
                requested
            } else {
                requireNotNull(RoutePlanning.nearestUsable(startRoutes, requested)) {
                    tr("Start point unreachable: choose a point further inside the zone", "Point de départ inaccessible : choisissez un point plus à l'intérieur de la zone")
                }
            }
        } ?: startRoutes?.let { routes -> planMapBase?.let { b -> RoutePlanning.missionStart(routes, planRobot, planDocked, b.point) } }
            ?: planRobot.takeIf { !planDocked }
        val start = robotStart ?: planMapBase?.point ?: GeometryFactory().createPolygon(
            (firstZone.points + firstZone.points.first()).map { Coordinate(it.x, it.y) }.toTypedArray(),
        ).interiorPoint.let { Point(it.x, it.y) }
        // Mission ends at the base: the order does not come back towards the robot's start position.
        val planned = RoutePlanning.coverage(
            PlanningRequest(
                calculationMap,
                zoneIds,
                start,
                config = requestConfig,
                obstacles = DockClearance.planning(calculationObstacles, planMapBase),
                navigation = calculationNavigation,
                end = planMapBase?.point?.takeIf { it != start },
                orientationMemory = planOrientationMemory,
            ),
            planMode,
            checkpoint = { coroutine.ensureActive() },
            progress = { done, total, name -> scope.launch { ctx.prep.progress = Triple(done, total, name) } },
        )
        withContext(Dispatchers.Main) {
            // Inputs changed meanwhile: abandoned without a message, the route of the new ones is computed by itself.
            if (inputsChanged()) throw CancellationException("planning inputs changed")
            ctx.prep.planningReport = planned.report
        }
        // Height passes: same route repeated, every other pass in reverse.
        CutPasses.expand(planned.preview, planHeights)
    }
    if (inputsChanged()) throw CancellationException("planning inputs changed")
    return result
}

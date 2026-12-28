package fr.luba.poc.map

import fr.luba.poc.planning.BoundaryMeaning
import fr.luba.poc.planning.PlanningConfig
import fr.luba.poc.planning.RoutePlanning
import fr.luba.poc.simulation.MapBase
import fr.luba.poc.simulation.SimConfig
import fr.luba.poc.simulation.TrajectoryPlanner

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
    // Part of the route: mowing only (a survey covers its whole grid).
    rangeStartPercent = if (form.mode.isSurvey) 0.0 else form.rangeStart.toDouble(),
    rangeStopPercent = if (form.mode.isSurvey) 100.0 else form.rangeStop.toDouble(),
)

internal fun buildMissionRoutes(ctx: MapPlanningContext, base: MapBase): TrajectoryPlanner = RoutePlanning.mission(
    ctx.map,
    ctx.localObstacles,
    ctx.accesses,
    base,
    recordedBoundary = !ctx.mapView.demo,
    avoidAreas = ctx.transitAvoid,
    robot = ctx.state.robotProfile.envelope,
)

internal fun buildPlanningConfig(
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
        form.mode == CoverageMode.SWEEP -> TurnStyle.SWEEP
        form.turnStyle == TurnStyle.SWEEP -> TurnStyle.LAWN
        else -> form.turnStyle
    },
    orientation = if (planMode.usesOrientation) form.orientation else OrientationMode.AUTOMATIC,
    manualAngleDeg = foldAngle(form.manualAngle),
    spiralDirection = if (planMode == CoverageMode.SPIRAL) form.spiralDirection else SpiralDirection.FROM_EDGE,
    zamboniBlocks = if (planMode == CoverageMode.ZAMBONI) form.zamboniBlocks else ZamboniBlocks.LARGE,
)

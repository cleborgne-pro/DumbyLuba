package fr.luba.poc.ble

import android.os.SystemClock
import androidx.lifecycle.viewModelScope
import fr.luba.poc.Clock
import fr.luba.poc.autonomy.LegProgress
import fr.luba.poc.autonomy.LegSpec
import fr.luba.poc.gateway.GatewayLink
import fr.luba.poc.history.TaskKind
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.*
import fr.luba.poc.obstacles.*
import fr.luba.poc.planning.DockClearance
import fr.luba.poc.planning.ReturnLaneStore
import fr.luba.poc.protocol.*
import fr.luba.poc.simulation.*
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Route missions (mowing, surveys, station trips): preparation and start, tracking by the gateway, checkpoints and the
 * automatic resumes (gateway update, gateway lost during a recharge). Each run is a [RouteMission].
 *
 * Extracted from [RobotBle] by delegation: the host keeps the shared link and state, this class owns its own
 * state; the forwarders below list what it still reads from the host.
 */
internal class RouteOrchestrator(private val host: RobotBle) {
    // Host members used here (forwarders keep the moved code unchanged).
    private fun update(block: (RobotUi) -> RobotUi) = host.update(block)
    private fun event(kind: String, text: String, fields: Map<String, Any?> = emptyMap()) = host.event(kind, text, fields)
    private val alerts get() = host.alerts
    internal val returnLanes = ReturnLaneStore(host.getApplication()) { c -> event("route_return_lane", c.logText, c.fields) }
    private val persistence get() = host.persistence
    private val difficulties get() = host.difficulties
    private var gatewayOutageSince
        get() = host.gatewayOutageSince
        set(value) { host.gatewayOutageSince = value }
    private var gatt: RobotLink?
        get() = host.gatt
        set(value) { host.gatt = value }
    private val legs get() = host.legs
    private val navigation get() = host.navigation
    private val recovery get() = host.recovery
    private var remoteLegActive
        get() = host.remoteLegActive
        set(value) { host.remoteLegActive = value }
    private var routeIntent: RouteIntent?
        get() = host.routeIntent
        set(value) { host.routeIntent = value }
    private val state get() = host.state
    private val signalSurveys get() = host.signalSurveys
    private val taskHistory get() = host.taskHistory
    private var workWindowEnding
        get() = host.workWindowEnding
        set(value) { host.workWindowEnding = value }

    private val startValidator = RouteStartValidator(host)
    private val remoteLegs = RemoteLegRunner(host, this)
    private val resumeScheduler = RouteResumeScheduler(host, this)

    internal suspend fun runRemoteLeg(link: GatewayLink, spec: LegSpec, path: List<SimEdge>, obstacles: () -> List<LocalObstacle>,
                                     planned: () -> Set<String>, originOf: (Int) -> Int, navProgress: ((LegProgress) -> Unit)? = null): Int =
        remoteLegs.runRemoteLeg(link, spec, path, obstacles, planned, originOf, navProgress)
    private var routeJob: Job? = null
    /** Physical geometry of the current route, for clearance segments. */
    internal var routePhysicalRoutes: TrajectoryPlanner? = null
    /** Short positioning loss ridden through during a route ([PositioningGrace]), kept from one range to the next. */
    internal val routePositioningGrace = PositioningGrace()
    internal var routeRidingPositioning = false
    /**
     * Contacts at the limit of the task area ([fr.luba.poc.simulation.EdgeContact]) of the current route: drawn border and
     * bumper points of the limit contacts already handled (their count is the mission's). Kept here rather than as locals of
     * the route coroutine: every local captured by its local functions widens their calls, and the coroutine body went past
     * the Dalvik register threshold of the Fold build (`checkFoldDexRegisters`, 235 > 224).
     */
    internal var routeEdgeBorder: EdgeContact.Border? = null
    internal val routeEdgeLimits = mutableListOf<Point>()
    /** Start of the current route (Unix ms): robot-dated lifts earlier than this are stale ([fr.luba.poc.diagnostics.LiftResume.stale]). */
    @Volatile internal var routeStartedAt = 0L

    /**
     * Pause of the mowing (map bar): robot and blades stopped like any stop, without an alarm, while the link stays up
     * and the progress is kept so the resume panel continues where it stopped.
     */
    internal fun pause() {
        cancelLiftResume(tr("Paused by the user", "Mise en pause par l'utilisateur"))
        if (host.closing || !state.value.robotRoute.running) return
        host.requestStop(false, tr("Paused by the user", "Mise en pause par l'utilisateur"), intentional = true)
    }
    /** Tracking running on the gateway: stop it first (it stops the robot), before any stop order from here. */
    internal fun releaseRemoteLeg() {
        if (remoteLegActive || legs.current != null) {
            remoteLegActive = false
            legs.current?.abort()
            // Wi-Fi cut at that moment: keep the link a little longer so the stop order still gets through.
            (gatt as? GatewayLink)?.holdUntil = Clock.now() + RobotBle.ABORT_HOLD_MS
        }
    }
    internal fun cancelRobotRoute(reason: String) {
        rechargeCycle = false
        taskHistory.historyEnd(reason, completed = false)
        releaseRemoteLeg()
        signalSurveys.flushSurveys()
        routeJob?.cancel(); routeJob = null
        routeCheckpoint?.let { checkpoint ->
            routeCheckpoint = null; routePlan = null
            persistCheckpoint(checkpoint.copy(interruption = reason, updatedAt = Clock.now()), force = true)
            event("mission_checkpoint_interrupted", tr("Mowing interrupted: progress kept for resume", "Tonte interrompue : avancement conservé pour reprise"),
                mapOf("reason" to reason, "edge" to checkpoint.edge, "progress" to checkpoint.progress))
        }
        if (state.value.robotRoute.running) {
            update {
                it.copy(
                    robotRoute = it.robotRoute.copy(
                        running = false,
                        phase = if (it.robotRoute.phase == RoutePhase.COMPLETE) RoutePhase.COMPLETE else RoutePhase.STOPPED,
                        status = reason,
                    ),
                )
            }
        }
        // Difficulties of the finished route: presumed obstacles and avoided zones for the next routes.
        difficulties.publishDifficulties(state.value.difficulties.events, persist = false)
    }

    /**
     * [avoidance]: presumed obstacles and avoided zones counted by the preparation of [engine], so that the resume
     * re-prepares the same plan; null for a map preparation, which follows the current difficulties. Supervised tests
     * (border, painted zone) prepare without them.
     */
    fun startRobotRoute(engine: MowingSimulation, cutting: Boolean, heightMm: Int, avoidance: MissionAvoidance? = null): Boolean =
        startRoute(engine, RobotRoute.cuttingAllowed(engine.preview, cutting), heightMm, RouteIntent.FOLLOW, planningAvoidance = avoidance)

    /**
     * Resume of the interrupted mowing: [engine] must be re-prepared from the saved preview.
     * Refused if the resulting plan differs (map, base, access or obstacles changed) or if the robot differs.
     */
    fun resumeRobotRoute(engine: MowingSimulation, skipTo: MissionResume? = null): Boolean {
        val checkpoint = state.value.missionCheckpoint
        if (checkpoint == null) {
            update {
                it.copy(robotRoute = it.robotRoute.copy(status = tr("Start refused: no mowing to resume", "Départ refusé : aucune tonte à reprendre")))
            }
            return false
        }
        return startRoute(engine, checkpoint.cutting, checkpoint.heightMm, RouteIntent.FOLLOW, checkpoint, skipTo)
    }

    /** Explicit abandon: the progress is erased, the next mowing starts from the beginning. */
    fun discardMissionCheckpoint() {
        if (state.value.robotRoute.running) return
        val id = state.value.missionCheckpoint?.robotId ?: return
        update { it.copy(missionCheckpoint = null) }
        persistence.saveCheckpoint(id, null)
        persistence.saveTrail(id, 0L, null); routeTrailMission = null
        event("mission_checkpoint_discarded", tr("Mowing progress abandoned by the user", "Avancement de tonte abandonné par l'utilisateur"))
    }

    internal var routeCheckpoint: MissionCheckpoint? = null
    internal var routePlan: MissionEdges? = null
    private var routeEngineEdges: List<SimEdge> = emptyList()
    private var checkpointSavedAt = 0L
    private var checkpointSavedMeters = 0.0
    /** Start ([MissionCheckpoint.startedAt]) of the mowing the displayed trail belongs to; null outside mowing. */
    private var routeTrailMission: Long? = null
    private var trailSavedAt = 0L

    /** Memory and disk; written at most every 5 s or every 2 m of cutting, unless [force]. */
    internal fun persistCheckpoint(checkpoint: MissionCheckpoint, force: Boolean = false) {
        // Cutting progress of the mowing bar: only during this mission's route.
        update { it.copy(missionCheckpoint = checkpoint, robotRoute = if (it.robotRoute.running && routeCheckpoint != null)
            it.robotRoute.copy(cutProgress = checkpoint.progress) else it.robotRoute) }
        val now = SystemClock.elapsedRealtime()
        if (!force && now - checkpointSavedAt < 5000 && abs(checkpoint.doneMeters - checkpointSavedMeters) < 2.0) return
        checkpointSavedAt = now; checkpointSavedMeters = checkpoint.doneMeters
        persistence.saveCheckpoint(checkpoint.robotId, checkpoint)
        // Mowing trail: at most every 15 s, immediately at start, on resume and on interruption.
        if (routeTrailMission == checkpoint.startedAt && (force || now - trailSavedAt >= 15_000)) {
            trailSavedAt = now
            persistence.saveTrail(checkpoint.robotId, checkpoint.startedAt, state.value.robotRoute.trail)
        }
    }

    /** Position measured on edge [routeIndex] of the main route. */
    internal fun recordMissionProgress(routeIndex: Int, position: Point) {
        val checkpoint = routeCheckpoint ?: return
        val plan = routePlan ?: return
        if (routeIndex >= plan.mowingTo) { finishCheckpoint(tr("All mowing stripes covered", "Toutes les bandes de tonte parcourues")); return }
        val edge = plan.engineEdge(routeIndex) ?: return
        SmartResume.advance(checkpoint, routeEngineEdges, edge, position, Clock.now())?.let { next ->
            routeCheckpoint = next; persistCheckpoint(next)
        }
    }

    internal fun finishCheckpoint(reason: String) {
        taskHistory.historyMowingDone()
        val checkpoint = routeCheckpoint ?: return
        routeCheckpoint = null; routePlan = null
        // Stripes finished: the bar shows 100 % during the return to base.
        update { it.copy(missionCheckpoint = null, robotRoute = it.robotRoute.copy(cutProgress = it.robotRoute.cutProgress?.let { 1.0 })) }
        persistence.saveCheckpoint(checkpoint.robotId, null)
        persistence.saveTrail(checkpoint.robotId, checkpoint.startedAt, null)
        event("mission_checkpoint_done", reason, mapOf("resumes" to checkpoint.resumes, "rechargeCycles" to checkpoint.rechargeCycles))
    }

    /**
     * Charging station. Recharge: local DumbyLuba route to the approach point in front of the base (blades OFF),
     * confirmed stop, then docking through the official Mammotion return ([startRoute], docking phase).
     */
    fun baseAction(engine: MowingSimulation, leave: Boolean): Boolean {
        val intent = if (leave) RouteIntent.LEAVE_BASE else RouteIntent.RETURN_TO_BASE
        if (intent == RouteIntent.RETURN_TO_BASE) {
            if (state.value.nativeReturnActive || state.value.telemetry.robotState == 14) {
                update { it.copy(nativeReturnStatus=tr("Mammotion return already in progress", "Retour Mammotion déjà en cours")) }; return false
            }
            val t = state.value.telemetry
            // Already stopped in front of the base: no local route, official return directly.
            if (t.chargeState !in setOf(1,2) && t.x != null && t.y != null &&
                Point(t.x,t.y).distance(engine.baseApproach) <= RobotBle.NATIVE_HANDOFF_APPROACH_M) {
                recovery.nativeReturnToBase(); return !state.value.nativeReturnStatus.startsWith(tr("Native return refused", "Retour natif refusé"))
            }
            update { it.copy(nativeReturnStatus="") }
        }
        return startRoute(engine,false,state.value.telemetry.bladeHeightMm ?: 60,intent)
    }

    /**
     * Base used to prepare [engine], for the resume: the current base of its map if it matches the route exactly
     * (point, axis and approach); otherwise null and resume on the current base, as before 0.64.2.
     */
    private fun missionBase(engine: MowingSimulation): MapBase? = runCatching {
        BaseStore(host.getApplication(), engine.map).resolve(engine.map)
    }.getOrNull()?.takeIf { it.point.distance(engine.base) < 1e-6 &&
        it.entryHeadingDegrees == engine.config.baseEntryHeadingDegrees && it.approachDistanceM == engine.config.baseApproachMeters }

    internal fun startRoute(
        engine: MowingSimulation,
        cutting: Boolean,
        startHeightMm: Int,
        intent: RouteIntent,
        saved: MissionCheckpoint? = null,
        skipTo: MissionResume? = null,
        planningAvoidance: MissionAvoidance? = null,
    ): Boolean {
        var heightMm = startHeightMm
        try {
            val tNow = state.value.telemetry
            if (intent.returnsToBase && tNow.chargeState in setOf(1, 2)) {
                update { it.copy(robotRoute = it.robotRoute.copy(status = tr("Already on the base: charging observed", "Déjà sur la base : charge observée"))) }
                return true
            }
            val setup = startValidator.validate(engine, heightMm, intent, saved, skipTo)
            val recharge = setup.recharge; val t = setup.t; val initiallyDocked = setup.initiallyDocked; val physicalRoutes = setup.physicalRoutes
            routePhysicalRoutes = physicalRoutes
            val routeStart = if (initiallyDocked) engine.baseApproach else Point(requireNotNull(t.x), requireNotNull(t.y))
            val resume = resolveSmartResume(engine, setup.savedResume, skipTo, initiallyDocked)
            // New mowing limited to a part of the route ([MowRange]): linked blades OFF to its start, return after its stop.
            val range = if (intent == RouteIntent.FOLLOW && saved == null && !engine.preview.mode.isSurvey) {
                MowRange.of(engine.config).takeUnless { it.whole }
            } else {
                null
            }
            val rangeStart = range?.resume(engine.edges)
            val dockCorridor = DockClearance.corridor(engine.base, engine.config.baseEntryHeadingDegrees, engine.config.baseApproachMeters)
            val robotEnvelope = state.value.robotProfile.envelope
            fun dockFitted(obstacles: List<LocalObstacle>) = DockClearance.fit(obstacles, dockCorridor, robotEnvelope)
            logDockMarginAdjustments(dockFitted(state.value.obstacles))
            val missionPlan = if (intent == RouteIntent.FOLLOW) {
                RobotRoute.missionEdges(
                    engine, routeStart, requireNotNull(t.heading), physicalRoutes,
                    resume?.let { MissionResume.of(it, overlap = skipTo == null) } ?: rangeStart, returnLanes,
                )
            } else {
                null
            }
            val edges = missionPlan?.edges ?: RobotRoute.actionEdges(engine, routeStart, requireNotNull(t.heading), intent, physicalRoutes, returnLanes)
            if (cutting) edges.firstNotNullOfOrNull { it.heightMm }?.let { heightMm = it }
            state.value.cutHeights.requireHeight(heightMm)
            logRouteShape(engine, edges)
            val surveyArea = if (intent == RouteIntent.FOLLOW && engine.preview.mode.isSurvey) engine.preview.borders + engine.preview.runs else emptyList()
            signalSurveys.beginRoute(surveyArea) {
                SignalSurvey(
                    requireNotNull(state.value.selected).address, SignalCoverage.mapKey(engine.map), engine.preview.zoneIds,
                    sessionId = UUID.randomUUID().toString(), startedAt = Clock.now(), mode = engine.preview.mode, mapSnapshot = engine.map,
                )
            }
            host.blades.bladeHeightRequest = heightMm; host.blades.bladeOffWrittenAt = 0L; host.blades.bladeStopVerified = false
            val plannedPoints = listOf(Point(requireNotNull(t.x), requireNotNull(t.y))) + edges.map { edge -> edge.b }
            routeStartedAt = Clock.now()
            update {
                it.copy(robotRoute = RobotRouteUi(trail = restoredTrail(setup.robotId, resume), running = true, started = true, phase = RoutePhase.FOLLOWING,
                    heightMm = heightMm, cutHeights = if (cutting) engine.preview.cutHeights else emptyList(), returnPercent = recharge.low,
                    resumePercent = recharge.high, count = edges.size, planned = plannedPoints, status = tr("DumbyLuba BLE control", "Pilotage DumbyLuba BLE")))
            }
            val edgesLog = edges.map { edge -> mapOf("fromX" to edge.a.x, "fromY" to edge.a.y, "toX" to edge.b.x, "toY" to edge.b.y, "cutting" to edge.cutting) }
            event(
                "robot_route_start",
                tr("Simulated route applied through manual commands", "Trajet simulé appliqué par commandes manuelles"),
                mapOf(
                    "cutting" to cutting, "intent" to intent.name, "linearSpeedRaw" to PathFollower.linearFor(state.value.trajectorySpeedPercent),
                    "returnPercent" to recharge.low, "resumePercent" to recharge.high, "heightMm" to heightMm, "edges" to edgesLog,
                ),
            )
            saveInitialCheckpoint(engine, setup, missionPlan, resume, heightMm, cutting, planningAvoidance, range)
            host.send(host.reportsCommand(false, periodMs = 200), "ROUTE_REPORTS")
            routeIntent = intent; workWindowEnding = false
            launchRouteMission(
                RouteMission(
                    host, this, engine, cutting, intent, saved, heightMm, recharge, recharge.low, setup.returnReserve,
                    ReturnReserve.DEFAULT_DETOUR, recharge.low, 0L, t, initiallyDocked, physicalRoutes, resume, ::dockFitted, edges,
                ),
                engine,
            )
            return true
        } catch (error: Exception) {
            update { it.copy(robotRoute = it.robotRoute.copy(status = tr("Start refused: ${error.message}", "Départ refusé : ${error.message}"))) }
            event("robot_route_refused", error.message ?: tr("Start refused", "Départ refusé"))
            host.status(tr("Mowing refused: ${error.message}", "Tonte refusée : ${error.message}"))
            return false
        }
    }

    private fun resolveSmartResume(
        engine: MowingSimulation,
        savedResume: MissionCheckpoint?,
        skipTo: MissionResume?,
        initiallyDocked: Boolean,
    ): MissionCheckpoint? {
        if (savedResume == null || skipTo != null || !initiallyDocked) return savedResume
        val choice = runCatching {
            val dockHeading = (engine.dockEntryHeading + 180.0) % 360.0
            SmartResume.afterRecharge(
                engine.edges, savedResume, engine.baseApproach, dockHeading,
                engine.baseApproach, dockHeading, SmartResume.linkMeters(engine.routes),
            )
        }.getOrNull() ?: return savedResume
        event(
            "route_smart_resume",
            tr("Resume from the base reordered: shortest transit", "Reprise depuis la base réordonnée : transit le plus court"),
            mapOf(
                "defaultTransitM" to choice.defaultTransitM, "transitM" to choice.transitM,
                "entryX" to choice.entry.x, "entryY" to choice.entry.y, "portions" to 1 + choice.checkpoint.deferred.size,
            ),
        )
        return choice.checkpoint
    }

    private fun logDockMarginAdjustments(fitted: List<LocalObstacle>) {
        fitted.filter { it !in state.value.obstacles }.forEach { o ->
            val savedMarginM = state.value.obstacles.firstOrNull { it.id == o.id }?.marginM
            event(
                "obstacle_dock_margin",
                tr("Obstacle margin reduced near the docking corridor", "Marge d'obstacle réduite près du couloir d'accostage"),
                mapOf("id" to o.id, "x" to o.x, "y" to o.y, "radiusM" to o.radiusM, "marginM" to o.marginM, "savedMarginM" to savedMarginM),
            )
        }
    }

    private fun saveInitialCheckpoint(engine: MowingSimulation, setup: ValidatedRouteStart, missionPlan: MissionEdges?, resume: MissionCheckpoint?,
                                      heightMm: Int, cutting: Boolean, planningAvoidance: MissionAvoidance?, range: MowRange?) {
        routeCheckpoint = null; routePlan = null
        if (missionPlan == null) return
        // New coverage task: an interrupted move to a point no longer needs to be resumed.
        state.value.pointResume?.let { navigation.setPointResume(it.robotId, null) }
        val now = Clock.now()
        // Presumed obstacles and avoided areas of the plan: those of the start, kept from one resume to the next.
        val checkpoint = resume?.copy(interruption = null, updatedAt = now, resumes = resume.resumes + 1, heightMm = heightMm,
            returnPercent = setup.recharge.low, resumePercent = setup.recharge.high,
            avoidance = MissionAvoidance.forResume(resume, state.value.difficulties, state.value.obstacles))
            ?: MissionCheckpoint(setup.robotId, MissionProgress.mapKey(engine.map), setup.engineFingerprint, engine.edges.size, engine.preview,
                cutting, heightMm, setup.recharge.low, setup.recharge.high, totalMeters = MissionProgress.totalCuttingMeters(engine.edges),
                startedAt = now, avoidance = planningAvoidance ?: MissionAvoidance.of(state.value.difficulties),
                bladeZones = engine.bladeZones, base = missionBase(engine)).let { fresh -> range?.checkpoint(engine.edges, fresh) ?: fresh }
        range?.let { r ->
            event(
                "mission_range",
                tr(
                    "Part of the route: ${Math.round(r.startPercent)} % to ${Math.round(r.stopPercent)} %",
                    "Partie du trajet : ${Math.round(r.startPercent)} % à ${Math.round(r.stopPercent)} %",
                ),
                mapOf(
                    "startPercent" to r.startPercent, "stopPercent" to r.stopPercent, "edge" to checkpoint.edge,
                    "endEdge" to checkpoint.activeEnd?.edge, "skippedMeters" to checkpoint.skippedMeters, "totalMeters" to checkpoint.totalMeters,
                ),
            )
        }
        routeCheckpoint = checkpoint; routePlan = missionPlan; routeEngineEdges = engine.edges
        checkpointEngine = engine; routeTrailMission = checkpoint.startedAt
        persistCheckpoint(checkpoint, force = true)
        val kind = when { engine.preview.mode.isSurvey -> TaskKind.SURVEY; cutting -> TaskKind.MOW; else -> TaskKind.FOLLOW }
        taskHistory.historyBegin(engine, checkpoint, resume != null, setup.t.battery, kind, heightMm)
        event(if (resume != null) "mission_resume" else "mission_checkpoint_start",
            if (resume != null) tr("Resuming the interrupted task", "Reprise de la tâche interrompue") else tr("Progress saved for resume", "Avancement sauvegardé pour reprise"),
            mapOf("task" to checkpoint.task.name, "edge" to checkpoint.edge, "progress" to checkpoint.progress, "resumes" to checkpoint.resumes,
                "fingerprint" to setup.engineFingerprint, "skippedMeters" to setup.skippedNow, "skippedTotalMeters" to checkpoint.skippedMeters))
    }

    private fun launchRouteMission(mission: RouteMission, engine: MowingSimulation) {
        routeJob = host.viewModelScope.launch {
            try { mission.run() } catch (cancel: CancellationException) { throw cancel }
            catch (_: WorkWindowEnded) {
                val reason = alerts.stopReason(); event("work_window_docked", reason)
                host.requestStop(false, reason, intentional = true); alerts.rain.docked(engine)
            } catch (error: Exception) {
                // Gateway link failing during the recharge: automatic resume, robot charging ([DockResume]).
                val resumeEngine = checkpointEngine
                val dockResume = (state.value.viaGateway || dockResumeAnyLink) &&
                    DockResume.wanted(rechargeCycle, state.value.robotRoute.running, routeCheckpoint != null) &&
                    DockResume.linkCause(error.message, gatewayOutageSince != 0L)
                val willDockResume = dockResume && resumeEngine != null
                host.requestStop(false, tr("Route interrupted: ${error.message}", "Trajet interrompu : ${error.message}"), willAutoResume = willDockResume)
                if (willDockResume && resumeEngine != null) planDockResume(resumeEngine, error.message ?: tr("gateway link", "liaison passerelle"))
            }
        }
    }

    /** The shape of the prepared route in the log: base safety zone, manoeuvres with their planned duration, start clearance. */
    private fun logRouteShape(engine: MowingSimulation, edges: List<SimEdge>) {
        engine.routes.baseSafety?.let { (station, approach, radius) ->
            val minDist = edges.filterNot { it.escape || (it.a == station || it.b == station) }.minOfOrNull { Geometry.distance(station, it.a, it.b) }
            event("robot_route_base_zone", tr("Base safety zone applied to the route", "Zone de sécurité de la base appliquée au trajet"),
                mapOf("baseX" to station.x, "baseY" to station.y, "approachX" to approach.x, "approachY" to approach.y, "radiusM" to radius, "minDistanceM" to minDist))
        } ?: event("robot_route_base_zone", tr("No safety zone: station or docking axis unknown", "Aucune zone de sécurité : station ou axe d'accostage inconnu"))
        RouteManoeuvres.find(edges).takeIf { it.isNotEmpty() }?.let { manoeuvres ->
            val turnCount = manoeuvres.count { it.turning }; val curveCount = manoeuvres.count { !it.turning }
            val speedMps = PathFollower.linearFor(state.value.trajectorySpeedPercent) * DeadReckoning.DEFAULT_METERS_PER_UNIT
            event("route_manoeuvres",
                tr("Route manoeuvres: $turnCount U-turns or loops, $curveCount curves", "Manœuvres du trajet : $turnCount demi-tours ou boucles, $curveCount courbes"),
                mapOf("uTurns" to manoeuvres.count { it.kind == RouteManoeuvres.Kind.U_TURN }, "loops" to manoeuvres.count { it.kind == RouteManoeuvres.Kind.LOOP },
                    "curves" to curveCount, "list" to RouteManoeuvres.describe(edges, manoeuvres, speedMps)))
        }
        edges.firstOrNull { it.escape }?.let { escape ->
            event("robot_route_escape", tr("Start inside an obstacle's reserve: straight-line clearance", "Départ dans la réserve d'un obstacle : dégagement en ligne droite"),
                mapOf("fromX" to escape.a.x, "fromY" to escape.a.y, "toX" to escape.b.x, "toY" to escape.b.y, "meters" to escape.meters))
        }
    }

    /** Resume: the trail of the interrupted mowing is kept (in memory if it is still there, otherwise on disk). */
    private fun restoredTrail(robotId: String, resume: MissionCheckpoint?): List<Point> {
        val initialTrail = resume?.let { r ->
            state.value.robotRoute.trail.takeIf { routeTrailMission == r.startedAt && it.isNotEmpty() }
                ?: persistence.readTrail(robotId, r.startedAt)
        }.orEmpty()
        routeTrailMission = null
        if (resume != null) {
            event("mission_trail_restored", tr("Trail of the interrupted mowing kept", "Trace de la tonte interrompue conservée"), mapOf("points" to initialTrail.size))
        }
        return initialTrail
    }

    internal var checkpointEngine: MowingSimulation?
        get() = resumeScheduler.checkpointEngine
        set(value) { resumeScheduler.checkpointEngine = value }
    internal var gatewayUpdateResume: Job?
        get() = resumeScheduler.gatewayUpdateResume
        set(value) { resumeScheduler.gatewayUpdateResume = value }
    internal var rechargeCycle: Boolean
        get() = resumeScheduler.rechargeCycle
        set(value) { resumeScheduler.rechargeCycle = value }
    internal var dockResumeAnyLink: Boolean
        get() = resumeScheduler.dockResumeAnyLink
        set(value) { resumeScheduler.dockResumeAnyLink = value }

    internal fun gatewayUpdating(): Boolean = resumeScheduler.gatewayUpdating()
    internal fun gatewayUpdateRestart(link: RobotLink, code: Int): Boolean = resumeScheduler.gatewayUpdateRestart(link, code)
    internal fun gatewayUpdateAnnounced(text: String) = resumeScheduler.gatewayUpdateAnnounced(text)
    internal fun planDockResume(engine: MowingSimulation, cause: String) = resumeScheduler.planDockResume(engine, cause)
    internal fun cancelLiftResume(reason: String) = resumeScheduler.cancelLiftResume(reason)
    internal fun planLiftResume(reason: String, at: Point?) = resumeScheduler.planLiftResume(reason, at)
}

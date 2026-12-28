package fr.luba.poc.ble

import android.os.SystemClock
import androidx.lifecycle.viewModelScope
import fr.luba.poc.alerts.*
import fr.luba.poc.autonomy.LegProgress
import fr.luba.poc.autonomy.LegSpec
import fr.luba.poc.diagnostics.*
import fr.luba.poc.gateway.GatewayLink
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.*
import fr.luba.poc.obstacles.*
import fr.luba.poc.protocol.*
import fr.luba.poc.simulation.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * One route mission started by [RouteOrchestrator.startRoute], run inside its coroutine: tracking, recharge, obstacles
 * and recoveries share the mission state as fields. The constructor takes what startRoute validated and prepared; built
 * inside the coroutine, it reads the robot state at the same moment as the steps that follow.
 *
 * The steps live by responsibility in extension functions of the mission: RouteMissionTracking.kt (ranges, battery
 * watch, station trips), RouteMissionStation.kt (docking, charging, departure) and RouteMissionRecovery.kt (blockages,
 * contacts, obstacles, drift, protections). The members they read are internal for that reason only: a mission is
 * never handed out of its coroutine.
 */
internal class RouteMission(
    internal val host: RobotBle,
    private val orchestrator: RouteOrchestrator,
    internal val engine: MowingSimulation,
    internal val cutting: Boolean,
    internal val intent: RouteIntent,
    private val saved: MissionCheckpoint?,
    /** Height of the pass in progress ([SimEdge.heightMm]), reused by the runs, keep-alives, back-offs and blade stop. */
    internal var heightMm: Int,
    internal val recharge: RouteRecharge,
    /** Watched return threshold: the low threshold, or the [FinishPolicy] floor while finishing below it. */
    internal var lowWatch: Int,
    internal val returnReserve: Int,
    internal var returnDetour: Double,
    internal var reserveWatch: Int,
    internal var reserveWatchAt: Long,
    /** Telemetry read when the mission was validated. */
    internal val t: Telemetry,
    private val initiallyDocked: Boolean,
    internal val physicalRoutes: TrajectoryPlanner,
    private val resume: MissionCheckpoint?,
    internal val dockFitted: (List<LocalObstacle>) -> List<LocalObstacle>,
    private val edges: List<SimEdge>,
) {
    // Host members used here (forwarders keep the moved code unchanged).
    internal fun update(block: (RobotUi) -> RobotUi) = host.update(block)
    internal fun event(kind: String, text: String, fields: Map<String, Any?> = emptyMap()) = host.event(kind, text, fields)
    private val alerts get() = host.alerts
    internal var bladeHeightRequest
        get() = host.blades.bladeHeightRequest
        set(value) { host.blades.bladeHeightRequest = value }
    internal var bladeMayBeOn
        get() = host.blades.bladeMayBeOn
        set(value) { host.blades.bladeMayBeOn = value }
    internal val calibration get() = host.calibration
    internal val closing get() = host.closing
    internal val commands get() = host.commands
    internal var confirmedHeading: Double?
        get() = host.confirmedHeading
        set(value) { host.confirmedHeading = value }
    internal val devicePrevious get() = host.devicePrevious
    internal val difficulties get() = host.difficulties
    internal val gatewayOutageSince get() = host.gatewayOutageSince
    internal val gatt: RobotLink? get() = host.gatt
    internal val legs get() = host.legs
    internal val log get() = host.log
    internal val obstaclePhotos get() = host.obstaclePhotos
    internal val positionPrevious get() = host.positionPrevious
    internal val queue get() = host.queue
    internal var routeBladeGate: RouteBladeGate?
        get() = host.routeBladeGate
        set(value) { host.routeBladeGate = value }
    internal var routeBypassArmed
        get() = host.routeBypassArmed
        set(value) { host.routeBypassArmed = value }
    internal var routeContact: RouteContact?
        get() = host.routeContact
        set(value) { host.routeContact = value }
    internal val safetyTests get() = host.safetyTests
    internal val signalSurveys get() = host.signalSurveys
    internal val state get() = host.state
    internal val taskHistory get() = host.taskHistory
    internal val workWindowEnding get() = host.workWindowEnding
    // Orchestrator members used here: the route in progress and its saved progress.
    private fun finishCheckpoint(reason: String) = orchestrator.finishCheckpoint(reason)
    internal fun persistCheckpoint(checkpoint: MissionCheckpoint, force: Boolean = false) = orchestrator.persistCheckpoint(checkpoint, force)
    internal var rechargeCycle
        get() = orchestrator.rechargeCycle
        set(value) { orchestrator.rechargeCycle = value }
    internal fun recordMissionProgress(routeIndex: Int, position: Point) = orchestrator.recordMissionProgress(routeIndex, position)
    internal val returnLanes get() = orchestrator.returnLanes
    internal var routeCheckpoint: MissionCheckpoint?
        get() = orchestrator.routeCheckpoint
        set(value) { orchestrator.routeCheckpoint = value }
    internal var routeEdgeBorder: EdgeContact.Border?
        get() = orchestrator.routeEdgeBorder
        set(value) { orchestrator.routeEdgeBorder = value }
    internal val routeEdgeLimits get() = orchestrator.routeEdgeLimits
    internal var routePhysicalRoutes: TrajectoryPlanner?
        get() = orchestrator.routePhysicalRoutes
        set(value) { orchestrator.routePhysicalRoutes = value }
    internal var routePlan: MissionEdges?
        get() = orchestrator.routePlan
        set(value) { orchestrator.routePlan = value }
    internal val routePositioningGrace get() = orchestrator.routePositioningGrace
    internal var routeRidingPositioning
        get() = orchestrator.routeRidingPositioning
        set(value) { orchestrator.routeRidingPositioning = value }
    internal suspend fun runRemoteLeg(link: GatewayLink, spec: LegSpec, path: List<SimEdge>, obstacles: () -> List<LocalObstacle>,
        planned: () -> Set<String>, originOf: (Int) -> Int, navProgress: ((LegProgress) -> Unit)? = null) =
        orchestrator.runRemoteLeg(link, spec, path, obstacles, planned, originOf, navProgress)

    // Height: in the READY state the driver setpoint alone is ignored (firmware 1.30); it is carried
    // by mow_ctrl_by_hand on every range and awaited with the blades running and the robot stopped.
    // Calibration kept from one range to the next for the whole route. Pose predicted at the moment
    // the command takes effect (≈ 0.6 s measured during the debug mowing of 10-10): without this
    // compensation, tracking zigzagged by ±10–20 cm on the stripes and pivoted mid-stripe.
    // Gains already calibrated on this robot (previous mission): more accurate first curves.
    fun newRouteReckoning() = DeadReckoning(commandDelayMs = DeadReckoning.ROUTE_COMMAND_DELAY_MS, calibration = calibration.saved(),
        publishedBehindM = DeadReckoning.PUBLISHED_POINT_BEHIND_M).also { it.slide = difficulties.slideVelocity() }
    var routeReckoning = newRouteReckoning()
    val routeSlideMeter = PivotSlideMeter()
    // Main route, repaired after a discovered obstacle: edges, the original edge of each one
    // (-1: bypass), navigation for the rest (discovered exclusions included).
    var routeEdges = edges
    var routeOrigins: List<Int>? = null
    var missionRoutes = engine.routes
    val discovered = mutableListOf<LocalObstacle>()
    // Presumed obstacles at launch (repeated or recent contacts): checked like the recorded obstacles.
    // Already avoided by the prepared route, they count as planned; otherwise (resume of a mowing
    // prepared before the contact), they trigger a bypass.
    val presumedObstacles = dockFitted(if (state.value.difficulties.avoidPresumed) state.value.difficulties.presumed else emptyList())
    val plannedObstacles = (state.value.obstacles.map { it.id } + presumedObstacles.filter { o ->
        FollowObstacleGuard.keptOut(o, edges.filterNot { it.escape }.map { it.a to it.b })
    }.map { it.id }).toMutableSet()
    var bypassCount = 0
    // Base safety zone: drift tolerated on the return only if it is known.
    val routeBaseZone = engine.routes.baseSafety?.let { (station,_,radius) -> ReturnDrift.BaseZone(station,radius) }
    // Pivot slip on slopes, tracked from one range to the next (same rule as the gateway).
    val routeSlide = PivotSlide()
    val speedCaps = PathSpeedCaps { missionRoutes.speedZones }
    fun routeStatus(phase: RoutePhase, message: String) {
        update { it.copy(robotRoute=it.robotRoute.copy(phase=phase,status=message)) }
        event("robot_route_phase",message,mapOf("phase" to phase.name))
    }
    /** Fresh robot state; [contactLatch]: right after a contact, the collision lock (25) is accepted ([CollisionLatch]). */
    fun freshState(requirePosition: Boolean = true, charging: Boolean = false, contactLatch: Boolean = false): Telemetry {
        val now = SystemClock.elapsedRealtime()
        check(state.value.ready && !closing && log.healthy && queue.size <= 4) { tr("BLE interrupted or queue saturated", "BLE interrompu ou file saturée") }
        val live = state.value.telemetry
        NavSafety.tickFailure(now-devicePrevious,live.battery,host.guardSensors(live.sensorStatus),false,
            if (charging) -1 else RouteRecharge.RESERVE_PERCENT)?.let { error(it) }
        check(SelfCheck.nominal(live.selfCheck) || (contactLatch && CollisionLatch.latched(live.selfCheck))) { tr("Robot protection active", "Protection robot active") }
        check(live.robotState in listOf(11, 15, 20, 39)) {
            tr("Robot state incompatible with the station (state ${live.robotState})", "État robot incompatible avec la station (état ${live.robotState})")
        }
        if (requirePosition) NavSafety.automaticPositionFailure(now-positionPrevious,live.x,live.y)?.let { error(it) }
        return live
    }
    /** [contactLatch]: right after a contact, the collision lock (25) is accepted ([CollisionLatch]); it only
     * clears once the robot has moved away from the object, through the back-off that follows this stop. */
    suspend fun bladesOff(contactLatch: Boolean = false) {
        host.purgeQueuedCommands(); host.send(commands.stop(), "ROUTE_RECHARGE_STOP")
        val stopAt = SystemClock.elapsedRealtime()
        val gate = RouteBladeGate.unique("ROUTE_RECHARGE_OFF",false)
        routeBladeGate = gate
        host.send(commands.manualBlades(false,heightMm),gate.label)
        val deadline = SystemClock.elapsedRealtime()+5000
        while (true) {
            val live = state.value.telemetry
            check(state.value.ready && !closing && log.healthy && SystemClock.elapsedRealtime()<deadline) { tr("Blade stop not confirmed", "Arrêt des lames non confirmé") }
            check(SystemClock.elapsedRealtime()-devicePrevious in 0..2000) { tr("Robot state stale", "État robot périmé") }
            if (gate.confirmed(devicePrevious,((live.sensorStatus ?: -1) shr 9) and 7)) break
            delay(200)
        }
        bladeMayBeOn=false
        // Two positions published after the STOP takes effect (1 Hz, delay ≈ 0.6 s), stationary,
        // before storing the resume point.
        if (state.value.telemetry.chargeState !in setOf(1,2)) {
            val stopped = StopConfirmation(stopAt)
            while (true) {
                val live = freshState(contactLatch=contactLatch)
                val result = stopped.observe(SystemClock.elapsedRealtime(),positionPrevious,Point(requireNotNull(live.x),requireNotNull(live.y)))
                if (result == true) break
                check(result == null) {
                    tr("Physical stop not confirmed (%.0f cm between two positions after the STOP)", "Arrêt physique non confirmé (%.0f cm entre deux positions après le STOP)")
                        .format(stopped.lastMoveM * 100)
                }
                delay(100)
            }
            event(
                "route_stop_confirmed",
                tr("Physical stop confirmed by two positions", "Arrêt physique confirmé par deux positions"),
                mapOf("waitMs" to SystemClock.elapsedRealtime() - stopAt),
            )
        }
    }
    /**
     * Obstacle discovered during tracking: STOP and blades OFF confirmed, obstacle estimated at the contact
     * (or added), straight back-off along the trail after a contact, then the remaining route repaired by the
     * mission's navigation (borders, no-go, obstacles, base zone). Returns the resume edge.
     */
    /** Station route in progress ([followStation]): the mission route is not the one being followed. */
    var stationActive=false
    var blockages=0
    val stallRetry=StallRetry()
    var driftRecoveries=0
    var lastDrift: Point?=null
    var driftStreak=0
    var protectionPauses=0
    var lostLegRecoveries=0
    var linkStallRecoveries=0
    suspend fun run() {
        // Contacts at the limit of the task area ([EdgeContact]): drawn border, count and bumper points of the mission.
        routeEdgeBorder = EdgeContact.border(engine.map)
        routeEdgeLimits.clear()
        routeContact = null
        if (initiallyDocked) handleInitialDockDeparture()
        if (intent == RouteIntent.LEAVE_BASE) {
            routeStatus(RoutePhase.COMPLETE, tr("Base exit confirmed · blades OFF", "Sortie de base confirmée · lames OFF"))
            host.requestStop(false, tr("Base exit finished", "Sortie de base terminée"), intentional = true)
            return
        }
        var index = 0
        while (index < routeEdges.size) {
            routeStatus(RoutePhase.FOLLOWING, tr("BLE tracking · ${index + 1}/${routeEdges.size}", "Suivi BLE · ${index + 1}/${routeEdges.size}"))
            val reached = try {
                followAll(routeEdges, index, shown = true, watchBattery = intent == RouteIntent.FOLLOW)
            } catch (encounter: ObstacleEncounter) {
                index = try { avoidObstacle(encounter) } catch (drift: RouteDrift) { recoverDrift(drift) }
                continue
            } catch (drift: RouteDrift) {
                index = recoverDrift(drift); continue
            } catch (pause: RouteProtection) {
                index = pauseForProtection(pause); continue
            } catch (lost: RouteLegLost) {
                index = recoverLostLeg(lost); continue
            } catch (blocked: RouteBlocked) {
                index = stalled(blocked); continue
            }
            if (reached >= routeEdges.size) {
                index = reached
            } else {
                index = reached
                if (workWindowEnding) { handleWorkWindowEnd(); throw WorkWindowEnded() }
                val trigger = evaluateReserveTrigger(index)
                if (canFinishWithoutRecharge(index)) continue
                index = handleRechargeCycle(index, trigger)
            }
        }
        finishRoute()
    }

    private suspend fun handleInitialDockDeparture() {
        if (host.autonomousLegsAvailable()) {
            val surfaces = listOf(missionRoutes.physicalSurface, (routePhysicalRoutes ?: missionRoutes).physicalSurface)
            legs.prefetch(host.viewModelScope, listOf(RobotRoute.heightSegment(routeEdges, 0, heightMm, cutting)), surfaces)
        }
        bladesOff()
        // Leave the base for any route started while charging (mowing, survey, painted-zone or border debug mowing):
        // immediately if the battery is enough, after recharging otherwise.
        val battery = state.value.telemetry.battery
        val waitForCharge = intent == RouteIntent.FOLLOW && !recharge.departureAllowed(battery)
        val departMsg = if (waitForCharge) {
            tr("Battery insufficient: recharge before leaving the base", "Batterie insuffisante : recharge avant la sortie de base")
        } else {
            tr("Leaving the base without waiting for the recharge", "Sortie de base sans attendre la recharge")
        }
        event("route_dock_departure", departMsg, mapOf("battery" to battery, "returnPercent" to recharge.low, "resumePercent" to recharge.high, "intent" to intent.name))
        rechargeCycle = intent == RouteIntent.FOLLOW
        chargeAndDepart(waitForCharge = waitForCharge, restNeed = if (waitForCharge) restNeed(0, engine.base.distance(engine.baseApproach)) else null)
        rechargeCycle = false
    }

    private fun evaluateReserveTrigger(index: Int): String {
        val battery = state.value.telemetry.battery
        val reserveReturn = lowWatch == recharge.low && battery != null && battery > recharge.low
        val trigger = if (reserveReturn) tr("Return reserve ($reserveWatch %)", "Réserve de retour ($reserveWatch %)")
        else tr("Low threshold ${recharge.low} %", "Seuil bas ${recharge.low} %")
        if (reserveReturn) {
            event(
                "route_return_reserve",
                tr(
                    "Battery near the return cost plus the reserve: return decision above the low threshold",
                    "Batterie proche du coût du retour plus la réserve : décision de retour au-dessus du seuil bas",
                ),
                mapOf(
                    "battery" to battery, "watchPercent" to reserveWatch, "reservePercent" to returnReserve,
                    "lowPercent" to recharge.low, "detour" to returnDetour, "edge" to index,
                ),
            )
        }
        return trigger
    }

    private fun canFinishWithoutRecharge(index: Int): Boolean {
        val battery = state.value.telemetry.battery
        val need = if (lowWatch == recharge.low) restNeed(index, 0.0) else null
        if (battery != null && need != null && FinishPolicy.finishWithoutRecharge(battery.toDouble(), need)) {
            lowWatch = FinishPolicy.ARRIVAL_FLOOR_PERCENT
            update { it.copy(robotRoute = it.robotRoute.copy(lowWatch = lowWatch)) }
            event(
                "route_finish_below_low",
                tr("Low threshold: battery sufficient to finish the mowing then return", "Seuil bas : batterie suffisante pour finir la tonte puis rentrer"),
                mapOf("battery" to battery, "neededPercent" to need, "edge" to index, "floorPercent" to lowWatch),
            )
            routeStatus(
                RoutePhase.FOLLOWING,
                tr(
                    "Low threshold ${recharge.low} %%: battery sufficient to finish (≈ %.0f %% needed) · emergency return at %d %%",
                    "Seuil bas ${recharge.low} %% : batterie suffisante pour finir (≈ %.0f %% nécessaires) · retour d'urgence à %d %%",
                ).format(need, lowWatch),
            )
            return true
        }
        if (need != null) {
            event(
                "route_finish_refused",
                tr("Low threshold: battery insufficient to finish, returning to recharge", "Seuil bas : batterie insuffisante pour finir, retour en recharge"),
                mapOf("battery" to battery, "neededPercent" to need, "edge" to index),
            )
        }
        return false
    }

    private suspend fun finishRoute() {
        finishCheckpoint(tr("Mowing finished: all edges covered", "Tonte terminée : toutes les arêtes parcourues"))
        routeStatus(RoutePhase.RETURNING, tr("End of the route · final docking", "Fin du trajet · accostage final"))
        dock()
        taskHistory.historyEnd(tr("Mowing finished · charging contact confirmed", "Tonte terminée · contact de charge confirmé"), completed = true)
        val completeStatus = if (intent == RouteIntent.RETURN_TO_BASE) {
            tr("Return to base · charging contact confirmed", "Retour à la base · contact de charge confirmé")
        } else {
            tr("Mowing finished · charging contact confirmed", "Tonte terminée · contact de charge confirmé")
        }
        routeStatus(RoutePhase.COMPLETE, completeStatus)
        host.requestStop(false, tr("Route finished — on the base, charging contact confirmed", "Trajet terminé — sur la base, contact de charge confirmé"), intentional = true)
    }

    private suspend fun handleWorkWindowEnd() {
        // End of the working hours: return with blades OFF along the same route as for recharging, docking, end of
        // mission (progress kept: the mowing resumes from the interrupted point).
        bladesOff()
        val live = freshState()
        val saved = Point(requireNotNull(live.x), requireNotNull(live.y))
        val windowStatus = alerts.stopReturnStatus()
        routeStatus(RoutePhase.RETURNING, windowStatus)
        val paths = withContext(Dispatchers.Default) {
            RobotRoute.rechargePaths(engine, saved, requireNotNull(live.heading), missionRoutes, returnLanes)
        }
        if (paths.returning.isNotEmpty()) followStation(paths.returning, RoutePhase.RETURNING, windowStatus)
        dock()
    }

    private suspend fun handleRechargeCycle(index: Int, trigger: String): Int {
        lowWatch = recharge.low
        update { it.copy(robotRoute = it.robotRoute.copy(lowWatch = null)) }
        bladesOff()
        val live = freshState()
        val saved = Point(requireNotNull(live.x), requireNotNull(live.y))
        val savedHeading = requireNotNull(live.heading)
        val returningStatus = tr("$trigger · BLE return · blades OFF", "$trigger · retour BLE · lames OFF")
        routeStatus(RoutePhase.RETURNING, returningStatus)
        rechargeCycle = true
        update { it.copy(robotRoute = it.robotRoute.copy(rechargeCycles = it.robotRoute.rechargeCycles + 1)) }
        routeCheckpoint?.let { checkpoint ->
            routeCheckpoint = checkpoint.copy(rechargeCycles = checkpoint.rechargeCycles + 1).also { persistCheckpoint(it, force = true) }
        }
        val paths = withContext(Dispatchers.Default) {
            RobotRoute.rechargePaths(engine, saved, savedHeading, missionRoutes, returnLanes)
        }
        if (paths.returning.isNotEmpty()) followStation(paths.returning, RoutePhase.RETURNING, returningStatus)
        dock()
        // Remainder from the base: exit, link to the interrupted point, remaining mowing and final return.
        chargeAndDepart(restNeed = restNeed(index, paths.resuming.sumOf { it.meters } + engine.base.distance(engine.baseApproach)))
        rechargeCycle = false
        // Docking, charging and leaving the base happen outside tracking: the pose estimate from before the return
        // (last position, setpoints, fused heading) no longer holds. Calibration kept.
        routeReckoning = newRouteReckoning()
        event("route_reckoning_reset", tr("Pose estimate reset after the recharge (calibration kept)", "Estimation de pose réinitialisée après la recharge (étalonnage conservé)"))
        // Shortest resume from the real pose in front of the base, normal route speed;
        // link prepared before the return if the recomputation fails.
        val out = freshState()
        val outPose = Point(requireNotNull(out.x), requireNotNull(out.y))
        val outHeading = requireNotNull(out.heading)
        // Smart resume: rather than going back to the interrupted point, the remainder may start with the block
        // that minimises the total transit from here back to the base, the interrupted cell finished later ([SmartResume]).
        val routesNow = missionRoutes
        val smart = routeCheckpoint?.let { checkpoint ->
            withContext(Dispatchers.Default) {
                runCatching {
                    val dockOut = (engine.dockEntryHeading + 180.0) % 360.0
                    SmartResume.afterRecharge(engine.edges, checkpoint, outPose, outHeading, engine.baseApproach, dockOut, SmartResume.linkMeters(routesNow))
                }.getOrNull()
            }
        }
        if (smart != null && replanMission(smart.checkpoint, outPose, outHeading)) {
            event(
                "route_smart_resume",
                tr("Resume after recharge reordered: shortest transit", "Reprise après recharge réordonnée : transit le plus court"),
                mapOf(
                    "defaultTransitM" to smart.defaultTransitM, "transitM" to smart.transitM,
                    "entryX" to smart.entry.x, "entryY" to smart.entry.y,
                    "interruptedX" to saved.x, "interruptedY" to saved.y, "portions" to 1 + smart.checkpoint.deferred.size,
                ),
            )
            routeStatus(
                RoutePhase.RESUMING,
                tr(
                    "Smart resume after recharge: %.0f m of transit saved, interrupted point mowed later",
                    "Reprise intelligente après recharge : %.0f m de transit économisés, point interrompu tondu plus tard",
                ).format(smart.savedM),
            )
            return 0
        }
        val resuming = withContext(Dispatchers.Default) {
            runCatching { RobotRoute.departure(missionRoutes, routePhysicalRoutes, outPose, outHeading, saved, savedHeading) }.getOrNull()
        } ?: paths.resuming
        event(
            "route_resume_path",
            tr("Resume link towards the interrupted point", "Raccord de reprise vers le point interrompu"),
            mapOf("meters" to resuming.sumOf { it.meters }, "recomputed" to (resuming !== paths.resuming)),
        )
        if (resuming.isNotEmpty()) {
            followStation(
                resuming,
                RoutePhase.RESUMING,
                tr("Shortest resume towards the interrupted point", "Reprise au plus court vers le point interrompu"),
                lastArrivalM = 0.05,
            )
        }
        val resumed = freshState()
        val nextIndex = RobotRoute.resumeIndex(routeEdges, index, Point(requireNotNull(resumed.x), requireNotNull(resumed.y)), engine.baseApproach)
        routeStatus(
            RoutePhase.RESUMING,
            tr(
                "Resuming at the interrupted point · segment ${minOf(nextIndex + 1, routeEdges.size)}",
                "Reprise au point interrompu · segment ${minOf(nextIndex + 1, routeEdges.size)}",
            ),
        )
        return nextIndex
    }
}

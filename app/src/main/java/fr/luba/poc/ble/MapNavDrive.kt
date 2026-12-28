package fr.luba.poc.ble

import android.os.SystemClock
import fr.luba.poc.Clock
import fr.luba.poc.autonomy.LegFrames
import fr.luba.poc.autonomy.LegObstacle
import fr.luba.poc.autonomy.LegSpec
import fr.luba.poc.autonomy.RemoteLegs
import fr.luba.poc.diagnostics.*
import fr.luba.poc.gateway.GatewayLink
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.*
import fr.luba.poc.obstacles.*
import fr.luba.poc.planning.RoutePlanning
import fr.luba.poc.protocol.*
import fr.luba.poc.simulation.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Drive of a move prepared by [NavigationRunner.startMapNavigation]: straight exit from the base, tracking of the plan
 * point by point (from here or by the gateway), blade ranges of the cutting test, recoveries after a deviation,
 * repairs after an obstacle or a contact, until the end of the plan or an abort ([RobotBle.NavAbort]).
 *
 * Moved out of [NavigationRunner], which keeps the start, the results and the end of the move: the forwarders below
 * list what the drive reads from the host and from the runner.
 */
internal class MapNavDrive(private val host: RobotBle, private val runner: NavigationRunner) {
    // Host members used here (forwarders keep the moved code unchanged).
    private fun update(block: (RobotUi) -> RobotUi) = host.update(block)
    private fun event(kind: String, text: String, fields: Map<String, Any?> = emptyMap()) = host.event(kind, text, fields)
    private val calibration get() = host.calibration
    private val closing get() = host.closing
    private val commands get() = host.commands
    private val devicePrevious get() = host.devicePrevious
    private val difficulties get() = host.difficulties
    private val gatt get() = host.gatt
    private val legs get() = host.legs
    private var localIncidentPending
        get() = host.localIncidentPending
        set(value) { host.localIncidentPending = value }
    private val log get() = host.log
    private val obstaclePhotos get() = host.obstaclePhotos
    private val positionPrevious get() = host.positionPrevious
    private val queue get() = host.queue
    private var routeBladeGate: RouteBladeGate?
        get() = host.routeBladeGate
        set(value) { host.routeBladeGate = value }
    private val state get() = host.state
    // Runner members used here: the move in progress.
    private fun finishNav(outcome: String, detail: String) = runner.finishNav(outcome, detail)
    private fun recordNavSegment(index: Int, title: String, outcome: String, durationMs: Long, detail: String) =
        runner.recordNavSegment(index, title, outcome, durationMs, detail)
    private val navAccesses get() = runner.navAccesses
    private val navBase get() = runner.navBase
    private var navBumperMode
        get() = runner.navBumperMode
        set(value) { runner.navBumperMode = value }
    private val navConfig get() = runner.navConfig
    private var navContact: RouteContact?
        get() = runner.navContact
        set(value) { runner.navContact = value }
    private var navContactObstacle: String?
        get() = runner.navContactObstacle
        set(value) { runner.navContactObstacle = value }
    private val navCourse get() = runner.navCourse
    private val navCourseFar get() = runner.navCourseFar
    private val navCourseHome get() = runner.navCourseHome
    private var navMapPlan: MapNavPlan?
        get() = runner.navMapPlan
        set(value) { runner.navMapPlan = value }
    private var navPlanObstacles: Set<LocalObstacle>
        get() = runner.navPlanObstacles
        set(value) { runner.navPlanObstacles = value }
    private val navStart get() = runner.navStart
    private val navStarted get() = runner.navStarted
    private val navTestId get() = runner.navTestId

    /** Heading gap confirmed at the end of the last drive to a point that reached its end ([NavConfig.keepHeading]). */
    private var navHeadingMemory: NavHeadingMemory? = null

    /** Fresh state during a straight exit from the base: charging states accepted, as for routes. */
    private fun navExitState(): Telemetry {
        if (!log.healthy || !state.value.ready || closing) throw RobotBle.NavAbort(tr("BLE / log unavailable", "BLE / journal indisponible"))
        check(queue.size <= 4) { tr("BLE interrupted or queue saturated", "BLE interrompu ou file saturée") }
        val now = SystemClock.elapsedRealtime()
        val live = state.value.telemetry
        val tickAge = if (devicePrevious == 0L) null else now - devicePrevious
        NavSafety.tickFailure(tickAge, live.battery, host.guardSensors(live.sensorStatus), false, -1)?.let { throw RobotBle.NavAbort(it) }
        if (!SelfCheck.nominal(live.selfCheck)) throw RobotBle.NavAbort(tr("Robot protection active", "Protection robot active"))
        if (live.robotState !in listOf(11, 15, 20, 39)) {
            throw RobotBle.NavAbort(
                tr(
                    "Robot state incompatible with the station (state ${live.robotState})",
                    "État robot incompatible avec la station (état ${live.robotState})",
                ),
            )
        }
        NavSafety.automaticPositionFailure(if (positionPrevious == 0L) null else now - positionPrevious, live.x, live.y)?.let { throw RobotBle.NavAbort(it) }
        return live
    }

    /**
     * Move started on the base (or inside its safety zone): slow straight exit to the link point ([DockExitRunner.straightDockExit],
     * same exit as routes), blades OFF, before any pivot; the path then starts from the link point.
     */
    private suspend fun navDockExit(config: NavConfig, exit: BaseDeparture.Exit) {
        val base = requireNotNull(navBase) { tr("Base unknown", "Base inconnue") }
        val began = SystemClock.elapsedRealtime()
        update {
            it.copy(
                navTest = it.navTest.copy(
                    status = tr("Leaving the base in a straight line, slowly · blades OFF", "Sortie de base en ligne droite, lentement · lames OFF"),
                ),
            )
        }
        host.purgeQueuedCommands(); host.send(commands.stop(), "NAV_DOCK_EXIT_PREPARE")
        val routes = PointPlanner.stationRoutes(
            state.value.robotMap, state.value.obstacles, base, navAccesses, state.value.robotProfile.envelope,
        )
        val result = try {
            host.dockExit.straightDockExit(exit.base, exit.approach, routes, config.heightMm, RouteRecharge.RESERVE_PERCENT,
                obstacles = { state.value.obstacles }, live = { navExitState() }, onPosition = {},
                onGateway = { update { it.copy(navTest = it.navTest.copy(status = tr("Leaving the base in a straight line, slowly · blades OFF · run by the gateway",
                    "Sortie de base en ligne droite, lentement · lames OFF · exécutée par la passerelle"))) } },
                stopLabel = "NAV_DOCK_EXIT", navProgress = {})
        } catch (abort: RobotBle.NavAbort) { throw abort }
        catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { throw RobotBle.NavAbort(tr("Base exit interrupted: ${error.message}", "Sortie de base interrompue : ${error.message}")) }
        update { it.copy(navTest = it.navTest.copy(plannedExit = emptyList())) }
        event("nav_dock_exit", tr("Slow straight exit to the link point before the move", "Sortie rectiligne lente jusqu'au point de liaison avant le déplacement"),
            mapOf("testId" to navTestId, "durationMs" to SystemClock.elapsedRealtime() - began, "viaGateway" to result.viaGateway,
                "headingJumpDeg" to result.headingJump, "fromX" to exit.from.x, "fromY" to exit.from.y, "approachX" to exit.approach.x, "approachY" to exit.approach.y))
    }

    /** Drives [initialPlan] to its end, or until an abort ([RobotBle.NavAbort]) or a failure: steps of [MapNavRun]. */
    suspend fun runMapNavTest(config: NavConfig, initialPlan: MapNavPlan) {
        val run = MapNavRun(config, initialPlan)
        try {
            run.drive()
        } catch (abort: RobotBle.NavAbort) { finishNav("ABORTED",abort.motif) }
        catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { finishNav("FAILED",error.message ?: tr("Map navigation error", "Erreur navigation carte")) }
    }

    /**
     * One drive of a plan, built by [runMapNavTest]: its fields are the drive state shared by the steps (current plan and
     * point, recoveries and repairs, dead reckoning). A range of the plan driven from here is a [MapNavRange].
     */
    internal inner class MapNavRun(internal val config: NavConfig, initialPlan: MapNavPlan) {
        var plan = initialPlan
        // Kept after a recovery (new path from the actual position, built without the flag).
        val alignAtStart = initialPlan.alignAtStart
        var index = 1
        var repairs = 0
        var recoveries = 0
        // Fused heading kept from one replanning to the next (offset between published heading and travelled direction).
        // Navigation test: pose predicted at the moment the command takes effect (BLE + firmware delay).
        val reckoning = DeadReckoning(commandDelayMs = DeadReckoning.NAV_COMMAND_DELAY_MS, calibration = calibration.saved(),
            publishedBehindM = DeadReckoning.PUBLISHED_POINT_BEHIND_M).also { it.slide = difficulties.slideVelocity() }

        init {
            // Chained drive (sync with the Mammotion app): heading gap of the previous drive taken over when the robot has not
            // moved since and it was measured over a long enough straight line. Confirmed again over 15 cm of the short link
            // before the outline, it was off by 10° once in ten draws of the bench (1 cm of RTK noise), and the outline then
            // drifted into the element ([MapSyncSweepTest]).
            val remembered = navHeadingMemory.also { navHeadingMemory = null }
            if (config.keepHeading && remembered != null) {
                val t = state.value.telemetry
                val reason = remembered.refusal(SystemClock.elapsedRealtime(), t.x?.let { x -> t.y?.let { y -> Point(x, y) } }, t.heading)
                if (reason == null) reckoning.inheritHeading(remembered.offset, remembered.supportM)
                event(
                    "nav_heading_kept",
                    if (reason == null) tr("Heading gap of the previous drive kept", "Écart de cap du trajet précédent conservé")
                    else tr("Heading confirmed again: $reason", "Cap reconfirmé : $reason"),
                    mapOf("testId" to navTestId, "offset" to remembered.offset, "supportM" to remembered.supportM, "kept" to (reason == null)),
                )
            }
        }

        val navSlideMeter = PivotSlideMeter()
        var fixAt = 0L
        var recovery: String? = null

        suspend fun drive() {
            // Robot on its base: slow straight exit to the link point before anything else (no pivot near the station).
            plan.departure?.let { exit -> navDockExit(config, exit); plan = plan.copy(departure = null); navMapPlan = plan }
            // Manual mode (state 20) carries the height: in the READY state the setpoint alone is ignored.
            // Recorded outline: the manual mode would end the recording; the recording state is checked instead.
            if (config.tracing) confirmDrawState(config) else enterNavBumperMode(config)
            if (config.tonte && !state.value.robotProfile.fixedCutHeight) navSetHeight(config.heightMm)
            while (index < plan.points.size) {
                // Blades running: no automatic bypass, the test stops and cuts the blades.
                if (config.tonte && localIncidentPending) {
                    throw RobotBle.NavAbort(
                        tr(
                            "Obstacle or contact during the cutting test: stopped, blades cut",
                            "Obstacle ou contact pendant l'essai de coupe : arrêt, lames coupées",
                        ),
                    )
                }
                recovery?.let { reason -> recover(reason) }
                if (localIncidentPending) repairAfterIncident()
                // New path from a position inside the base safety zone: straight exit to the link point first.
                plan.departure?.let { exit -> navDockExit(config, exit); plan = plan.copy(departure = null); navMapPlan = plan; index = 1 }
                // Gateway mounted on the robot: tracked there (followByGateway); a drive too large for it is tracked from here.
                if (!config.tonte && !config.tracing && plan.physicalGuard && plan.routes != null && host.autonomousLegsAvailable() &&
                    followByGateway()) continue
                followRange()
            }
            finish()
        }

        /** Recovery after a deviation or an envelope guard: STOP, fresh still position, new path from the actual position. */
        suspend fun recover(reason: String) {
            // Recorded outline: a new path would be drawn into the element; stop instead.
            if (config.tracing) throw RobotBle.NavAbort(tr("$reason: outline left, recording abandoned", "$reason : contour quitté, enregistrement abandonné"))
            // Recovery: STOP, fresh still position, new path from the actual position.
            recovery = null
            if (++recoveries > MAX_NAV_RECOVERIES) {
                throw RobotBle.NavAbort(
                    tr(
                        "$reason; $MAX_NAV_RECOVERIES recoveries already attempted",
                        "$reason ; $MAX_NAV_RECOVERIES rattrapages déjà tentés",
                    ),
                )
            }
            host.purgeQueuedCommands(); host.send(commands.stop(), "NAV_RECOVERY_STOP")
            reckoning.sent(SystemClock.elapsedRealtime(), 0, 0)
            update { it.copy(navTest = it.navTest.copy(status = tr("Recovery $recoveries/$MAX_NAV_RECOVERIES: $reason", "Rattrapage $recoveries/$MAX_NAV_RECOVERIES : $reason"))) }
            val stoppedAt = positionPrevious
            delay(1300)
            navTick(config, null)
            val t = state.value.telemetry
            if (positionPrevious <= stoppedAt || t.x == null || t.y == null) {
                throw RobotBle.NavAbort(tr("$reason; no fresh position after STOP", "$reason ; position fraîche absente après STOP"))
            }
            val here = Point(t.x, t.y)
            plan = try {
                val course = navCourse
                // Bypass: still head for the opposite side if it was not reached, then come back.
                if (course != null) ObstacleCoursePlanner.plan(state.value.robotMap, here, requireNotNull(navCourseFar), requireNotNull(navCourseHome),
                    state.value.obstacles, includeFar = plan.labels.drop(index).contains(ObstacleCourse.FAR_LABEL))
                else RoutePlanning.point(state.value.robotMap, here, plan.points.last(), state.value.obstacles,
                    offMap = config.pointDestination, base = navBase, charging = t.chargeState in setOf(1,2), accesses = navAccesses)
            } catch (e: Exception) {
                throw RobotBle.NavAbort(
                    tr(
                        "$reason; no safe path from the position reached (${e.message})",
                        "$reason ; aucun chemin sûr depuis la position atteinte (${e.message})",
                    ),
                )
            }
            navPlanObstacles = state.value.obstacles.toSet()
            index = 1
            navMapPlan = plan
            update {
                it.copy(
                    navTest = it.navTest.copy(
                        planned = plan.points,
                        plannedOffMap = plan.offMap,
                        segmentCount = plan.points.size - 1,
                        status = tr(
                            "Recovery $recoveries/$MAX_NAV_RECOVERIES: new path from the actual position",
                            "Rattrapage $recoveries/$MAX_NAV_RECOVERIES : nouveau chemin depuis la position réelle",
                        ),
                    ),
                )
            }
            event("nav_recovery", reason, mapOf("recovery" to recoveries, "x" to here.x, "y" to here.y,
                "headingOffset" to reckoning.headingOffset, "headingConfirmed" to reckoning.headingConfirmed,
                "points" to plan.points.map { mapOf("x" to it.x, "y" to it.y) }))
        }

        /** Obstacle or contact: physical stop confirmed, then a back-off and a new path, or a local repair of the plan. */
        suspend fun repairAfterIncident() {
            localIncidentPending = false
            if (config.tracing) {
                throw RobotBle.NavAbort(
                    tr(
                        "Obstacle or contact on the outline: stopped, no bypass while recording",
                        "Obstacle ou contact sur le contour : arrêt, pas de contournement pendant un enregistrement",
                    ),
                )
            }
            if (++repairs > 3) throw RobotBle.NavAbort(tr("Three repairs: stop maintained, correct the map", "Trois réparations : arrêt maintenu, corriger la carte"))
            // New telemetry required after STOP: two still positions published after it takes effect
            // (1 Hz, delay ≈ 0.6 s); no resume on the old report.
            val stopped = StopConfirmation(SystemClock.elapsedRealtime(), DeadReckoning.NAV_COMMAND_DELAY_MS)
            var t = state.value.telemetry
            while (true) {
                navTick(config, if (plan.physicalGuard) null else plan.zone)
                t = state.value.telemetry
                val result = if (t.x == null || t.y == null) false else stopped.observe(SystemClock.elapsedRealtime(), positionPrevious, Point(t.x,t.y))
                if (result == true) break
                if (result == false) {
                    throw RobotBle.NavAbort(
                        tr(
                            "Physical stop not confirmed by the positions: resume refused",
                            "Arrêt physique non confirmé par les positions : reprise refusée",
                        ),
                    )
                }
                delay(100)
            }
            val here = Point(requireNotNull(t.x), requireNotNull(t.y))
            val contact = navContact
            navContact = null
            plan = if (contact != null) {
                // Contact while driving to a point: back-off along the trail, then a path recomputed around
                // the saved obstacle (same navigation as mowing: borders, no-go zones, obstacles).
                // Obstacle created at contact: moved in front of the stopped position (two still positions), as
                // during mowing. Estimated from the last published position (1 Hz), it could overlap the chassis
                // stopped 10 to 20 cm further on: no back-off possible, drive stopped (end-to-end bench).
                navContactObstacle?.let { id -> state.value.obstacles.firstOrNull { it.id == id } }?.let { touched ->
                    val center = TeachObstacle.estimateCenter(TeachContact(here.x, here.y, contact.heading, Clock.now()), touched.radiusM)
                    host.saveObstacle(touched.copy(x = center.x, y = center.y))
                }
                navContactObstacle = null
                val obstacles = state.value.obstacles
                val trail = state.value.navTest.trail.map { Point(it.x, it.y) }.takeLast(400)
                // Contact beyond the map: back-off along the corridor of the trace driven there.
                val profile = state.value.robotProfile
                val physical = if (config.pointDestination) {
                    RoutePlanning.backOffPhysical(state.value.robotMap, obstacles, here, trail, envelope = profile.envelope)
                } else {
                    RoutePlanning.physical(state.value.robotMap, obstacles, robot = profile.envelope)
                }
                val destination = plan.points.last()
                val options = withContext(Dispatchers.Default) {
                    ObstacleBypass.backOffCandidates(physical, here, contact.heading, trail).mapNotNull { q ->
                        runCatching {
                            q to RoutePlanning.point(
                                state.value.robotMap, q, destination, obstacles,
                                offMap = config.pointDestination, base = navBase, accesses = navAccesses,
                                robot = profile.envelope, lateralLimitM = TrackingTolerance.dockExitLateralM(profile),
                            )
                        }.getOrNull()
                    }
                }
                val (back, next) = options.firstOrNull { (q, p) -> p.routes?.supportsPivot(q) == true } ?: options.firstOrNull()
                    ?: throw RobotBle.NavAbort(
                        tr(
                            "Bumper contact: no back-off along the trail and no safe path to the destination, stop maintained",
                            "Contact bumper : aucun recul sur la trace ni chemin sûr vers la destination, arrêt maintenu",
                        ),
                    )
                val backStatus = tr("Contact: %.0f cm back-off in a straight line", "Contact : recul de %.0f cm en ligne droite")
                    .format(back.distance(here) * 100)
                update { it.copy(navTest = it.navTest.copy(status = backStatus)) }
                try {
                    host.safetyTests.reverseStraight(here, back, contact.heading, physical, config.heightMm, "NAV", afterContact = true)
                    update { it.copy(navTest = it.navTest.copy(status = tr("Obstacle photo · robot still, blades OFF", "Photo de l'obstacle · robot immobile, lames OFF"))) }
                    obstaclePhotos.holdForObstaclePhoto("NAV", config.heightMm)
                    host.safetyTests.awaitCollisionLatchCleared("NAV", config.heightMm)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: IllegalStateException) {
                    throw RobotBle.NavAbort(error.message ?: tr("Back-off interrupted", "Recul interrompu"))
                }
                event("nav_obstacle_bypass", tr("Path recomputed around the obstacle hit", "Chemin recalculé autour de l'obstacle touché"), mapOf("backOffM" to back.distance(here),
                    "points" to next.points.map { mapOf("x" to it.x, "y" to it.y) }))
                next
            } else LocalReplanner.repair(plan, here, index, state.value.obstacles)
            navPlanObstacles = state.value.obstacles.toSet()
            index = 1
            navMapPlan = plan
            update {
                it.copy(
                    navTest = it.navTest.copy(
                        planned = plan.points,
                        plannedOffMap = plan.offMap,
                        segmentCount = plan.points.size - 1,
                        status = if (contact != null) {
                            tr("Obstacle bypassed: new path from the back-off", "Obstacle contourné : nouveau chemin depuis le recul")
                        } else {
                            tr("Safe local bypass computed", "Contournement local sûr calculé")
                        },
                    ),
                )
            }
            if (contact == null) event("nav_local_replan", tr("Local link computed", "Raccord local calculé"), mapOf("windowM" to LocalReplanner.WINDOW_M,
                "points" to plan.points.map { mapOf("x" to it.x, "y" to it.y) }))
        }

        /**
         * Gateway mounted on the robot: same tracking as mowing (LegRunner, over Bluetooth on the robot), without depending
         * on Wi-Fi for each setpoint. Contact, added obstacle and deviation are still handled here as before. Recorded
         * outline: tracked from here (the gateway tracking enters the manual mode). Returns false when the drive is too
         * large for the gateway, to track it from here.
         */
        suspend fun followByGateway(): Boolean {
            val outcome = try {
                followNavRemote(plan, index) { target ->
                    // Points passed: result recorded as with tracking from here.
                    while (index < target) {
                        recordNavSegment(
                            index,
                            plan.labels[index],
                            "PASS",
                            SystemClock.elapsedRealtime() - navStarted,
                            tr("Point passed (tracked by the gateway)", "Point franchi (suivi par la passerelle)"),
                        )
                        index++
                    }
                }
            }
                catch (encounter: ObstacleEncounter) {
                    val contact = encounter.contact
                    if (contact != null) {
                        // Contact seen by the gateway (Wi-Fi down: never reported here): obstacle saved at the stop.
                        if (!localIncidentPending) host.recovery.captureLocalIncident(contact.code)
                        if (navContact == null) navContact = contact
                    }
                    localIncidentPending = true
                    if (!state.value.navTest.running) throw RobotBle.NavAbort(tr("${encounter.message}: stop maintained", "${encounter.message} : arrêt maintenu"))
                    return true
                }
                catch (cancel: CancellationException) { throw cancel } catch (failure: IllegalStateException) {
                    val reason = failure.message ?: tr("Tracking interrupted by the gateway", "Suivi interrompu par la passerelle")
                    // Deviation or envelope: same recovery as tracking from here (STOP, new path from the actual position).
                    if (RemoteNavOutcome.recoverable(reason)) { recovery = reason; return true }
                    throw RobotBle.NavAbort(reason)
                }
            if (outcome == null) {
                event("gateway_leg_fallback", tr("Drive too large for the gateway: tracked from here", "Déplacement trop volumineux pour la passerelle : suivi d'ici"))
                return false
            }
            val now = SystemClock.elapsedRealtime()
            while (index < plan.points.size) {
                recordNavSegment(index, plan.labels[index], "PASS", now-navStarted, tr("Point reached (tracked by the gateway)", "Point atteint (suivi par la passerelle)"))
                index++
            }
            return true
        }

        /** One range driven from here; the next one starts at its end, unless an incident or a recovery comes first. */
        suspend fun followRange() {
            val range = MapNavRange(host, runner, this@MapNavDrive, this)
            val finished = range.follow()
            if (localIncidentPending || recovery != null) return
            host.purgeQueuedCommands(); host.send(commands.stop(), "NAV_MAP_END_STOP")
            if (finished) index = range.endPoint + 1
        }

        /** End of the plan: heading gap kept for a chained drive, result recorded. */
        fun finish() {
            val end = state.value.telemetry
            navHeadingMemory = if (reckoning.headingConfirmed && end.x != null && end.y != null && end.heading?.isFinite() == true)
                NavHeadingMemory(reckoning.headingOffset, reckoning.headingSupportM, SystemClock.elapsedRealtime(), Point(end.x, end.y), end.heading) else null
            finishNav("PASS",(if (config.pointDestination) tr("Point reached, blades OFF · %.2f m observed", "Point atteint, lames OFF · %.2f m observés")
                else if (config.tonte) tr("Cutting test finished · %.2f m observed · blade stop requested", "Essai de coupe terminé · %.2f m observés · arrêt des lames demandé")
                else tr("Map route finished · %.2f m observed", "Parcours sur carte terminé · %.2f m observés")).format(state.value.navTest.observedMeters))
        }
    }

    /**
     * Move to a point tracked by the gateway: route, physical surface and obstacles sent once, tracked by
     * [fr.luba.poc.autonomy.LegRunner] from point [fromPoint]. Returns the number of edges (route finished), or null if
     * the tracking is too large for one frame (tracked from here). Throws [ObstacleEncounter] or a safety-stop error.
     */
    private suspend fun followNavRemote(plan: MapNavPlan, fromPoint: Int, onPoint: (Int) -> Unit): Int? {
        val link = gatt as? GatewayLink ?: error(tr("No gateway link", "Liaison passerelle absente"))
        val path = plan.points.zipWithNext().map { (a, b) -> SimEdge(a, b, false) }
        val routes = requireNotNull(plan.routes) { tr("Plan without a physical surface", "Plan sans surface physique") }
        val planned = navPlanObstacles.map { it.id }.toSet()
        var attempt = 0
        while (true) {
            attempt++
            try {
                val routeId = legs.ensureRoute(path)
                val guardId = legs.ensureGuard(routes.physicalSurface)
                val spec = LegSpec(legs.nextLegId(), routeId, fromPoint - 1, cutting = false, shown = true,
                    watchBattery = false, departure = false, lastArrivalM = null, heightMm = state.value.cutHeights.clamp(navConfig.heightMm),
                    speedPercent = state.value.trajectorySpeedPercent.coerceIn(10, 100), returnPercent = RouteRecharge.RESERVE_PERCENT.coerceIn(10, 80),
                    baseApproach = null, guardId = guardId, physicalGuardId = guardId, calibration = calibration.saved(),
                    obstacles = state.value.obstacles.map { o -> LegObstacle(o.id, o.x, o.y, o.radiusM, o.exclusionRadiusM, o.id in planned) },
                    sampling = false, slideField = difficulties.slideFor(path), speedCaps = PathSpeedCaps { routes.speedZones }.of(path).take(LegSpec.MAX_SPEED_CAPS),
                    offMapSections = if (navConfig.pointDestination && !navConfig.tonte) LegSpec.boundedSections(plan.offMap) else emptyList(),
                    fixedHeight = state.value.robotProfile.fixedCutHeight).fitted()
                if (spec.encode().size > LegFrames.MAX_PAYLOAD) return null
                update {
                    it.copy(
                        navTest = it.navTest.copy(
                            status = tr(
                                "Drive tracked by the gateway · point $fromPoint/${plan.points.size - 1}",
                                "Déplacement suivi par la passerelle · point $fromPoint/${plan.points.size - 1}",
                            ),
                        ),
                    )
                }
                return host.routes.runRemoteLeg(link, spec, path, obstacles = { state.value.obstacles }, planned = { planned }, originOf = { -1 },
                    navProgress = { progress ->
                        val target = progress.index.coerceIn(1, plan.points.size - 1)
                        onPoint(target)
                        update {
                            it.copy(
                                navTest = it.navTest.copy(
                                    segmentIndex = target,
                                    status = tr(
                                        "${plan.labels[target]} · point $target/${plan.points.size - 1} · gateway",
                                        "${plan.labels[target]} · point $target/${plan.points.size - 1} · passerelle",
                                    ) + if (progress.status.contains("Wi-Fi")) {
                                        tr(" · Wi-Fi down, the robot continues on its own", " · Wi-Fi coupé, le robot poursuit seul")
                                    } else "",
                                ),
                            )
                        }
                    })
            } catch (refused: RemoteLegs.RefusedLeg) {
                if (attempt >= 2) throw refused
                event("gateway_leg_resend", tr("Drive refused (${refused.message}): route sent again", "Déplacement refusé (${refused.message}) : trajet renvoyé"))
            }
        }
    }

    /** Bumper contact: error history polled, manual mode (blades running or not) kept alive. */
    internal fun navKeepAlive(blades: Boolean, config: NavConfig) {
        host.send(commands.errorQuery(), "NAV_ERROR_QUERY", periodic = true)
        // Recorded outline: no manual mode keep-alive, it would end the recording.
        if (config.tracing) return
        if (blades) host.send(commands.manualBlades(true,config.heightMm), "NAV_BLADES_KEEPALIVE", periodic = true)
        else host.send(commands.manualMow(1,0,config.heightMm), "NAV_BUMPER_KEEPALIVE_OFF", periodic = true)
    }

    /** Cutting test: height reported by the robot before any blade rotation.
     *  Called in manual mode with blades OFF ([enterNavBumperMode] has already sent the height). */
    private suspend fun navSetHeight(mm: Int) {
        val began = SystemClock.elapsedRealtime()
        val at = Clock.now()
        val deadline = began + HeightSequence.timeoutMs(state.value.telemetry.bladeHeightMm, mm)
        update { it.copy(navTest = it.navTest.copy(status = tr("Setting the cutting height to $mm mm", "Réglage de la hauteur de coupe à $mm mm"))) }
        host.send(commands.bladeHeight(mm), "NAV_HEIGHT_$mm")
        while (!HeightSequence.reached(state.value.telemetry, mm, at)) {
            if (!state.value.ready || closing || !log.healthy) throw RobotBle.NavAbort(tr("BLE / log unavailable", "BLE / journal indisponible"))
            if (SystemClock.elapsedRealtime() >= deadline) throw RobotBle.NavAbort(tr("Height $mm mm not reported by the robot", "Hauteur $mm mm non rapportée par le robot"))
            delay(200)
        }
        recordNavSegment(
            0,
            tr("Height $mm mm", "Hauteur $mm mm"),
            "PASS",
            SystemClock.elapsedRealtime() - began,
            tr("Height reported before cutting", "Hauteur rapportée avant la coupe"),
        )
    }

    /** Start of a cutting-test range: STOP then the blade-state command, confirmed afterwards in the loop. */
    internal fun startNavBladeRange(point: Int, blades: Boolean, config: NavConfig, reckoning: DeadReckoning): RouteBladeGate {
        host.purgeQueuedCommands(); host.send(commands.stop(), "NAV_BLADE_RANGE_STOP")
        reckoning.sent(SystemClock.elapsedRealtime(), 0, 0)
        val gate = RouteBladeGate.unique("NAV_BLADES_${point}_${if (blades) "ON" else "OFF"}", blades)
        routeBladeGate = gate
        if (blades) host.blades.bladeMayBeOn = true
        host.send(if (blades) commands.manualBlades(true, config.heightMm) else commands.manualMow(1, 0, config.heightMm), gate.label)
        update { it.copy(navTest = it.navTest.copy(bladesOn = blades)) }
        event(
            "nav_blade_range",
            if (blades) tr("Range with blades running", "Plage lames en marche") else tr("Range with blades stopped", "Plage lames arrêtées"),
            mapOf("testId" to navTestId, "point" to point, "blades" to blades),
        )
        return gate
    }

    /** Manual mode with blades OFF (state 20): the only mode in which the LUBA 2 publishes bumper contact. */
    private suspend fun enterNavBumperMode(config: NavConfig) {
        host.purgeQueuedCommands(); host.send(commands.stop(), "NAV_BUMPER_MODE_STOP")
        val gate = RouteBladeGate.unique("NAV_BUMPER_MANUAL_OFF", false)
        routeBladeGate = gate
        host.send(commands.manualMow(1,0,config.heightMm), gate.label)
        navBumperMode = true
        update {
            it.copy(
                navTest = it.navTest.copy(
                    status = tr("Enabling bumper detection (manual mode, blades OFF)", "Activation de la détection bumper (mode manuel, lames OFF)"),
                ),
            )
        }
        val deadline = SystemClock.elapsedRealtime()+5000
        while (state.value.telemetry.robotState != 20 || !gate.confirmed(devicePrevious, ((state.value.telemetry.sensorStatus ?: -1) shr 9) and 7)) {
            if (!state.value.ready || closing || !log.healthy) throw RobotBle.NavAbort(tr("BLE / log unavailable", "BLE / journal indisponible"))
            if (SystemClock.elapsedRealtime() >= deadline) {
                throw RobotBle.NavAbort(
                    tr(
                        "Bumper detection inactive: manual mode with blades OFF not confirmed within 5 s",
                        "Détection bumper inactive : mode manuel lames OFF non confirmé en 5 s",
                    ),
                )
            }
            delay(200)
        }
        event(
            "nav_bumper_mode",
            tr("Manual mode with blades OFF confirmed: bumper contact monitored", "Mode manuel lames OFF confirmé : contact bumper surveillé"),
            mapOf("testId" to navTestId),
        )
    }

    /**
     * Recorded outline: the robot must be in the recording state of [NavConfig.drawState] (it was put there by
     * [MapSyncLink.startRecording]); bumper contacts stay reported through the error history.
     */
    private suspend fun confirmDrawState(config: NavConfig) {
        host.purgeQueuedCommands(); host.send(commands.stop(), "NAV_TRACE_STOP")
        val deadline = SystemClock.elapsedRealtime() + 3000
        while (state.value.telemetry.robotState != config.drawState) {
            if (!state.value.ready || closing || !log.healthy) throw RobotBle.NavAbort(tr("BLE / log unavailable", "BLE / journal indisponible"))
            if (SystemClock.elapsedRealtime() >= deadline) {
                throw RobotBle.NavAbort(
                    tr(
                        "Robot no longer recording (state ${state.value.telemetry.robotState}, ${config.drawState} expected)",
                        "Robot plus en enregistrement (état ${state.value.telemetry.robotState}, ${config.drawState} attendu)",
                    ),
                )
            }
            delay(200)
        }
        event("nav_trace_mode", tr("Recording state confirmed: outline driven without manual mode", "État d'enregistrement confirmé : contour parcouru sans mode manuel"),
            mapOf("testId" to navTestId, "robotState" to config.drawState))
    }

    /** Continuous check of the drive; any anomaly throws NavAbort and stops all movement. */
    internal fun navTick(config: NavConfig, zone: List<Point>?) {
        if (!log.healthy || !state.value.ready || closing) throw RobotBle.NavAbort(tr("BLE / log unavailable", "BLE / journal indisponible"))
        val t = state.value.telemetry
        NavSafety.automaticPositionFailure(if (positionPrevious == 0L) null else SystemClock.elapsedRealtime() - positionPrevious, t.x, t.y)?.let { throw RobotBle.NavAbort(it) }
        if (t.x != null && t.y != null && state.value.robotMap.shapes.any { it.excludes && Geometry.inside(Point(t.x, t.y), it.points) }) {
            throw RobotBle.NavAbort(tr("Entered a no-go zone", "Entrée dans une zone interdite"))
        }
        // Move to a point beyond the mapped zones: 25 published there is not a contact ([offMapLatchIgnored]).
        if (t.robotState !in (config.drawState?.let { listOf(it) } ?: listOf(11, 20)) || !(SelfCheck.nominal(t.selfCheck) ||
                (config.pointDestination && !config.tonte && host.manualDrive.offMapLatchIgnored(t)))) {
            throw RobotBle.NavAbort(tr("Robot state / protection changed", "État / protection robot changé"))
        }
        val failure = NavSafety.tickFailure(
            if (devicePrevious == 0L) null else SystemClock.elapsedRealtime() - devicePrevious,
            t.battery, host.guardSensors(t.sensorStatus), config.tonte, config.batteryFloor,
            t.x, t.y, navStart, config.maxRadiusM, zone, NavSafety.ZONE_MARGIN_M)
        if (failure != null) throw RobotBle.NavAbort(failure)
    }
}

package fr.luba.poc.ble

import android.os.SystemClock
import androidx.lifecycle.viewModelScope
import fr.luba.poc.Clock
import fr.luba.poc.alerts.*
import fr.luba.poc.diagnostics.*
import fr.luba.poc.i18n.I18n
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.*
import fr.luba.poc.obstacles.*
import fr.luba.poc.planning.RoutePlanning
import fr.luba.poc.protocol.*
import fr.luba.poc.simulation.*
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Moves without mowing: navigation tests, obstacle courses, move to a point (with resume) and map route tests. This
 * class prepares, starts, stops and records a move; [MapNavDrive] drives its plan.
 *
 * Extracted from [RobotBle] by delegation: the host keeps the shared link and state, this class owns its own
 * state; the forwarders below list what it still reads from the host.
 */
internal class NavigationRunner(private val host: RobotBle) {
    // Host members used here (forwarders keep the moved code unchanged).
    private fun update(block: (RobotUi) -> RobotUi) = host.update(block)
    private fun event(kind: String, text: String, fields: Map<String, Any?> = emptyMap()) = host.event(kind, text, fields)
    private var closing
        get() = host.closing
        set(value) { host.closing = value }
    private var commands
        get() = host.commands
        set(value) { host.commands = value }
    private var confirmedHeading: Double?
        get() = host.confirmedHeading
        set(value) { host.confirmedHeading = value }
    private var devicePrevious
        get() = host.devicePrevious
        set(value) { host.devicePrevious = value }
    private var gatt: RobotLink?
        get() = host.gatt
        set(value) { host.gatt = value }
    private var localIncidentPending
        get() = host.localIncidentPending
        set(value) { host.localIncidentPending = value }
    private val log get() = host.log
    private var motionWrittenAt
        get() = host.motionWrittenAt
        set(value) { host.motionWrittenAt = value }
    internal var navTestId = ""
    /**
     * Obstacle created at the last contact during a move to a point, estimated from the position published when the code
     * was received (up to 1 s old): moved in front of the stopped position before the back-off.
     */
    internal var navContactObstacle: String? = null
    private var positionPrevious
        get() = host.positionPrevious
        set(value) { host.positionPrevious = value }
    private val queue get() = host.queue
    private val signalSurveys get() = host.signalSurveys
    private val state get() = host.state

    internal var navJob: Job? = null
    internal var navStarted = 0L
    internal var navConfig = NavConfig()
    internal var navMapPlan: MapNavPlan? = null
    /** Obstacle bypass in progress: obstacle, opposite point and return. */
    internal var navCourse: LocalObstacle? = null
    internal var navContact: RouteContact? = null
    /** Manual mode with blades OFF requested for the map test: to be exited on stop. */
    internal var navBumperMode = false
    internal var motionStarvedLogged = false
    internal var navStart: NavSample? = null
    internal var navCourseFar: Point? = null
    internal var navCourseHome: Point? = null

    /** Route preview from the received position, without any motor command. */
    fun previewNavTest(radius: Double, tonte: Boolean = false) {
        if (state.value.navTest.running) return
        try {
            val t = state.value.telemetry
            val ageMs = if (positionPrevious == 0L) null else SystemClock.elapsedRealtime() - positionPrevious
            check(NavSafety.automaticPositionFailure(ageMs, t.x, t.y) == null) { tr("Fresh position required", "Position fraîche obligatoire") }
            val plan = MapNavPlanner.plan(state.value.robotMap, Point(requireNotNull(t.x), requireNotNull(t.y)), radius, state.value.obstacles)
            val previewText = if (tonte) {
                tr(
                    "Preview: ${plan.bands.size} stripes · ${plan.borders.size} borders · %.1f m including %.1f m with blades running. The start will be recalculated at launch.",
                    "Aperçu : ${plan.bands.size} bandes · ${plan.borders.size} bordures · %.1f m dont %.1f m lames en marche. Le départ sera recalculé au lancement.",
                ).format(plan.meters, plan.cuttingMeters)
            } else {
                tr(
                    "Preview: ${plan.bands.size} stripes · ${plan.borders.size} accessible borders · %.1f m. The start will be recalculated at launch.",
                    "Aperçu : ${plan.bands.size} bandes · ${plan.borders.size} bordures accessibles · %.1f m. Le départ sera recalculé au lancement.",
                ).format(plan.meters)
            }
            update {
                it.copy(
                    navTest = it.navTest.copy(
                        planned = plan.points, plannedBands = plan.bands, plannedBorders = plan.borders,
                        plannedCutMeters = if (tonte) plan.cuttingMeters else 0.0,
                        preview = previewText,
                    ),
                )
            }
        } catch (error: Exception) {
            update {
                it.copy(
                    navTest = it.navTest.copy(
                        preview = tr("Preview unavailable: ${error.message}", "Aperçu impossible : ${error.message}"),
                        planned = emptyList(), plannedBands = emptyList(), plannedBorders = emptyList(),
                    ),
                )
            }
        }
    }
    /** Obstacles already excluded by the current plan: only the others trigger the preventive stop. */
    internal var navPlanObstacles: Set<LocalObstacle> = emptySet()
    /** Move to a point started by the frontal test itself (the only drive allowed during the test). */
    internal var borderPositioning = false
    /** Drive of the plan prepared by [startMapNavigation]. */
    private val drive = MapNavDrive(host, this)

    fun startNavTest(config: NavConfig) = startMapNavigation(config)

    /** Bypass preview from the received position, without any motor command. */
    fun previewObstacleCourse(obstacleId: String) {
        if (state.value.navTest.running) return
        try {
            val (obstacle, plan) = obstacleCourse(obstacleId)
            val center = ObstacleCourse.plannedCenterDistance(plan.points, obstacle)
            update { it.copy(navTest = it.navTest.copy(planned = plan.points, plannedBands = emptyList(), plannedBorders = emptyList(), courseObstacleId = obstacle.id,
                preview = tr(
                    "Preview: %.1f m round trip · passing %.2f m from the center (reserve %.2f m). Recalculated at launch.",
                    "Aperçu : %.1f m aller-retour · passage à %.2f m du centre (réserve %.2f m). Recalculé au lancement.",
                ).format(plan.meters, center, ObstacleCourse.keepOutM(obstacle)),
            ))
        }
        } catch (error: Exception) {
            update { it.copy(navTest = it.navTest.copy(planned = emptyList(), plannedBands = emptyList(), plannedBorders = emptyList(),
                courseObstacleId = obstacleId, preview = tr("Route unavailable: ${error.message}", "Parcours indisponible : ${error.message}"))) }
        }
    }

    /**
     * Real bypass of a saved obstacle: drive to the opposite side and back, blades stopped, bumper detection
     * active, same guards as driving to a point. Result: minimum observed gap.
     */
    fun startObstacleCourse(obstacleId: String) {
        if (state.value.navTest.running || navJob != null) return
        try {
            val (obstacle, plan) = obstacleCourse(obstacleId)
            val t = state.value.telemetry
            navCourse = obstacle; navCourseHome = Point(requireNotNull(t.x), requireNotNull(t.y))
            navCourseFar = ObstacleCourse.farSide(requireNotNull(navCourseHome), obstacle)
            event(
                "obstacle_course_plan",
                tr("Obstacle bypass prepared", "Contournement d'obstacle préparé"),
                mapOf(
                    "obstacleId" to obstacle.id,
                    "x" to obstacle.x,
                    "y" to obstacle.y,
                "keepOutM" to ObstacleCourse.keepOutM(obstacle), "plannedCenterDistanceM" to ObstacleCourse.plannedCenterDistance(plan.points, obstacle)))
            startMapNavigation(NavConfig(pointDestination = true, linearSpeed = PathFollower.linearFor(state.value.trajectorySpeedPercent),
                angularSpeed = PathFollower.angularLimit(state.value.trajectorySpeedPercent), automatic = true, maxDurationMs = 600_000, maxRadiusM = 200.0), preset = plan)
        } catch (error: Exception) {
            update { it.copy(navTest = it.navTest.copy(status = tr("Navigation refused: ${error.message}", "Navigation refusée : ${error.message}"))) }
            event("nav_test_refused", error.message ?: tr("Bypass refused", "Contournement refusé"))
        }
        if (!state.value.navTest.running) clearNavCourse()
    }

    private fun obstacleCourse(obstacleId: String): Pair<LocalObstacle, MapNavPlan> {
        val t = state.value.telemetry
        val posAge = if (positionPrevious == 0L) null else SystemClock.elapsedRealtime() - positionPrevious
        check(NavSafety.automaticPositionFailure(posAge, t.x, t.y) == null) {
            tr("Fresh position required", "Position fraîche obligatoire")
        }
        val obstacle = state.value.obstacles.firstOrNull { it.id == obstacleId } ?: error(tr("Obstacle not found", "Obstacle introuvable"))
        val start = Point(requireNotNull(t.x), requireNotNull(t.y))
        ObstacleCourse.startFailure(start, obstacle)?.let { error(it) }
        return obstacle to ObstacleCoursePlanner.plan(state.value.robotMap, start, ObstacleCourse.farSide(start, obstacle), start, state.value.obstacles)
    }

    /**
     * Full operation while moving: height set and reported, then a short route on the map (stripes and borders
     * with blades running, links with blades stopped), with the test-route guards; on end, stop or anomaly:
     * STOP and confirmed blade stop.
     */
    fun startBladeMoveTest(radiusM: Double, heightMm: Int, maxDurationS: Int) = startMapNavigation(NavConfig(
        linearSpeed = PathFollower.linearFor(state.value.trajectorySpeedPercent),
        angularSpeed = PathFollower.angularLimit(state.value.trajectorySpeedPercent).coerceAtMost(Commands.MAX_ANGULAR_SPEED),
        tonte = true, heightMm = heightMm, automatic = true, maxDurationMs = maxDurationS * 1000L, maxRadiusM = radiusM))

    fun acknowledgeNavInterruption() = update { it.copy(navTest = it.navTest.copy(interruption = null)) }

    fun startPointNavigation(target: Point) {
        val busy = state.value.navTest.running || navJob != null
        startMapNavigation(NavConfig(pointDestination = true, linearSpeed = PathFollower.linearFor(state.value.trajectorySpeedPercent),
            angularSpeed = PathFollower.angularLimit(state.value.trajectorySpeedPercent), automatic = true, maxDurationMs = 600_000, maxRadiusM = 200.0), target)
        // Drive started: destination saved, resume possible after a stop or an app restart.
        val robotId = state.value.selected?.address
        if (!busy && state.value.navTest.running && robotId != null) {
            pointNavRunning = true
            val resumed = state.value.pointResume?.takeIf { it.robotId == robotId && it.target == target }
            setPointResume(robotId, PointResume(robotId, target, Clock.now()))
            event(if (resumed != null) "point_resume" else "point_resume_saved",
                if (resumed != null) {
                    tr("Resuming the interrupted move to a point", "Reprise du déplacement au point interrompu")
                } else {
                    tr("Move-to-point destination saved", "Destination du déplacement au point sauvegardée")
                },
                mapOf("x" to target.x, "y" to target.y))
        }
    }

    /** Explicit abandonment of the interrupted move to a point. */
    fun discardPointResume() {
        if (state.value.navTest.running) return
        val id = state.value.pointResume?.robotId ?: return
        setPointResume(id, null)
        event("point_resume_discarded", tr("Interrupted move to a point abandoned by the user", "Déplacement au point interrompu abandonné par l'utilisateur"))
    }

    /** Move to a point in progress (not a navigation test): its end updates the saved state. */
    private var pointNavRunning = false

    internal fun setPointResume(robotId: String, value: PointResume?) {
        update { it.copy(pointResume = value) }
        host.persistence.savePointResume(robotId, value)
    }

    /** End of a move to a point: saved state cleared if it succeeded, otherwise kept with its reason. */
    private fun pointNavigationEnded(outcome: String, reason: String) {
        if (!pointNavRunning) return
        pointNavRunning = false
        val current = state.value.pointResume ?: return
        setPointResume(current.robotId, PointResume.after(current, outcome, reason))
    }

    internal fun startMapNavigation(requested: NavConfig, target: Point? = null, preset: MapNavPlan? = null) {
        // Blades stopped (move to a point, bypass, border positioning, map sync, navigation test): no height chosen, the
        // deck stays at the reported height instead of `NavConfig`'s 60 mm ([HoldHeight], DumbyLuba#2). Cutting test: its height.
        val config = if (requested.tonte) requested
            else requested.copy(heightMm = HoldHeight.mm(state.value.telemetry, host.blades.bladeHeightRequest, state.value.cutHeights))
        if (state.value.robotRoute.running) { host.status(tr("Finish the BLE route first", "Terminer le trajet BLE")); return }
        if (state.value.manualActive) { host.status(tr("Release the joystick before this action", "Relâcher le joystick avant cette action")); return }
        if (state.value.navTest.running || navJob != null) return
        if (state.value.borderFrontal.running && !borderPositioning) { host.status(tr("Finish the frontal border test first", "Terminer l'essai frontal de bordure")); return }
        try {
            val t = state.value.telemetry
            // Robot on its base: charging states accepted, it leaves in a straight line first ([BaseDeparture]).
            val charging = t.chargeState in setOf(1,2)
            val failure = NavSafety.startFailure(
                state.value.selected?.name,
                if (devicePrevious == 0L) null else SystemClock.elapsedRealtime() - devicePrevious,
                // Recorded outline (sync with the Mammotion app): the robot is in its recording state, not READY.
                t.battery, if ((charging && t.robotState in setOf(11,15,39)) || (config.drawState != null && t.robotState == config.drawState)) 11 else t.robotState,
                host.guardSensors(t.sensorStatus), t.selfCheck,
                state.value.campaign.running, state.value.bladeTestActive, state.value.mapLoading,
                config.heightMm, config.batteryFloor, ignoreOffMapLatch = config.pointDestination && !config.tonte && host.manualDrive.offMapLatchIgnored(t),
                heights = state.value.cutHeights)
            if (failure != null) throw IllegalArgumentException(failure)
            check(!state.value.taskStopPending && gatt != null && state.value.ready && !closing && log.healthy) { tr("BLE / log not ready", "BLE / journal non prêt") }
            check(!state.value.teach.running && host.blades.heightTarget == null && !host.blades.bladeMayBeOn && !host.blades.bladeOffPending) {
                tr("Finish the obstacle / height / blade-stop test first", "Terminer le test obstacle / hauteur / arrêt lames")
            }
            check(queue.size <= 4) { tr("BLE queue busy: wait for the operations to finish", "File BLE occupée : attendre la fin des opérations") }
            val posAge = if (positionPrevious == 0L) null else SystemClock.elapsedRealtime() - positionPrevious
            check(NavSafety.automaticPositionFailure(posAge, t.x, t.y) == null) {
                tr("Fresh position required to navigate on the map", "Position fraîche obligatoire pour naviguer sur la carte")
            }
            check(t.heading?.isFinite() == true) { tr("Heading missing or invalid", "Cap absent ou invalide") }
            check(!config.tonte || target == null) { tr("Move to a point: blades always stopped", "Déplacement au point : lames toujours arrêtées") }
            navConfig = config
            localIncidentPending = false
            navContactObstacle = null
            navContact = null
            val here = Point(requireNotNull(t.x),requireNotNull(t.y))
            val navMap = state.value.robotMap
            val store = BaseStore(host.getApplication(), navMap)
            navBase = runCatching { store.resolve(navMap) }.getOrNull()
            navAccesses = runCatching { store.accesses() }.getOrDefault(emptyList())
            // Robot on its base or in its safety zone: straight exit to the link point, the path starts there.
            val profile = state.value.robotProfile
            val departure = BaseDeparture.required(navBase, here, charging, lateralLimitM = TrackingTolerance.dockExitLateralM(profile))
            if (departure != null) require(preset == null) { tr("Robot on its base: leave the station first (Charging station → Leave the station)",
                "Robot sur sa base : sortir d'abord de la station (Station de charge → Sortir de la station)") }
            navMapPlan = preset ?: if (target == null) MapNavPlanner.plan(navMap, departure?.approach ?: here, config.maxRadiusM, state.value.obstacles).copy(departure = departure)
                else RoutePlanning.point(
                    navMap, here, target, state.value.obstacles,
                    offMap = config.pointDestination, base = navBase, charging = charging, accesses = navAccesses,
                    robot = profile.envelope, lateralLimitM = TrackingTolerance.dockExitLateralM(profile),
                )
            navPlanObstacles = state.value.obstacles.toSet()
            navStarted = SystemClock.elapsedRealtime()
            navTestId = UUID.randomUUID().toString()
            navStart = t.x?.let { x -> t.y?.let { y -> NavSample(x, y, t.heading, 0) } }
            host.blades.bladeHeightRequest = config.heightMm
            if (config.tonte) { host.blades.bladeOffWrittenAt = 0L; host.blades.bladeStopVerified = false }
            val cutMeters = if (config.tonte) requireNotNull(navMapPlan).cuttingMeters else 0.0
            update {
                it.copy(
                    navTest = NavTestUi(
                        id = navTestId,
                        running = true,
                        tonte = config.tonte,
                        preview = it.navTest.preview,
                        plannedCutMeters = cutMeters,
                        courseObstacleId = navCourse?.id,
                    segmentCount = requireNotNull(navMapPlan).points.size-1, outcome = "RUNNING",
                    planned = requireNotNull(navMapPlan).points, plannedBands = requireNotNull(navMapPlan).bands,
                    plannedOffMap = requireNotNull(navMapPlan).offMap,
                    plannedExit = requireNotNull(navMapPlan).departure?.let { d -> listOf(d.from, d.approach) }.orEmpty(),
                    plannedBorders = requireNotNull(navMapPlan).borders,
                    status =
                        if (navCourse != null) {
                            tr(
                                "Obstacle bypass · %.1f m round trip",
                                "Contournement de l'obstacle · %.1f m aller-retour",
                            ).format(requireNotNull(navMapPlan).meters)
                        }
                        else if (target != null) tr("Move to a point · %.1f m", "Déplacement au point · %.1f m").format(requireNotNull(navMapPlan).meters)
                        else if (config.tonte) {
                            val plan = requireNotNull(navMapPlan)
                            tr(
                                "Cutting test while moving: ${plan.bands.size} stripes · ${plan.borders.size} borders · %.1f m including %.1f m with blades running",
                                "Essai de coupe en déplacement : ${plan.bands.size} bandes · ${plan.borders.size} bordures · %.1f m dont %.1f m lames en marche",
                            ).format(plan.meters, cutMeters)
                        } else {
                            val plan = requireNotNull(navMapPlan)
                            tr(
                                "Map route: ${plan.bands.size} stripes · ${plan.borders.size} borders · %.1f m",
                                "Parcours sur carte : ${plan.bands.size} bandes · ${plan.borders.size} bordures · %.1f m",
                            ).format(plan.meters)
                        },
                ))
            }
            motionWrittenAt = 0L; motionStarvedLogged = false
            event(
                "nav_test_start",
                if (target == null) {
                    tr("Supervised map navigation", "Navigation sur carte supervisée")
                } else {
                    tr("Supervised move to a point", "Déplacement au point supervisé")
                },
                mapOf(
                    "testId" to navTestId,
                "robot" to state.value.selected?.name, "firmware" to t.firmware,
                "planned" to requireNotNull(navMapPlan).points.map { mapOf("x" to it.x,"y" to it.y) },
                "linearSpeedRaw" to config.linearSpeed, "angularSpeedRaw" to config.angularSpeed,
                "tonte" to config.tonte, "heightMm" to config.heightMm, "automatic" to config.automatic,
                "maxDurationMs" to config.maxDurationMs, "maxRadiusM" to config.maxRadiusM,
                "startX" to navStart?.x, "startY" to navStart?.y, "destinationX" to target?.x, "destinationY" to target?.y))
            // Move beyond the mapped zones: recalled by a notification, the section has no border check.
            if (target != null && requireNotNull(navMapPlan).offMap.isNotEmpty()) {
                val offMeters = requireNotNull(navMapPlan).offMapMeters
                event("point_off_map", tr("Move to a point beyond the mapped zones", "Déplacement au point au-delà des zones cartographiées"),
                    mapOf("testId" to navTestId, "offMapM" to offMeters, "sections" to requireNotNull(navMapPlan).offMap.size))
                host.alerts.alert(AlertKind.OFF_MAP, Severity.WARNING, tr("Move to a point: %.1f m beyond the mapped zones (dotted on the map), without border check",
                    "Déplacement au point : %.1f m au-delà des zones cartographiées (en pointillé sur la carte), sans contrôle des bords")
                    .format(I18n.locale, offMeters))
            }
            persistNav("RUNNING", tr("Map route planned", "Parcours sur carte planifié"))
            host.send(host.reportsCommand(false, periodMs = 200), "NAV_RPT_FAST")
            navJob = host.viewModelScope.launch { drive.runMapNavTest(config, requireNotNull(navMapPlan)) }
        } catch (error: Exception) {
            update { it.copy(navTest = it.navTest.copy(status = tr("Navigation refused: ${error.message}", "Navigation refusée : ${error.message}"))) }
            event("nav_test_refused", error.message ?: tr("Drive refused", "Marche refusée"))
        }
    }

    /** User stop of the drive: STOP (+ BLADES_OFF when mowing), the link stays open. */
    fun stopNavTest(reason: String = tr("Release / manual stop", "Relâchement / arrêt manuel"), userInitiated: Boolean = false) {
        if (!state.value.navTest.running && navTestId.isBlank()) return
        if (!userInitiated && state.value.navTest.running) {
            host.alerts.alertMotionFailure(reason)
            host.alerts.alert(AlertKind.UNEXPECTED_STOP, Severity.CRITICAL, reason)
        }
        abandonNav(reason, userInitiated)
        navStopAndCleanup(reason)
    }

    /** Base and manual accesses of the current move (planning and straight exit from the station). */
    internal var navBase: MapBase? = null
    internal var navAccesses: List<List<Point>> = emptyList()

    internal fun recordNavSegment(index: Int, title: String, outcome: String, durationMs: Long, detail: String) {
        val result = TestResult("${navTestId}_$index", title, outcome, durationMs, detail)
        update { it.copy(navTest = it.navTest.copy(results = it.navTest.results + result)) }
        event("nav_segment_result", detail, host.campaign.resultFields(result))
    }

    internal fun finishNav(outcome: String, detail: String) {
        if (navTestId.isBlank()) return
        if (outcome in setOf("ABORTED", "FAILED")) {
            host.alerts.alertMotionFailure(detail)
            host.alerts.alert(AlertKind.UNEXPECTED_STOP, Severity.CRITICAL, detail)
            if(detail.contains(tr("resume", "reprise"),ignoreCase=true)) host.alerts.alert(AlertKind.RESUME_FAILED, Severity.CRITICAL, detail)
        }
        val elapsed = SystemClock.elapsedRealtime() - navStarted
        navStopAndCleanup(detail)
        signalSurveys.flushSurveys()
        val course = navCourse
        val courseGap = course?.let { o -> ObstacleCourse.observedSurfaceGap(state.value.navTest.trail.map { Point(it.x, it.y) }, o) }
        if (course != null) recordNavSegment(state.value.navTest.segmentCount, tr("Distance to the obstacle", "Distance à l'obstacle"),
            if (ObstacleCourse.passed(courseGap)) "PASS" else "FAILED", elapsed,
            courseGap?.let {
                tr(
                    "Minimum observed gap %.2f m between the robot reference point and the surface (robot flank: %.2f m)",
                    "Écart minimal observé %.2f m entre le repère robot et la surface (flanc du robot : %.2f m)",
                ).format(it, state.value.robotProfile.envelope.halfWidthM)
            } ?: tr("No position observed", "Aucune position observée"),
        )
        val courseOutcome = if (course != null && outcome == "PASS" && !ObstacleCourse.passed(courseGap)) "FAILED" else outcome
        clearNavCourse()
        val result = TestResult(navTestId,
            if (course != null) {
                tr("Obstacle bypass", "Contournement d'obstacle")
            } else if (navConfig.tonte) {
                tr("Cutting test while moving", "Essai de coupe en déplacement")
            } else {
                tr("Light map route", "Parcours léger sur carte")
            },
            courseOutcome,
            elapsed,
            if (course != null && outcome == "PASS") {
                tr(
                    "Round trip finished · ${courseGap?.let { tr("minimum gap %.2f m", "écart minimal %.2f m").format(it) } ?: tr("gap unknown", "écart inconnu")}",
                    "Aller-retour terminé · ${courseGap?.let { "écart minimal %.2f m".format(it) } ?: "écart inconnu"}",
                )
            } else {
                detail
            },
        )
        update { it.copy(navTest = it.navTest.copy(running = false, outcome = result.outcome, status = result.detail,
            interruption = if (result.outcome == "PASS") null else result.detail, results = it.navTest.results + result)) }
        persistNav(result.outcome, result.detail)
        pointNavigationEnded(result.outcome, result.detail)
        event("nav_test_result", detail, host.campaign.resultFields(result) + mapOf(
            "observedMeters" to state.value.navTest.observedMeters, "tonte" to navConfig.tonte))
        navJob = null; navTestId = ""
    }

    /** Abandonment recorded without any BLE write: STOP/BLADES_OFF is already handled by the caller. */
    private fun clearNavCourse() { navCourse = null; navCourseFar = null; navCourseHome = null }

    internal fun abandonNav(reason: String, userInitiated: Boolean = false) {
        // Drive tracked by the gateway: stop it before the STOP written from here (otherwise held until the tracking ends).
        if (navJob != null) host.routes.releaseRemoteLeg()
        navJob?.cancel(); navJob = null
        clearNavCourse()
        if (navTestId.isBlank()) return
        val elapsed = SystemClock.elapsedRealtime() - navStarted
        val result = TestResult(navTestId, tr("Light map route", "Parcours léger sur carte"), "ABORTED", elapsed, reason)
        update { it.copy(navTest = it.navTest.copy(running = false, outcome = "ABORTED", status = reason,
            interruption = if (userInitiated) null else reason, results = it.navTest.results + result)) }
        persistNav("ABORTED", reason)
        pointNavigationEnded("ABORTED", reason)
        event("nav_test_result", reason, host.campaign.resultFields(result))
        navTestId = ""
    }

    /** End-of-drive STOP; if the blades were in use, the supervised OFF path is taken again. */
    private fun navStopAndCleanup(reason: String) {
        confirmedHeading = null
        update { it.copy(navTest = it.navTest.copy(bladesOn = false)) }
        // Blades possibly running: supervised OFF path (OFF, STOP, wait for a fresh OFF state).
        if (host.blades.bladeMayBeOn) { navBumperMode = false; host.stopBladeTest(reason); return }
        host.purgeQueuedCommands()
        host.send(commands.stop(), "NAV_STOP linear=0 angular=0")
        if (navBumperMode) { host.send(commands.manualBlades(false, navConfig.heightMm), "NAV_EXIT_MANUAL_OFF"); navBumperMode = false }
    }

    private fun persistNav(outcome: String, detail: String) {
        if (navTestId.isBlank()) return
        log.report(navTestId, mapOf("id" to navTestId, "kind" to "map_navigation", "outcome" to outcome,
            "step" to tr("Light map route", "Parcours léger sur carte"), "detail" to detail,
            "elapsedMs" to SystemClock.elapsedRealtime() - navStarted,
            "tonte" to navConfig.tonte, "heightMm" to navConfig.heightMm, "automatic" to navConfig.automatic,
            "initialLinearSpeedRaw" to navConfig.linearSpeed,
            "linearSpeedRaw" to PathFollower.linearFor(state.value.trajectorySpeedPercent),
            "angularSpeedRaw" to navConfig.angularSpeed,
            "maxDurationMs" to navConfig.maxDurationMs, "maxRadiusM" to navConfig.maxRadiusM,
            "batteryFloor" to navConfig.batteryFloor,
            "observedMeters" to state.value.navTest.observedMeters, "stopDelayMs" to state.value.navTest.stopDelayMs,
            "startX" to navStart?.x, "startY" to navStart?.y,
            "planned" to state.value.navTest.planned.map { mapOf("x" to it.x, "y" to it.y) },
            "trail" to state.value.navTest.trail.map { sample ->
                mapOf("xMeters" to sample.x, "yMeters" to sample.y, "headingDegrees" to sample.heading, "elapsedMs" to sample.elapsedMs) },
            "results" to state.value.navTest.results.map(host.campaign::resultFields),
            "robot" to state.value.selected?.name, "firmware" to state.value.telemetry.firmware,
            "batteryPercent" to state.value.telemetry.battery))
    }
}

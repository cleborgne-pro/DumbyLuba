package fr.luba.poc.ble

import android.os.SystemClock
import fr.luba.poc.Clock
import fr.luba.poc.alerts.AlertKind
import fr.luba.poc.alerts.Severity
import fr.luba.poc.camera.CameraRobotObserver
import fr.luba.poc.camera.CameraRobotState
import fr.luba.poc.diagnostics.LiftGuard
import fr.luba.poc.diagnostics.LiftResume
import fr.luba.poc.diagnostics.NavSample
import fr.luba.poc.diagnostics.PerceptionMapObserver
import fr.luba.poc.diagnostics.SensorSlot
import fr.luba.poc.difficulty.DifficultyKind
import fr.luba.poc.i18n.I18n
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.LastKnownPosition
import fr.luba.poc.map.Point
import fr.luba.poc.obstacles.TeachSafety
import fr.luba.poc.proto.LubaMsgProto.LubaMsg
import fr.luba.poc.protocol.BumperEvents
import fr.luba.poc.protocol.BumperRest
import fr.luba.poc.protocol.ModelSupport
import fr.luba.poc.protocol.RobotError
import fr.luba.poc.protocol.RobotErrorMonitor
import fr.luba.poc.protocol.SelfCheck
import fr.luba.poc.protocol.StopUnlock
import fr.luba.poc.protocol.Telemetry
import fr.luba.poc.simulation.NativeDocking
import fr.luba.poc.simulation.RoutePhase
import fr.luba.poc.simulation.SmartFeatures
import java.util.Base64
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Incoming robot protobuf message dispatch, telemetry reduction and safety checks.
 *
 * Extracted from [RobotBle] (pure move): owns reception-only state (`receivedFrames`, `robotErrors`,
 * `cameraObserver`, `perceptionMaps`, `reportPrevious`, `contactThisConnection`) and delegates back to [host].
 */
internal class RobotMessageDispatcher(private val host: RobotBle) {
    private fun update(block: (RobotUi) -> RobotUi) = host.update(block)
    private fun event(kind: String, text: String, fields: Map<String, Any?> = emptyMap()) =
        host.event(kind, text, fields)

    private val state get() = host.state
    private val alerts get() = host.alerts
    private val commands get() = host.commands
    private val reducer get() = host.reducer
    private val liftGuard get() = host.liftGuard
    private val difficulties get() = host.difficulties

    private val receivedFrames = ReceivedFrames(::event)
    private val robotErrors = RobotErrorMonitor()
    private val cameraObserver = CameraRobotObserver()
    private val perceptionMaps = PerceptionMapObserver()
    private var reportPrevious = 0L
    /** A contact code (1014) was received on this connection: no bumper resting value is learnt any more. */
    private var contactThisConnection = false
    /** Last lift detected (elapsed realtime): an automatic resume waits for the robot to settle after it ([LiftResume]). */
    @Volatile internal var lastLiftAt = 0L

    internal fun onConnectReset() {
        robotErrors.reset()
        reportPrevious = 0L
        contactThisConnection = false
        cameraObserver.reset()
    }

    internal fun receive(g: RobotLink, bytes: ByteArray) = host.dispatch(g) {
        if (host.closing || !state.value.ready) return@dispatch
        val message = receivedFrames.decode(host.blufi, bytes, host.sensorProbe.isRunning) ?: return@dispatch
        if (host.campaign.hidingReports && message.hasSys() && message.sys.hasToappReportData()) {
            event(
                "fault_injection_drop",
                tr(
                    "Report hidden locally to test the watchdog; radio still active",
                    "Rapport masqué localement pour tester le watchdog ; radio toujours active",
                ),
            )
            return@dispatch
        }
        robotErrors.accept(message).filter(alerts::triageRobotError).forEach(::onRobotError)
        if (message.hasNav()) MapSyncLink.reply(host, message.nav)
        onMapAndStation(message)
        onPerception(message)
        val previousTelemetry = reducer.value
        val accepted = reducer.accept(message, Clock.now(), SystemClock.elapsedRealtime())
        if (accepted) {
            state.value.selected?.let { robot ->
                val known = (state.value.lastKnown ?: LastKnownPosition(robot.address, robot.name)).accept(reducer.value)
                update { it.copy(lastKnown = known) }
                // A single IO writer; on a burst, keep the most recent snapshot.
                host.persistence.savePosition(known)
            }
        }
        onProductType()
        update { it.copy(telemetry = reducer.value) }
        val hasRtk = message.hasSys() && message.sys.hasToappReportData() && message.sys.toappReportData.hasRtk()
        val hasDev = accepted && message.sys.toappReportData.hasDev()
        val now = SystemClock.elapsedRealtime()
        if (accepted) {
            host.lastTelemetry = now
            host.watchdog.recordValidReport(now)
        }
        alerts.onTelemetry(hasRtk, hasDev, accepted, now)
        if (accepted) {
            if (hasDev) onDeviceState()
            host.telemetryStats.report(if (reportPrevious != 0L) now - reportPrevious else null)
            if (reportPrevious == 0L) {
                event(
                    "first_telemetry",
                    tr("First telemetry", "Première télémétrie"),
                    mapOf("sinceConnectMs" to now - host.connectRequestedAt),
                )
            }
            reportPrevious = now
            if (message.sys.toappReportData.locationsCount > 0) {
                host.telemetryStats.position(if (host.positionPrevious != 0L) now - host.positionPrevious else null)
                host.positionPrevious = now
            }
            update { it.copy(telemetry = reducer.value, connection = ConnectionState.Receiving, ageMs = 0) }
            if (message.sys.toappReportData.locationsCount > 0) host.signalSurveys.recordLiveSignal()
            val t = reducer.value
            checkLift(message, t)
            recordTrails(message, previousTelemetry, t)
            onStateChange(previousTelemetry, t)
            logTelemetry(message, t)
        } else if (receivedFrames.lastWritten) {
            event(
                "protobuf",
                tr(
                    "Message ${message.msgtype} seq=${message.seqs} outside telemetry",
                    "Message ${message.msgtype} seq=${message.seqs} hors télémétrie",
                ),
            )
        }
    }

    /** Robot error or bumper contact: routed to every activity that reacts to it (route, moves, tests, mowing). */
    private fun onRobotError(error: RobotError) {
        // Lift dated before this route started, robot not lifted now: it happened while stopped (handled, unlocked).
        if (LiftGuard.liftCode(error.code) && state.value.robotRoute.running &&
            LiftResume.stale(error.timestamp, host.routes.routeStartedAt, state.value.telemetry.selfCheck)
        ) {
            val label = LiftGuard.liftLabel(error.code)
            event(
                "lift_stale",
                tr("Lift dated before the start ignored: $label (${error.code})", "Soulèvement antérieur au départ ignoré : $label (${error.code})"),
                mapOf(
                    "code" to error.code,
                    "robotErrorTime" to error.timestamp,
                    "routeStartedAt" to host.routes.routeStartedAt,
                    "selfCheck" to state.value.telemetry.selfCheck,
                ),
            )
            return
        }
        // STOP button pressed on the robot: no automatic resume after a lift.
        if (abs(error.code) == 2800) host.routes.cancelLiftResume(tr("STOP button on the robot", "bouton STOP du robot"))
        if (LiftGuard.liftCode(error.code)) {
            val label = LiftGuard.liftLabel(error.code)
            val reason = tr(
                "Lift reported by the robot: $label (${error.code})",
                "Soulèvement signalé par le robot : $label (${error.code})",
            )
            if (liftGuard.moving(SystemClock.elapsedRealtime()) || host.autonomousRunning() || host.needsScreen()) {
                liftDetected(reason, "error_code")
            } else {
                event("lift_reported", reason, mapOf("code" to error.code, "source" to error.source))
            }
        }
        if (BumperEvents.confirmsContact(error) || BumperEvents.latchedFault(error)) {
            update { it.copy(lastBumperCode = error.code, lastBumperAt = Clock.now()) }
        }
        if (BumperEvents.confirmsContact(error)) {
            contactThisConnection = true
            host.obstaclePhotos.armObstaclePhoto(error.code)
            // Read long after it happened: the robot moved since, the contact is not placed at its current position.
            if (BumperEvents.placedLate(error, Clock.now())) {
                event(
                    "contact_late",
                    tr("Bumper contact read late: not placed on the map", "Contact pare-chocs lu en retard : non placé sur la carte"),
                    mapOf("code" to error.code, "robotErrorTime" to error.timestamp, "ageS" to Clock.now() / 1000 - (error.timestamp ?: 0L)),
                )
            } else if (difficulties.manualContactContext()) {
                difficulties.recordManualContact(error.code)
            } else {
                difficulties.recordContactOnReceipt(error.code)
            }
        }
        if (BumperEvents.confirmsContact(error) || BumperEvents.latchedFault(error)) {
            alerts.onBumperEvent(SystemClock.elapsedRealtime(), BumperEvents.latchedFault(error), error.code)
        }

        val dockError = state.value.robotRoute.running && NativeDocking.ignoredRouteError(
            error.code,
            error.timestamp,
            host.routes.routeStartedAt,
            state.value.robotRoute.phase == RoutePhase.DOCKING,
        )
        if (dockError) {
            event(
                "recharge_error_handled",
                tr(
                    "Robot error ${error.code} left to the docking (retried) or older than this route",
                    "Erreur robot ${error.code} laissée à l'accostage (nouvel essai) ou antérieure à ce trajet",
                ),
                mapOf(
                    "code" to error.code,
                    "robotErrorTime" to error.timestamp,
                    "routeStartedAt" to host.routes.routeStartedAt,
                    "phase" to state.value.robotRoute.phase.name,
                ),
            )
        }
        if (state.value.robotRoute.running && !host.remoteLegActive && !dockError) {
            val contact = BumperEvents.confirmsContact(error)
            // Proposal first: it uses the route's fused heading, cleared by the STOP.
            if (contact) host.safetyTests.proposeRouteCollision()
            // Bypass: immediate stop; the tracking turns the blades off, backs off and repairs the remaining route.
            val pose = if (contact && host.routeBypassArmed && host.routeContact == null) host.safetyTests.contactPose(error.code) else null
            if (contact && host.routeContact != null) {
                // Bounce of the same contact before it is handled: stop repeated, bypass already planned.
                host.purgeQueuedCommands(); host.send(commands.stop(), "ROUTE_CONTACT_STOP")
            } else if (pose != null) {
                host.purgeQueuedCommands(); host.send(commands.stop(), "ROUTE_CONTACT_STOP")
                host.routeContact = pose
                event(
                    "route_contact",
                    tr("Bumper contact (${error.code}): stopping, bypass being prepared", "Contact bumper (${error.code}) : arrêt, contournement en préparation"),
                    mapOf("code" to error.code, "x" to pose.x, "y" to pose.y, "heading" to pose.heading),
                )
            } else {
                val reason = if (contact) {
                    tr("Bumper contact (${error.code}): robot stopped, blades OFF", "Contact bumper (${error.code}) : robot arrêté, lames OFF")
                } else {
                    tr("Robot error ${error.code}", "Erreur robot ${error.code}")
                }
                host.requestStop(false, reason)
            }
        }
        if (BumperEvents.latchedFault(error)) {
            host.safetyTests.clearBumperValidation()
            update { it.copy(teach = it.teach.copy(contactValidated = false)) }
        }
        if (state.value.manualActive) {
            // Contact while driving: STOP, and the obstacle sheet (recorded above) replaces the critical alert.
            if (BumperEvents.confirmsContact(error)) {
                host.stopManual(tr("Bumper contact (${error.code}): robot stopped, obstacle to check", "Contact pare-chocs (${error.code}) : robot arrêté, obstacle à vérifier"))
            } else {
                alerts.alert(AlertKind.UNEXPECTED_STOP, Severity.CRITICAL, tr("Control stopped: robot error ${error.code}", "Pilotage arrêté : erreur robot ${error.code}"))
                host.stopManual(tr("Robot error ${error.code}", "Erreur robot ${error.code}"))
            }
        }
        event(
            "robot_error",
            tr("Robot error ${error.code}", "Erreur robot ${error.code}"),
            mapOf("code" to error.code, "source" to error.source, "robotErrorTime" to error.timestamp),
        )
        onActivityRobotError(error)
    }

    private fun onActivityRobotError(error: RobotError) {
        host.borderFrontal.onRobotError(error)
        if (state.value.teach.running && BumperEvents.confirmsContact(error)) {
            host.safetyTests.validateBumper(host.connectionId)
            update { it.copy(teach = it.teach.copy(contactValidated = true)) }
            host.safetyTests.finishObstacle(
                "CONTACT_DETECTED",
                tr("Collision reported (${error.code}): STOP requested; check the physical stop", "Collision rapportée (${error.code}) : STOP demandé ; vérifier l'arrêt physique"),
            )
        } else if (state.value.teach.running) {
            host.safetyTests.finishObstacle("ABORTED", tr("Robot error ${error.code}", "Erreur robot ${error.code}"))
        }
        if (state.value.navTest.running) {
            if (BumperEvents.confirmsContact(error)) {
                // Move to a point with blades OFF: back-off, then a new path around the recorded obstacle.
                val nav = host.navigation
                val pose = if (nav.navMapPlan?.physicalGuard == true && !nav.navConfig.tonte && !nav.navConfig.tracing && nav.navCourse == null && nav.navContact == null) {
                    host.safetyTests.contactPose(error.code)
                } else {
                    null
                }
                host.recovery.captureLocalIncident(error.code)
                if (pose != null && host.localIncidentPending && state.value.navTest.running) {
                    nav.navContact = pose
                } else {
                    host.stopNavTest(tr("Bumper contact (${error.code}): robot stopped, obstacle recorded", "Contact bumper (${error.code}) : robot arrêté, obstacle enregistré"))
                }
            } else {
                host.stopNavTest(tr("Robot error ${error.code}", "Erreur robot ${error.code}"))
            }
        }
    }

    /** Map transfer in progress, then base position read from the robot messages. */
    private fun onMapAndStation(message: LubaMsg) {
        host.mapReader.accept(message)
        if (!host.mapReader.reading && state.value.mammotionMap.complete) {
            val station = host.stationReader.accept(message)
            if (station != null && station != state.value.mammotionMap.station) {
                // The cache only receives the Mammotion map, never the corrected map.
                val map = state.value.mammotionMap.copy(station = station)
                update { it.withMammotionMap(map) }
                host.persistence.cacheMammotionMap(map)
            }
        } else {
            host.stationReader.accept(message)
        }
    }

    /** Camera state, robot perception map and sensor probe slots carried by [message]. */
    private fun onPerception(message: LubaMsg) {
        if (cameraObserver.accept(message, Clock.now())) {
            val camera = cameraObserver.value
            if (message.hasMul() && (message.mul.hasSetLampRsp() || message.mul.hasGetLampRsp())) {
                event(
                    "headlamp",
                    tr("Headlamp: ${camera.headlampLabel}", "Phare : ${camera.headlampLabel}"),
                    mapOf("on" to camera.headlampOn, "result" to camera.headlampResult, "reportStatus" to camera.headlampStatus),
                )
            }
            if (message.hasMul() && message.mul.hasSetVideoAck()) {
                val ack = CameraRobotState.ackLabel(camera.lastAck)
                event("camera", tr("Camera: vi_switch $ack", "Caméra : vi_switch $ack"), mapOf("code" to camera.lastAck))
            }
            update { it.copy(camera = camera) }
        }
        perceptionMaps.accept(message, Clock.now(), reducer.value.robotState)?.let { frame ->
            update { it.copy(perceptionMap = frame) }
            event(
                "perception_map",
                tr("Robot perception map: ${frame.info.label}", "Carte de perception du robot : ${frame.info.label}"),
                mapOf(
                    "format" to frame.info.format,
                    "width" to frame.info.width,
                    "height" to frame.info.height,
                    "bytes" to frame.info.bytes,
                    "robotState" to frame.robotState,
                    "count" to frame.count,
                    "imageBase64" to frame.image.takeIf { it.isNotEmpty() && it.size <= PerceptionMapObserver.LOG_BYTES }
                        ?.let { Base64.getEncoder().encodeToString(it) },
                ),
            )
        }
        if (host.sensorProbe.isRunning) {
            val changed = host.sensorProbe.accept(message, Clock.now())
            update { it.copy(sensorProbe = host.sensorProbe.snapshot()) }
            changed.forEach { (slot, raw) ->
                val stateLabel = SensorSlot.stateLabel(raw)
                event(
                    "sensor_probe_slot",
                    tr("${slot.label}: $stateLabel", "${slot.label} : $stateLabel"),
                    mapOf("slot" to slot.name, "raw" to raw, "sensorStatus" to message.sys.toappReportData.dev.sensorStatus),
                )
            }
        }
    }

    /** Robot model reported for the first time or changed: saved and logged with its cutting height range. */
    private fun onProductType() {
        reducer.value.productType?.takeIf { it != state.value.productType }?.let { code ->
            host.persistence.onProductTypeReported(code, reducer.value.productName)
        }
    }

    /** Accepted report carrying the device state: bumper rest, bumper health and blade state checks. */
    private fun onDeviceState() {
        val blades = host.blades
        host.devicePrevious = host.lastTelemetry; blades.bladeDeviceAt = host.lastTelemetry
        observeBumperRest(reducer.value)
        if (state.value.teach.running && TeachSafety.bumperHealthAlert(host.guardSensors(reducer.value.sensorStatus))) {
            host.safetyTests.finishObstacle(
                "ABORTED",
                tr("Bumper health alert: STOP requested; contact not confirmed", "Alerte de santé bumper : STOP demandé ; contact non confirmé"),
            )
        }
        if (state.value.navTest.running && TeachSafety.bumperHealthAlert(host.guardSensors(reducer.value.sensorStatus))) {
            host.stopNavTest(tr("Bumper health alert", "Alerte de santé bumper"))
        }
        val bladeBits = (reducer.value.sensorStatus ?: 0) shr 9 and 7
        if (blades.bladeOffWrittenAt > 0 && host.lastTelemetry >= blades.bladeOffWrittenAt && bladeBits == 0) {
            blades.bladeStopVerified = true; blades.bladeMayBeOn = false; blades.bladeOffPending = false
            update { it.copy(bladeStatus = tr("Blades OFF state received after the OFF command", "État lames OFF reçu après la commande OFF")) }
            if (blades.bladeTestId.isNotBlank() && !blades.bladeMayBeOn) {
                val detail = if (blades.bladeOnObserved) {
                    tr("OFF reported after the command. ON state observed during the test.", "OFF rapporté après commande. État ON observé pendant le test.")
                } else {
                    tr(
                        "OFF reported after the command. No ON state observed; rotation not demonstrated.",
                        "OFF rapporté après commande. Aucun état ON observé ; rotation non démontrée.",
                    )
                }
                blades.recordBladeResult(if (blades.bladeOnObserved) "ON_AND_OFF_REPORTED" else "OFF_REPORTED_ON_UNCONFIRMED", detail)
            }
        }
        if (state.value.bladeTestActive) {
            if (bladeBits == 1) blades.bladeOnObserved = true
            if (bladeBits > 1) host.stopBladeTest(tr("Raw blade state not recognized", "État lames brut non reconnu"))
            val sensorsBad = (host.guardSensors(reducer.value.sensorStatus) ?: 7) and 7 != 0
            if (reducer.value.robotState !in listOf(11, 20) || !SelfCheck.nominal(reducer.value.selfCheck) || sensorsBad) {
                host.stopBladeTest(tr("Mammotion state/protection changed", "État/protection Mammotion changé"))
            }
        }
    }

    /**
     * Bumper slot at rest on a validated model ([BumperRest]): learnt when it reads "alert" (1) from
     * the connection on, robot ready, no collision lock nor contact, no motion driven by the app; forgotten for the rest
     * of the connection as soon as it reads another value. Logged with the raw `sensor_status`.
     */
    private fun observeBumperRest(t: Telemetry) {
        if (!ModelSupport.motionValidated(state.value.selected?.name)) return
        val idle = !alerts.motionActive() && !state.value.borderFrontal.running && !host.remoteLegActive
        when (host.bumperRest.observe(t.sensorStatus, t.robotState, t.selfCheck, idle, contactThisConnection)) {
            BumperRest.Change.LEARNT -> {
                update { it.copy(bumperRest = host.bumperRest.value) }
                event(
                    "bumper_rest_learnt",
                    tr(
                        "Bumper reads \"alert\" at rest since the connection, no contact: kept as this robot's resting value for the connection",
                        "Pare-chocs en « alerte » au repos depuis la connexion, sans contact : gardé comme valeur de repos du robot pour la connexion",
                    ),
                    mapOf("sensorStatus" to t.sensorStatus, "bumperRest" to host.bumperRest.value, "robotState" to t.robotState, "selfCheck" to t.selfCheck),
                )
            }
            BumperRest.Change.FORGOTTEN -> {
                update { it.copy(bumperRest = 0) }
                event(
                    "bumper_rest_forgotten",
                    tr(
                        "Bumper value changed: resting value forgotten until the next connection",
                        "Valeur du pare-chocs changée : valeur de repos oubliée jusqu'à la prochaine connexion",
                    ),
                    mapOf("sensorStatus" to t.sensorStatus, "robotState" to t.robotState, "selfCheck" to t.selfCheck, "contact" to contactThisConnection),
                )
            }
            null -> Unit
        }
    }

    /** Lift (sensors or wheel progress) and slipping, from the accepted report [t]. */
    private fun checkLift(message: LubaMsg, t: Telemetry) {
        val liftNow = SystemClock.elapsedRealtime()
        val sensorLift = t.sensorStatus?.let { liftGuard.sensors(it, liftNow) }
        val wheelLift = if (message.sys.toappReportData.locationsCount > 0 && t.x != null && t.y != null) {
            liftGuard.position(Point(t.x, t.y), liftNow)
        } else {
            null
        }
        (sensorLift ?: wheelLift)?.let { liftDetected(it, if (sensorLift != null) "sensor_status" else "wheel_progress") }
        if (sensorLift == null && wheelLift == null && liftGuard.slipping) {
            difficulties.recordDifficulty(
                DifficultyKind.SLIP,
                tr("Slipping: %.0f %% of the usual progress", "Patinage : %.0f %% de la progression habituelle")
                    .format(I18n.locale, (liftGuard.progressRatio ?: 0.0) * 100),
            )
        }
    }

    /** Immediate stop on lift: critical alert, zero-speed STOP and end of any activity in progress. */
    private fun liftDetected(reason: String, source: String) {
        val t = state.value.telemetry
        // Joystick stopped by the wheels without progress: often the bumper pushing against an object. Its 1014 comes with
        // the next error read: same grace window as a collision protection, so the contact is still logged on the map.
        val manualStall = source == "wheel_progress" && state.value.manualActive
        event(
            "lift_detected",
            reason,
            mapOf("source" to source, "sensorStatus" to t.sensorStatus, "x" to t.x, "y" to t.y, "robotState" to t.robotState, "selfCheck" to t.selfCheck),
        )
        liftGuard.reset()
        lastLiftAt = SystemClock.elapsedRealtime()
        val routeRunning = state.value.robotRoute.running
        val willLiftResume = routeRunning && source == "error_code" && SmartFeatures.liftResume
        host.requestStop(false, reason, willAutoResume = willLiftResume)
        // Lift reported by the robot itself during a mowing: optional automatic resume ([LiftResume]).
        if (routeRunning && source == "error_code") {
            host.routes.planLiftResume(reason, if (t.x != null && t.y != null) Point(t.x, t.y) else null)
        }
        alerts.alert(AlertKind.LIFTED, Severity.CRITICAL, reason, holding = willLiftResume)
        if (manualStall) {
            host.manualDrive.armStallContactGrace(SystemClock.elapsedRealtime())
            if (state.value.ready && !host.closing) host.send(commands.errorQuery(), "MANUAL_STALL_ERRORS")
        }
    }

    /** Telemetry statistics, driven trace and navigation test trail, from the accepted report [t]. */
    private fun recordTrails(message: LubaMsg, previousTelemetry: Telemetry, t: Telemetry) {
        host.telemetryStats.observe(previousTelemetry, t)
        if (t.x != null && t.y != null) {
            if (message.sys.toappReportData.locationsCount > 0 && state.value.driven?.paused == false) {
                host.mapEdits.addDrivenPoint(t.x, t.y, t.rtkFix)
            }
            if (state.value.navTest.running && message.sys.toappReportData.locationsCount > 0) {
                val sample = NavSample(t.x, t.y, t.heading, SystemClock.elapsedRealtime() - host.navigation.navStarted)
                val previous = state.value.navTest.trail.lastOrNull()
                update { current ->
                    current.copy(
                        navTest = current.navTest.copy(
                            trail = (current.navTest.trail + sample).takeLast(12000),
                            observedMeters = current.navTest.observedMeters +
                                (previous?.let { step -> hypot(sample.x - step.x, sample.y - step.y) } ?: 0.0),
                        ),
                    )
                }
            }
        }
    }

    /** State or protection change from [previousTelemetry] to [t]: logged, self-check details requested when blocked. */
    private fun onStateChange(previousTelemetry: Telemetry, t: Telemetry) {
        if (previousTelemetry.robotState != t.robotState || previousTelemetry.selfCheck != t.selfCheck || previousTelemetry.sensorStatus != t.sensorStatus) {
            event(
                "robot_state_change",
                tr("State / protection change", "Changement état / protection"),
                mapOf(
                    "beforeState" to previousTelemetry.robotState,
                    "state" to t.robotState,
                    "selfCheck" to t.selfCheck,
                    "selfCheckName" to SelfCheck.name(t.selfCheck),
                    "sensorStatus" to t.sensorStatus,
                ),
            )
            // Undocumented protection (25, on 2026-10-14): request the self-check details (read-only, response
            // logged as protobuf_decoded). Never during tracking handed over to the gateway (no write from the pilot).
            if (previousTelemetry.selfCheck != t.selfCheck && StopUnlock.blocked(t.selfCheck) && !host.remoteLegActive) {
                host.send(commands.selfCheckInfo(), "SELF_CHECK_INFO")
            }
            if (previousTelemetry.selfCheck != t.selfCheck && host.manualDrive.edgeLatchIgnored(t)) {
                event(
                    "off_map_latch_ignored",
                    tr(
                        "Self-check 25 beyond the mapped zones or at a no-go zone: ignored for blade-OFF moves",
                        "Self-check 25 hors des zones cartographiées ou contre une zone interdite : ignoré pour les déplacements lames arrêtées",
                    ),
                    mapOf("x" to t.x, "y" to t.y, "sensorStatus" to t.sensorStatus),
                )
            }
        }
    }

    private fun logTelemetry(message: LubaMsg, t: Telemetry) {
        event(
            "telemetry",
            tr("State / position received", "État / position reçus"),
            mapOf(
                "batteryPercent" to t.battery,
                "robotState" to t.robotState,
                "sensorStatus" to t.sensorStatus,
                "selfCheck" to t.selfCheck,
                "xMeters" to t.x,
                "yMeters" to t.y,
                "headingDegrees" to t.heading,
                "rawCompassHeadingDegrees" to t.rawHeading,
                "positionType" to t.positionType,
                "rtkStatus" to t.rtkStatus,
                "positioningLevel" to t.positioningLevel,
                "firmware" to t.firmware,
                "heightMoving" to t.heightMoving,
                "heightTargetMm" to t.heightTargetMm,
                "bladeHeightMm" to t.bladeHeightMm,
                "cutterRpm" to t.cutterRpm,
                "hasDeviceState" to message.sys.toappReportData.hasDev(),
                "hasPosition" to (message.sys.toappReportData.locationsCount > 0),
                "robotTimestamp" to message.timestamp,
                "positionRateHz" to t.positionRate,
            ),
        )
    }
}

package fr.luba.poc.ble

import android.os.SystemClock
import fr.luba.poc.Clock
import fr.luba.poc.autonomy.GatewayDetachment
import fr.luba.poc.autonomy.LegObstacle
import fr.luba.poc.autonomy.LegOutcome
import fr.luba.poc.autonomy.LegProgress
import fr.luba.poc.autonomy.LegResult
import fr.luba.poc.autonomy.LegRunner
import fr.luba.poc.autonomy.LegSpec
import fr.luba.poc.autonomy.RemoteLegs
import fr.luba.poc.gateway.GatewayLink
import fr.luba.poc.history.TrackingLink
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.Point
import fr.luba.poc.map.SignalSample
import fr.luba.poc.obstacles.LocalObstacle
import fr.luba.poc.protocol.ModelSupport
import fr.luba.poc.simulation.DeadReckoning
import fr.luba.poc.simulation.DriftRecovery
import fr.luba.poc.simulation.LinkStall
import fr.luba.poc.simulation.ManoeuvreStats
import fr.luba.poc.simulation.MissionTrail
import fr.luba.poc.simulation.ProtectionPause
import fr.luba.poc.simulation.RouteBlocked
import fr.luba.poc.simulation.RouteDrift
import fr.luba.poc.simulation.RouteProtection
import fr.luba.poc.simulation.SimEdge
import fr.luba.poc.simulation.SlideSample
import fr.luba.poc.simulation.SmartResume
import kotlinx.coroutines.delay

/**
 * Remote leg execution handed over to the ESP32/Redmi gateway ([LegRunner]): progress callbacks, outage and
 * obstacle syncing, safe hold release, and translation of [LegOutcome] into mission flow/recovery signals.
 */
internal class RemoteLegRunner(
    private val host: RobotBle,
    private val orchestrator: RouteOrchestrator,
) {
    /**
     * Tracking handed to the gateway ([LegRunner] on the Redmi): waits for its outcome while keeping
     * the map up to date (progress, trail, signal surveys), never writing to the robot. Returns the index reached like
     * `followAll`, or throws [ObstacleEncounter] / a safety stop error.
     */
    internal suspend fun runRemoteLeg(
        link: GatewayLink,
        spec: LegSpec,
        path: List<SimEdge>,
        obstacles: () -> List<LocalObstacle>,
        planned: () -> Set<String>,
        originOf: (Int) -> Int,
        navProgress: ((LegProgress) -> Unit)? = null,
    ): Int {
        // Read-only mode: the gateway writes the leg itself, out of reach of the send() barrier, so it is refused here.
        ModelSupport.refusal(host.state.value.selected?.name)?.let { error(it) }
        // Move to a point ([navProgress]): progress and trail kept by the navigation screen, not by the mowing route.
        val shown = spec.shown && navProgress == null
        val callbacks = buildCallbacks(path, shown, originOf, navProgress)
        // The gateway alone writes to the robot as soon as tracking starts: nothing more is written from here
        // (hold released on any exit), and writes already queued or in flight finish first.
        host.remoteLegActive = true
        var leg: RemoteLegs.Leg? = null
        var delivered = false
        var windowAbort = false
        val result = try {
            awaitQueuedWritesCleared()
            val started = host.legs.start(spec, callbacks)
            leg = started
            // Sending impossible (link closed): nothing is handed to the gateway, no hold is set.
            if (started.result.isCompleted) {
                host.legs.release(started)
                leg = null
                started.result.await()
            }
            link.holdUntil = Long.MAX_VALUE
            onLegStarted(spec, path, shown)
            windowAbort = monitorRunningLeg(started, spec, shown, navProgress, obstacles, planned) { windowAbort = true }
            awaitLegOutcome(started, spec, path) { delivered = true }
        } finally {
            releaseLegHold(leg, link, delivered)
        }
        return handleResult(result, path, shown, windowAbort, navProgress, obstacles)
    }

    private fun buildCallbacks(
        path: List<SimEdge>,
        shown: Boolean,
        originOf: (Int) -> Int,
        navProgress: ((LegProgress) -> Unit)?,
    ): RemoteLegs.Callbacks {
        val manoeuvreStats = ManoeuvreStats(path)
        return object : RemoteLegs.Callbacks {
            override fun progress(progress: LegProgress) {
                val suffix = if (progress.orphan) {
                    tr(" · Wi-Fi lost, the robot carries on alone", " · Wi-Fi coupé, le robot poursuit seul")
                } else {
                    ""
                }
                navProgress?.let { show ->
                    show(progress.copy(status = progress.status + suffix))
                    return
                }
                if (!shown) return
                host.update { it.copy(robotRoute = it.robotRoute.copy(index = progress.index, status = progress.status + suffix)) }
                val live = host.state.value.telemetry
                val x = live.x
                val y = live.y
                // Published point (8 cm behind the centre): enough for the duration, speed and deviation of a manoeuvre.
                if (progress.index >= 1) {
                    manoeuvreStats.update(Clock.now(), progress.index - 1, if (x != null && y != null) Point(x, y) else null)
                        ?.let { host.logManoeuvre(it, "gateway") }
                }
                if (x != null && y != null && progress.index >= 1) {
                    originOf(progress.index - 1).let { origin ->
                        if (origin >= 0) orchestrator.recordMissionProgress(origin, Point(x, y))
                    }
                }
            }

            override fun sample(sample: SignalSample) = host.signalSurveys.recordSurveySample(sample)

            override fun gatewayEvent(kind: String, text: String, fields: Map<String, Any?>) {
                host.event("gateway_leg_$kind", text, fields)
                if (kind == GatewayDetachment.EVENT) host.handler.post { host.alerts.gatewayDetached(text, fields) }
                // Slide measured by the gateway during a pivot: same learning as with local tracking.
                if (kind == LegRunner.PIVOT_SLIDE_EVENT) {
                    fun num(key: String) = (fields[key] as? Number)?.toDouble()
                    val x = num("x")
                    val y = num("y")
                    val vx = num("vx")
                    val vy = num("vy")
                    val seconds = num("seconds")
                    if (x != null && y != null && vx != null && vy != null && seconds != null) {
                        val atMs = (fields["atMs"] as? Number)?.toLong() ?: Clock.now()
                        host.handler.post { host.difficulties.learnSlide(SlideSample(x, y, vx, vy, seconds, atMs), "gateway") }
                    }
                }
            }
        }
    }

    private suspend fun awaitQueuedWritesCleared() {
        val drainUntil = SystemClock.elapsedRealtime() + 4000
        while ((host.queue.any { it is RobotBle.Operation.Write } || host.current is RobotBle.Operation.Write) &&
            SystemClock.elapsedRealtime() < drainUntil
        ) {
            delay(50)
        }
        check(host.queue.none { it is RobotBle.Operation.Write } && host.current !is RobotBle.Operation.Write) {
            tr("Writes to the robot still in progress: autonomous tracking not started", "Écritures encore en cours vers le robot : suivi autonome non lancé")
        }
    }

    private fun onLegStarted(spec: LegSpec, path: List<SimEdge>, shown: Boolean) {
        if (spec.cutting && (spec.from until path.size).any { path[it].bladesOn }) host.blades.bladeMayBeOn = true
        // Task history: one more tracking handed to the gateway (compared with tracking from the pilot).
        if (shown) {
            host.update { s ->
                s.mowingRecord?.let { r ->
                    s.copy(mowingRecord = r.copy(gatewayLegs = r.gatewayLegs + 1, links = r.links + TrackingLink.GATEWAY))
                } ?: s
            }
        }
        // New tracking accepted by the gateway: the phone is back on the robot, the drop marker goes away.
        if (host.state.value.gatewayDrop != null) host.update { it.copy(gatewayDrop = null) }
        host.event(
            "gateway_leg_start",
            tr("Tracking handed to the gateway", "Suivi confié à la passerelle"),
            mapOf(
                "leg" to spec.legId, "from" to spec.from, "edges" to path.size, "shown" to shown,
                "cutting" to spec.cutting, "sampling" to spec.sampling, "obstacles" to spec.obstacles.size,
            ),
        )
    }

    private suspend fun monitorRunningLeg(
        started: RemoteLegs.Leg,
        spec: LegSpec,
        shown: Boolean,
        navProgress: ((LegProgress) -> Unit)?,
        obstacles: () -> List<LocalObstacle>,
        planned: () -> Set<String>,
        markWindowAbort: () -> Unit,
    ): Boolean {
        var windowAbort = false
        var sentObstacles = spec.obstacles
        while (!started.result.isCompleted) {
            // End of the working hours during a mowing handed to the gateway: stop requested, the outcome returns the edge reached.
            if (host.workWindowEnding && spec.watchBattery && !windowAbort) {
                windowAbort = true
                markWindowAbort()
                started.abort()
                host.event(
                    "gateway_leg_work_window",
                    tr(
                        "Mission stop (working hours or rain): tracking stop requested from the gateway",
                        "Arrêt de mission (plage horaire ou pluie) : arrêt du suivi demandé à la passerelle",
                    ),
                    mapOf("leg" to spec.legId),
                )
            }
            val now = SystemClock.elapsedRealtime()
            val live = host.state.value.telemetry
            val x = live.x
            val y = live.y
            // Route trail from the telemetry received (good Wi-Fi); the trail during the outage comes with the outcome.
            if (shown && x != null && y != null && host.positionPrevious != 0L && now - host.positionPrevious in 0..2000) {
                val here = DeadReckoning.rotationCenter(Point(x, y), live.heading)
                host.update { it.copy(robotRoute = it.robotRoute.copy(trail = MissionTrail.append(it.robotRoute.trail, here))) }
            }
            if (host.gatewayOutageSince != 0L) {
                val outage = tr(
                    "Gateway Wi-Fi lost for ${(now - host.gatewayOutageSince) / 1000} s · the robot carries on alone",
                    "Wi-Fi de la passerelle perdu depuis ${(now - host.gatewayOutageSince) / 1000} s · le robot poursuit seul",
                )
                if (navProgress != null) host.update { it.copy(navTest = it.navTest.copy(status = outage)) }
                else host.update { it.copy(robotRoute = it.robotRoute.copy(status = outage)) }
            }
            // Obstacle added or discovered during tracking: the gateway checks the trajectory against the updated list.
            val known = obstacles().map { o -> LegObstacle(o.id, o.x, o.y, o.radiusM, o.exclusionRadiusM, o.id in planned()) }
            if (known != sentObstacles) {
                if (!started.obstacles(known)) {
                    host.event(
                        "gateway_leg_obstacles_unsent",
                        tr("Obstacle list (${known.size}) not sent to the gateway", "Liste d'obstacles (${known.size}) non transmise à la passerelle"),
                    )
                }
                sentObstacles = known
            }
            delay(150)
        }
        return windowAbort
    }

    private suspend fun awaitLegOutcome(
        started: RemoteLegs.Leg,
        spec: LegSpec,
        path: List<SimEdge>,
        onDelivered: () -> Unit,
    ): LegResult = try {
        started.result.await().also { onDelivered() }
    } catch (lost: RemoteLegs.LostLeg) {
        // Edge reached: last reported progress (current edge, numbered from 1), otherwise the starting one.
        val reached = started.lastProgress?.index?.minus(1)?.coerceIn(spec.from, path.size - 1) ?: spec.from
        val msg = lost.message ?: tr("Tracking lost by the gateway", "Suivi perdu par la passerelle")
        host.event("gateway_leg_lost", msg, mapOf("leg" to spec.legId, "from" to spec.from, "index" to reached))
        throw RouteLegLost(reached, msg)
    }

    private fun releaseLegHold(leg: RemoteLegs.Leg?, link: GatewayLink, delivered: Boolean) {
        if (leg == null) {
            host.remoteLegActive = false // tracking never handed over
        } else if (host.legs.current === leg) {
            // Only the still-current tracking touches the hold: a tracking run cancelled then replaced must not release the new one's hold.
            host.remoteLegActive = false
            if (delivered) {
                link.holdUntil = 0L
            } else {
                // Outcome not received (cancellation, local failure, unreadable frame): the gateway may still be tracking, order it to stop.
                leg.abort()
                link.holdUntil = Clock.now() + RobotBle.ABORT_HOLD_MS
            }
            host.legs.release(leg)
        }
    }

    private fun handleResult(
        result: LegResult,
        path: List<SimEdge>,
        shown: Boolean,
        windowAbort: Boolean,
        navProgress: ((LegProgress) -> Unit)?,
        obstacles: () -> List<LocalObstacle>,
    ): Int {
        result.calibration?.let(host.calibration::store)
        // Stop not confirmed by the gateway (robot link, GATT write…): the robot state is uncertain, do not continue.
        if (!result.stopConfirmed && result.outcome != LegOutcome.ABORTED) {
            val detail = result.text.takeIf { it.isNotBlank() }
            val enSuffix = detail?.let { ": $it" }.orEmpty()
            val frSuffix = detail?.let { " : $it" }.orEmpty()
            error(tr("Robot stop not confirmed by the gateway (${result.outcome}$enSuffix)", "Arrêt du robot non confirmé par la passerelle (${result.outcome}$frSuffix)"))
        }
        fun mergeTrail() {
            if (result.trail.isEmpty() || navProgress != null) return
            host.update { it.copy(robotRoute = it.robotRoute.copy(trail = MissionTrail.merge(it.robotRoute.trail, result.trail))) }
        }
        host.event(
            "gateway_leg_result",
            tr("Tracking returned by the gateway: ${result.outcome}", "Suivi rendu par la passerelle : ${result.outcome}"),
            mapOf("leg" to result.legId, "index" to result.index, "text" to result.text, "stopConfirmed" to result.stopConfirmed),
        )
        if (windowAbort && result.outcome == LegOutcome.ABORTED) {
            check(result.stopConfirmed) {
                tr(
                    "Robot stop not confirmed by the gateway at the end of the working hours (${result.text})",
                    "Arrêt du robot non confirmé par la passerelle en fin de plage horaire (${result.text})",
                )
            }
            mergeTrail()
            return result.index
        }
        return when (result.outcome) {
            LegOutcome.DONE -> path.size
            LegOutcome.LOW_BATTERY -> result.index
            LegOutcome.CONTACT -> {
                mergeTrail()
                val c = requireNotNull(result.contact) { tr("Contact without pose", "Contact sans pose") }
                throw ObstacleEncounter(
                    result.index,
                    RouteContact(c.code, c.x, c.y, c.heading, c.atMs),
                    emptyList(),
                    tr("Bumper contact (${c.code})", "Contact bumper (${c.code})"),
                )
            }
            LegOutcome.OBSTACLE_ADDED -> {
                mergeTrail()
                throw ObstacleEncounter(
                    result.index,
                    null,
                    obstacles().filter { it.id in result.obstacleIds },
                    tr("Obstacle added on the route", "Obstacle ajouté sur le trajet"),
                )
            }
            LegOutcome.FAILED -> {
                // Off the trajectory (deviation, footprint outside the corridor): the mission can resume from the returned edge.
                if (DriftRecovery.recoverable(result.text)) { mergeTrail(); throw RouteDrift(result.index, result.text) }
                // Transient protection raised by the robot: the mission waits for it to clear, then resumes.
                if (ProtectionPause.pausable(result.text)) { mergeTrail(); throw RouteProtection(result.index, result.text) }
                // Wheels turning without moving: the mission can defer the segment ([SmartResume]).
                if (SmartResume.blockage(result.text)) { mergeTrail(); throw RouteBlocked(result.index, result.text) }
                // Congested Bluetooth link on the gateway, robot stop confirmed (checked above): resume like a lost tracking.
                if (LinkStall.transient(result.text)) { mergeTrail(); throw RouteLegLost(result.index, result.text, stall = true) }
                error(result.text)
            }
            LegOutcome.ABORTED -> error(tr("Autonomous tracking interrupted: ${result.text}", "Suivi autonome interrompu : ${result.text}"))
        }
    }
}

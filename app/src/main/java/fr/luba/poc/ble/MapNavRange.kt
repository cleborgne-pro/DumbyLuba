package fr.luba.poc.ble

import android.os.SystemClock
import fr.luba.poc.Clock
import fr.luba.poc.diagnostics.MapNavGuard
import fr.luba.poc.diagnostics.MotionProgressGuard
import fr.luba.poc.diagnostics.NavSafety
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.Point
import fr.luba.poc.map.RobotPose
import fr.luba.poc.protocol.Commands
import fr.luba.poc.protocol.Telemetry
import fr.luba.poc.simulation.AdaptiveSpeed
import fr.luba.poc.simulation.DeadReckoning
import fr.luba.poc.simulation.PathFollower
import fr.luba.poc.simulation.RangeArrival
import fr.luba.poc.simulation.SimEdge
import fr.luba.poc.simulation.SmartFeatures
import fr.luba.poc.simulation.TrackingTolerance
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Range of a map-navigation plan from [MapNavDrive.MapNavRun.index] with a single blade state, tracked continuously from
 * the phone until its end, an incident, or a recovery.
 */
internal class MapNavRange(
    private val host: RobotBle,
    private val runner: NavigationRunner,
    private val drive: MapNavDrive,
    private val run: MapNavDrive.MapNavRun,
) {
    private val config get() = run.config
    private val plan get() = run.plan
    private val reckoning get() = run.reckoning
    private val commands get() = host.commands
    private val state get() = host.state

    // Continuous tracking of all remaining points: pivot only at marked corners.
    private val path = plan.points.zipWithNext().map { (a, b) -> SimEdge(a, b, false) }

    // Cutting test: one range per blade state (stripe / border running, link stopped).
    private val rangeEnd = if (config.tonte) plan.bladeRangeEnd(run.index - 1) else path.size
    val endPoint = rangeEnd
    private val blades = config.tonte && plan.cutting(run.index - 1)
    private val follower = PathFollower(path, run.index - 1, rangeEnd, RangeArrival.TARGET_M).also {
        it.slide = host.difficulties.slideVelocity()
        if (run.alignAtStart) it.alignFirst()
    }
    private val speedCaps = plan.routes?.takeIf { SmartFeatures.adaptiveSpeed }?.speedZones?.caps(path).orEmpty()

    // End of range confirmed by a position measured after the stop (the robot used to stop short).
    private val arrival = RangeArrival(DeadReckoning.NAV_COMMAND_DELAY_MS)
    private var started = SystemClock.elapsedRealtime()
    private val gate = if (config.tonte) drive.startNavBladeRange(run.index, blades, config, reckoning) else null
    private val gateAt = SystemClock.elapsedRealtime()
    private var bladeObserved = !blades
    private var offPending = config.tonte && !blades && host.blades.bladeMayBeOn
    private var cutterQueryAt = 0L
    private var bestDistance = Double.POSITIVE_INFINITY
    private var bestIndex = follower.index
    private var progressAt = started
    private var nextErrorQuery = started
    private val motionProgress = MotionProgressGuard()

    private fun showPoint() = host.update {
        it.copy(navTest = it.navTest.copy(segmentIndex = run.index, status = "${plan.labels[run.index]} · point ${run.index}/${plan.points.size - 1}"))
    }

    /** Drives the range: true when its end is reached, false when it stops for an incident or a recovery. */
    suspend fun follow(): Boolean {
        showPoint()
        var finished = false
        while (true) {
            if (host.localIncidentPending) break
            drive.navTick(config, if (plan.physicalGuard) null else plan.zone)
            val now = SystemClock.elapsedRealtime()
            if (now - runner.navStarted >= config.maxDurationMs) {
                throw RobotBle.NavAbort(
                    tr(
                        "Maximum duration reached: route incomplete (point ${run.index}/${plan.points.size - 1})",
                        "Durée maximale atteinte : parcours incomplet (point ${run.index}/${plan.points.size - 1})",
                    ),
                )
            }
            val t = state.value.telemetry
            val positionAge = if (host.positionPrevious == 0L) null else now - host.positionPrevious
            NavSafety.automaticPositionFailure(positionAge, t.x, t.y)?.let { throw RobotBle.NavAbort(it) }
            if (waitOnBladeGate(now, t)) continue
            val published = Point(requireNotNull(t.x), requireNotNull(t.y))
            val reportedHeading = t.heading?.takeIf { it.isFinite() }
                ?: throw RobotBle.NavAbort(tr("Heading missing or invalid", "Cap absent ou invalide"))
            val (position, heading) = updatePoseAndPosition(published, reportedHeading)
            val headingTrusted = reckoning.headingConfirmed
            host.confirmedHeading = heading.takeIf { headingTrusted }
            checkPositionMargin(position, heading, reportedHeading, headingTrusted)
            val command = computeCommand(now, t, position, heading, headingTrusted)
            // Very short range: wait while stopped for blade confirmation rather than leaving it.
            if (command.done && blades && !bladeObserved) {
                motionProgress.reset(); progressAt = now
                host.send(commands.movement(0, 0), "NAV_WAIT_BLADES"); reckoning.sent(now, 0, 0); delay(200); continue
            }
            val arrived = if (command.done) {
                when (settleAtEnd(now, position)) {
                    true -> true
                    false -> continue
                }
            } else false
            advancePassedPoints(now, arrived)
            if (arrived) { finished = true; break }
            if (!checkGuardsAndSend(now, t, position, heading, reportedHeading, headingTrusted, command)) break
            delay(200)
        }
        return finished
    }

    /** Returns true while stopping to wait for blades to confirm OFF before driving a transit link. */
    private suspend fun waitOnBladeGate(now: Long, t: Telemetry): Boolean {
        val currentGate = gate ?: return false
        val bits = ((t.sensorStatus ?: -1) shr 9) and 7
        if (currentGate.confirmed(host.devicePrevious, bits)) {
            if (blades && !bladeObserved) {
                bladeObserved = true
                runner.recordNavSegment(
                    run.index,
                    tr("Blades running", "Lames en marche"),
                    "PASS",
                    now - gateAt,
                    tr("Rotation confirmed by the robot in ${now - gateAt} ms", "Rotation confirmée par le robot en ${now - gateAt} ms"),
                )
            }
            if (offPending) {
                offPending = false
                host.blades.bladeMayBeOn = false
                runner.recordNavSegment(
                    run.index,
                    tr("Blades stopped", "Lames arrêtées"),
                    "PASS",
                    now - gateAt,
                    tr("Stop confirmed by the robot in ${now - gateAt} ms", "Arrêt confirmé par le robot en ${now - gateAt} ms"),
                )
            }
        }
        if (offPending) {
            if (now - gateAt > 3000) {
                throw RobotBle.NavAbort(tr("Blade stop not confirmed within 3 s before the link", "Arrêt des lames non confirmé en 3 s avant la liaison"))
            }
            delay(200)
            return true
        }
        if (!blades && bits != 0) throw RobotBle.NavAbort(tr("Blades active during a link", "Lames actives pendant une liaison"))
        if (blades && bladeObserved && bits != 1) throw RobotBle.NavAbort(tr("Blade rotation interrupted", "Rotation des lames interrompue"))
        if (blades && !bladeObserved && now - gateAt > 5000) {
            throw RobotBle.NavAbort(tr("Blade rotation not confirmed within 5 s", "Rotation des lames non confirmée en 5 s"))
        }
        if (blades && now >= cutterQueryAt) {
            host.send(commands.cutterQuery(), "NAV_CUTTER_QUERY")
            cutterQueryAt = now + 2000
        }
        return false
    }

    /** Realigns dead reckoning on 1 Hz fixes and returns `(position, heading)`. */
    private fun updatePoseAndPosition(published: Point, reportedHeading: Double): Pair<Point, Double> {
        // Positions at 1 Hz: heading realigned on the travelled direction, command based on the predicted pose.
        val fixed = host.positionPrevious != run.fixAt
        if (fixed) {
            run.fixAt = host.positionPrevious
            reckoning.fix(published, reportedHeading, run.fixAt)
            host.calibration.save(reckoning)
        }
        val heading = reckoning.heading(reportedHeading)
        // Rotation centre: the published point is 8 cm behind it ([DeadReckoning.PUBLISHED_POINT_BEHIND_M]).
        val position = reckoning.measured ?: reckoning.center(published, heading)
        if (fixed) {
            run.navSlideMeter.update(position, Clock.now(), reckoning.rotationSlide)?.let { host.difficulties.learnSlide(it, "local") }
        }
        return position to heading
    }

    private fun checkPositionMargin(position: Point, heading: Double, reportedHeading: Double, headingTrusted: Boolean) {
        MapNavGuard.positionFailure(plan, position, heading, headingTrusted)?.let { reason ->
            host.event(
                "nav_margin",
                reason,
                mapOf(
                    "segment" to run.index, "x" to position.x, "y" to position.y, "heading" to heading,
                    "reportedHeading" to reportedHeading, "headingConfirmed" to headingTrusted,
                ),
            )
            throw RobotBle.NavAbort(reason)
        }
    }

    private fun computeCommand(
        now: Long,
        t: Telemetry,
        position: Point,
        heading: Double,
        headingTrusted: Boolean,
    ): PathFollower.Command {
        val predicted = reckoning.predict(now) ?: RobotPose(position, heading)
        // Heading not confirmed by motion: slow advance until the first direction measurement.
        // After a pivot: slow advance until the position that measures the heading reached.
        // Recorded outline: speed capped by the drive (closer tracking, evenly spaced recorded points).
        val chosenLinear = AdaptiveSpeed.setLinear(
            state.value.trajectorySpeedPercent,
            speedCaps,
            path,
            follower.index,
            predicted.position,
            t,
            Clock.now(),
        ).let { if (config.tracing) minOf(it, config.linearSpeed) else it }
        val linearLimit = if (!headingTrusted) minOf(chosenLinear, DeadReckoning.UNCONFIRMED_LINEAR) else reckoning.postPivotLinear(chosenLinear)
        return follower.command(
            predicted.position, predicted.headingDegrees, linearLimit,
            minOf(config.angularSpeed, Commands.MAX_ANGULAR_SPEED), reckoning.degreesPerUnit, reckoning.metersPerUnit,
            RangeArrival.APPROACH_MIN_LINEAR, follower.deviation(position), reckoning.rotationCalibrated,
        )
    }

    /** Returns true when range arrival is confirmed, false when the caller should continue the tracking loop. */
    private suspend fun settleAtEnd(now: Long, position: Point): Boolean {
        when (arrival.check(now, run.fixAt, position, follower, path[rangeEnd - 1].b)) {
            null -> {
                // Stopped: a position taken after the stop is awaited before changing the blade state.
                if (now >= nextErrorQuery) { drive.navKeepAlive(blades, config); nextErrorQuery = now + 500 }
                // Commanded stop: standing still is not a blockage.
                motionProgress.reset(); progressAt = now
                host.send(commands.movement(0, 0), "NAV_SETTLE point=$endPoint")
                reckoning.sent(now, 0, 0)
                delay(200)
                return false
            }
            false -> {
                host.event(
                    "nav_settle",
                    tr("Stopped before the point: approach resumed", "Arrêt avant le point : approche reprise"),
                    mapOf(
                        "testId" to runner.navTestId, "point" to endPoint,
                        "approach" to arrival.approaches, "distanceM" to arrival.distanceM, "remainingM" to arrival.remainingM,
                        "x" to position.x, "y" to position.y,
                    ),
                )
                return false
            }
            true -> {
                host.event(
                    "nav_arrival",
                    tr("End-of-range point confirmed by the measured position", "Point de fin de plage confirmé par la position mesurée"),
                    mapOf(
                        "testId" to runner.navTestId, "point" to endPoint,
                        "approaches" to arrival.approaches, "distanceM" to arrival.distanceM,
                        "remainingM" to arrival.remainingM, "x" to position.x, "y" to position.y,
                    ),
                )
                return true
            }
        }
    }

    private fun advancePassedPoints(now: Long, arrived: Boolean) {
        // Points passed without stopping: result recorded for each one.
        while (run.index < follower.index + 1 || (arrived && run.index <= endPoint)) {
            runner.recordNavSegment(
                run.index,
                plan.labels[run.index],
                "PASS",
                now - started,
                tr("Point passed within 15 cm or overtaken on the route", "Point franchi à moins de 15 cm ou dépassé sur le trajet"),
            )
            started = now; run.index++
            if (run.index > endPoint) break
            showPoint()
        }
    }

    /** Runs deviation, obstacle, progress and envelope guards, then sends the motion command; false breaks the range loop. */
    private fun checkGuardsAndSend(
        now: Long,
        t: Telemetry,
        position: Point,
        heading: Double,
        reportedHeading: Double,
        headingTrusted: Boolean,
        command: PathFollower.Command,
    ): Boolean {
        val edge = path[follower.index]
        val deviation = follower.deviation(position)
        val maxDeviation = TrackingTolerance.routeDeviationM(state.value.robotProfile)
        if (deviation > maxDeviation) {
            host.event(
                "nav_deviation",
                tr("Stopped: deviation from the segment", "Arrêt : écart au segment"),
                mapOf(
                    "segment" to run.index, "deviationM" to deviation, "limitM" to maxDeviation,
                    "x" to position.x, "y" to position.y, "fromX" to edge.a.x, "fromY" to edge.a.y,
                    "targetX" to edge.b.x, "targetY" to edge.b.y, "heading" to heading, "reportedHeading" to reportedHeading,
                    "headingOffset" to reckoning.headingOffset, "headingConfirmed" to headingTrusted,
                    "rawCompassHeading" to t.rawHeading, "positionAgeMs" to now - host.positionPrevious,
                ),
            )
            val limitCm = (maxDeviation * 100).roundToInt()
            val reason = tr(
                "Route deviation greater than $limitCm cm (%.1f cm measured)",
                "Écart au trajet supérieur à $limitCm cm (%.1f cm mesurés)",
            ).format(deviation * 100)
            if (plan.physicalGuard) { run.recovery = reason; return false }
            throw RobotBle.NavAbort(reason)
        }
        val blocked = MapNavGuard.unplannedObstacle(position, command.target, state.value.obstacles, runner.navPlanObstacles)
        if (blocked != null) {
            host.recovery.captureLocalIncident(0, blocked)
            return false
        }
        val distance = position.distance(edge.b)
        if (follower.index > bestIndex || distance < bestDistance - 0.03) {
            bestIndex = follower.index; bestDistance = distance; progressAt = now
        }
        val (linear, angular) = command.linear to command.angular
        if (linear == 0) progressAt = now
        if (now - progressAt > 15_000) throw RobotBle.NavAbort(tr("No progress towards the point for 15 s", "Aucune progression vers le point depuis 15 s"))
        if (motionProgress.blocked(position, host.positionPrevious, now, linear)) {
            throw RobotBle.NavAbort(tr("Presumed blockage for 3 s: bumper contact not confirmed", "Blocage présumé depuis 3 s : contact bumper non confirmé"))
        }
        // Envelope and corridor ahead of the robot, projected at most up to the anticipated target.
        val motionFailure = MapNavGuard.motionFailure(plan, position, heading, command.target, linear, angular, headingTrusted)
        if (motionFailure != null) {
            host.event(
                "nav_motion_guard",
                motionFailure,
                mapOf(
                    "segment" to run.index, "x" to position.x, "y" to position.y,
                    "heading" to heading, "reportedHeading" to reportedHeading, "linear" to linear, "angular" to angular,
                    "targetX" to command.target.x, "targetY" to command.target.y,
                ),
            )
            if (plan.physicalGuard) { run.recovery = motionFailure; return false }
            throw RobotBle.NavAbort(motionFailure)
        }
        // Bumper contact: error history polled twice per second, manual mode kept alive.
        if (now >= nextErrorQuery) { drive.navKeepAlive(blades, config); nextErrorQuery = now + 500 }
        // Link too slow (gateway): setpoints issued but no longer written, the robot stops by itself.
        val motionGap = if (host.motionWrittenAt > 0) SystemClock.elapsedRealtime() - host.motionWrittenAt else 0L
        if (linear != 0 && motionGap > 1500 && !runner.motionStarvedLogged) {
            runner.motionStarvedLogged = true
            host.event(
                "nav_motion_starved",
                tr("No motion setpoint written for $motionGap ms: link too slow", "Aucune consigne de mouvement écrite depuis $motionGap ms : liaison trop lente"),
                mapOf(
                    "testId" to runner.navTestId, "segment" to run.index, "gapMs" to motionGap,
                    "queueDepth" to host.queue.size, "viaGateway" to state.value.viaGateway,
                    "x" to position.x, "y" to position.y,
                ),
            )
        } else if (motionGap <= 1500) runner.motionStarvedLogged = false
        host.send(commands.movement(linear, angular), "NAV_MAP_MOVE linear=$linear angular=$angular point=${run.index}")
        reckoning.sent(now, linear, angular)
        return true
    }
}

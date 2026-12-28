package fr.luba.poc.ble

import android.os.SystemClock
import fr.luba.poc.Clock
import fr.luba.poc.alerts.*
import fr.luba.poc.autonomy.LegFrames
import fr.luba.poc.autonomy.LegObstacle
import fr.luba.poc.autonomy.LegSpec
import fr.luba.poc.autonomy.PivotStall
import fr.luba.poc.autonomy.RemoteLegs
import fr.luba.poc.autonomy.TurnStart
import fr.luba.poc.diagnostics.*
import fr.luba.poc.gateway.GatewayLink
import fr.luba.poc.history.MowingCalibration
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.*
import fr.luba.poc.obstacles.*
import fr.luba.poc.protocol.*
import fr.luba.poc.simulation.*
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/*
 * Tracking steps of a route mission ([RouteMission]): ranges followed from the phone or handed to the gateway,
 * battery watch and return reserve, station trips. Extension functions of the mission, whose state they share.
 */

/** Return cost as a function of robot position ([ReturnCost], [FinishPolicy]): null without a mowing measurement. */
internal fun RouteMission.returnCost(): ReturnCost? {
    if (intent != RouteIntent.FOLLOW) return null
    val record = state.value.mowingRecord ?: return null
    val autonomy = MowingCalibration.finishModel(record).first
    return ReturnCost.of(
        recharge.low,
        recharge.high,
        returnReserve,
        autonomy,
        record.speedMps,
        returnDetour,
        engine.base.distance(engine.baseApproach),
        transitAutonomyFactor = state.value.robotProfile.transitAutonomyFactor,
    )
}

/** Battery points needed to return from the robot's position ([FinishPolicy]); null without a mowing measurement. */
internal fun RouteMission.returnNeed(): Double? {
    val cost = returnCost() ?: return null
    val t = state.value.telemetry
    val here = Point(t.x ?: return null, t.y ?: return null)
    return cost.needPercent(here.distance(engine.baseApproach))
}
/** Threshold watched now: the low threshold raised by the return reserve (refreshed every 5 s), or the finish floor. */
internal fun RouteMission.batteryWatch(): Int {
    if (lowWatch!=recharge.low) return lowWatch
    val now=SystemClock.elapsedRealtime()
    if (now-reserveWatchAt>=5_000) {
        reserveWatchAt=now
        val previous=reserveWatch
        reserveWatch=returnNeed()?.let { ReturnReserve.threshold(recharge.low,recharge.high,it,returnReserve) } ?: recharge.low
        if (reserveWatch!=previous) update { it.copy(robotRoute=it.robotRoute.copy(lowWatch=reserveWatch.takeIf { w -> w>recharge.low })) }
    }
    return maxOf(lowWatch,reserveWatch)
}
/** Detour of the real return path from here (off the control loop, at the start of each range). */
internal suspend fun RouteMission.calibrateReturn() {
    if (intent!=RouteIntent.FOLLOW || lowWatch!=recharge.low) return
    val t=state.value.telemetry
    val here=Point(t.x ?: return, t.y ?: return); val heading=t.heading ?: return
    val straight=here.distance(engine.baseApproach)
    if (straight<2.0) return
    val routes=missionRoutes
    val path=withContext(Dispatchers.Default) {
        runCatching { routes.between(here,engine.baseApproach,heading,(engine.dockEntryHeading+180.0)%360.0) }.getOrNull() } ?: return
    returnDetour=ReturnReserve.detour(path.zipWithNext().sumOf { (a,b) -> a.distance(b) },straight)
    reserveWatchAt=0L
}
/** Follows path[from until to) with a single blade state, without STOP at aligned vertices.
 * Returns the index reached: `to` if the range is finished, otherwise the edge interrupted by the battery. */
internal suspend fun RouteMission.followPath(path: List<SimEdge>, from: Int, to: Int, shown: Boolean, watchBattery: Boolean = false, departure: Boolean = false,
                                             finalArrivalM: Double = if (path[to-1].b==engine.baseApproach) 0.05 else RangeArrival.TARGET_M): Int {
    if (watchBattery) {
        calibrateReturn()
        val live=state.value.telemetry
        NavSafety.tickFailure(SystemClock.elapsedRealtime()-devicePrevious,live.battery,host.guardSensors(live.sensorStatus),true,RouteRecharge.RESERVE_PERCENT)?.let { error(it) }
        if (requireNotNull(live.battery) <= batteryWatch() || workWindowEnding) return from
    }
    val blades = cutting && path[from].bladesOn
    check((from until to).all { (cutting && path[it].bladesOn) == blades }) { tr("Inconsistent blade range", "Plage de lames incohérente") }
    showRangeIndex(shown, blades, from)
    // Manual mode (state 20) also with blades OFF: the firmware only publishes the bumper contact
    // (-1014) that way (obstacle test of 10-08). Except when leaving the station.
    val bumperWatch = !departure
    if ((blades || bumperWatch) && state.value.telemetry.robotState != 20) {
        if (blades) bladeMayBeOn = true
        host.send(commands.manualMow(1,0,heightMm),"ROUTE_MANUAL_MODE")
        val modeDeadline = SystemClock.elapsedRealtime()+3000
        while (state.value.telemetry.robotState != 20) {
            check(state.value.ready && !closing && log.healthy && SystemClock.elapsedRealtime() < modeDeadline) {
                if (blades) {
                    tr("Manual mowing mode not confirmed", "Mode tonte manuelle non confirmé")
                } else {
                    tr(
                        "Bumper detection inactive: manual mode with blades OFF not confirmed",
                        "Détection bumper inactive : mode manuel lames OFF non confirmé",
                    )
                }
            }
            delay(200)
        }
    }
    // Stop only when the blade state changes; OFF confirmed before any link.
    host.send(commands.stop(),"ROUTE_WAYPOINT_STOP")
    routeReckoning.sent(SystemClock.elapsedRealtime(),0,0)
    val bladeGate = RouteBladeGate.unique("ROUTE_BLADES_${from}_${if (blades) "ON" else "OFF"}",blades)
    routeBladeGate = bladeGate
    bladeMayBeOn = bladeMayBeOn || blades
    host.send(if (blades || !bumperWatch) commands.manualBlades(blades,heightMm) else commands.manualMow(1,0,heightMm),bladeGate.label)
    return followRange(TrackedRange(this, path, from, to, finalArrivalM, shown, watchBattery, departure, blades, bladeGate))
}

/** Range progress on the mowing bar: edge reached and blade state. */
private fun RouteMission.showRangeIndex(shown: Boolean, blades: Boolean, index: Int) {
    if (!shown) return
    val modeLabel = if (blades) tr("Cutting", "Coupe") else tr("Transit blades OFF", "Transit lames OFF")
    update { it.copy(robotRoute = it.robotRoute.copy(index = index + 1, status = "$modeLabel · ${index + 1}/${routeEdges.size}")) }
}

/**
 * State of one range of [followPath], from its blade command to its end: follower, arrival, progress, blade and height
 * confirmations, keep-alive timers and the protection latch.
 */
private class TrackedRange(mission: RouteMission, val path: List<SimEdge>, val from: Int, val to: Int, finalArrivalM: Double,
                           val shown: Boolean, val watchBattery: Boolean, val departure: Boolean, val blades: Boolean,
                           val bladeGate: RouteBladeGate) {
    val bumperWatch = !departure
    val begin = SystemClock.elapsedRealtime()
    val meters = (from until to).sumOf { path[it].meters }
    // Long range (full border): proportional budget, at least 5 cm/s on average.
    val budgetMs = 120_000L + (meters/0.05*1000).toLong()
    val motionProgress=MotionProgressGuard()
    // First motion command of the range: rotation started progressively from standstill ([TurnStart]).
    var motionStart = -1L
    val pivotStall = PivotStall()
    // Slip map re-read on every range: pivots already measured during the mission are used right away.
    val follower=PathFollower(path,from,to,finalArrivalM).also { it.slide = mission.difficulties.slideVelocity(); mission.routeReckoning.slide = it.slide }
    val manoeuvreStats = ManoeuvreStats(path)
    val returnFrom=ReturnDrift.returnFrom(path,mission.engine.baseApproach)
    // End of range confirmed by a position measured after the stop (except the base approach,
    // followed by docking): the next range starts at the real corner.
    val arrival = if (path[to-1].b==mission.engine.baseApproach) null else RangeArrival(DeadReckoning.ROUTE_COMMAND_DELAY_MS)
    var fixAt=0L
    var progressAt = begin; var best = Double.POSITIVE_INFINITY; var bestIndex = from
    var bladeObserved = !blades; var keepalive = 0L; var queryAt = 0L
    val heightSince = Clock.now()
    val heightBudgetMs = HeightSequence.timeoutMs(mission.state.value.telemetry.bladeHeightMm, mission.heightMm)
    var heightReady = !blades || mission.state.value.robotProfile.fixedCutHeight
    /** Protection raised while waiting for the contact code: time and stop reason if no contact follows. */
    var latch: Pair<Long,String>? = null
}

/** The loop of [followPath] over [range]: returns `to` at its end, or the edge where the battery or the working hours stop it. */
private suspend fun RouteMission.followRange(range: TrackedRange): Int = with(range) {
    // Bumper contact on the main edges: bypass rather than stopping the mission.
    routeBypassArmed = shown
    try { while (true) {
        val now = SystemClock.elapsedRealtime()
        routeContact?.let { contact -> throw ObstacleEncounter(follower.index, contact, emptyList(), tr("Bumper contact (${contact.code})", "Contact bumper (${contact.code})")) }
        check(state.value.ready && !closing && log.healthy && queue.size <= 4) { tr("BLE interrupted or queue saturated", "BLE interrompu ou file saturée") }
        val live = state.value.telemetry
        NavSafety.automaticPositionFailure(now-positionPrevious,live.x,live.y)?.let { error(it) }
        NavSafety.tickFailure(now-devicePrevious,live.battery,host.guardSensors(live.sensorStatus),true,RouteRecharge.RESERVE_PERCENT)?.let { error(it) }
        if (waitOnProtection(range, now, live)) continue
        val published = Point(requireNotNull(live.x),requireNotNull(live.y))
        val reportedHeading = requireNotNull(live.heading).also { check(it.isFinite()) }
        val bladeBits = (requireNotNull(live.sensorStatus) shr 9) and 7
        if (blades && bladeGate.confirmed(devicePrevious,bladeBits)) bladeObserved = true
        if (!blades && bladeGate.confirmed(devicePrevious,bladeBits)) bladeMayBeOn = false
        if (!blades && !(bladeGate.confirmed(devicePrevious, bladeBits))) {
            check(now - begin < 3000) { tr("Blade stop not confirmed", "Arrêt lames non confirmé") }
            delay(200); continue
        }
        if (ensureHeightReady(range, now, live, bladeBits)) continue
        if (watchBattery && requireNotNull(live.battery) <= batteryWatch()) {
            host.purgeQueuedCommands(); host.send(commands.stop(), "ROUTE_LOW_BATTERY_STOP")
            return@with follower.index
        }
        // End of the working hours: same stop as the low threshold, then return to base.
        if (watchBattery && workWindowEnding) {
            host.purgeQueuedCommands(); host.send(commands.stop(), "ROUTE_WORK_WINDOW_STOP")
            return@with follower.index
        }
        if (blades && bladeObserved) check(bladeBits == 1) { tr("Blade rotation interrupted", "Rotation des lames interrompue") }
        if (blades) check(bladeObserved || now-begin < 5000) { tr("Blade rotation not confirmed", "Rotation lames non confirmée") }
        // Positions at 1 Hz: command on the predicted pose, checks on the measured pose.
        // Published heading realigned on the direction travelled (the LUBA 2 may publish a wrong heading when stopped).
        val fixed = positionPrevious != fixAt
        if (fixed) { fixAt = positionPrevious; routeReckoning.fix(published,reportedHeading,fixAt); calibration.save(routeReckoning) }
        val heading = routeReckoning.heading(reportedHeading)
        // Rotation centre: the published point is 8 cm behind it ([DeadReckoning.PUBLISHED_POINT_BEHIND_M]).
        val position = routeReckoning.measured ?: routeReckoning.center(published,heading)
        if (fixed) routeSlideMeter.update(position,Clock.now(),routeReckoning.rotationSlide)?.let { difficulties.learnSlide(it,"local") }
        val headingTrusted = routeReckoning.headingConfirmed
        confirmedHeading = heading.takeIf { headingTrusted }
        val predicted = routeReckoning.predict(now) ?: RobotPose(position,heading)
        val previousIndex = follower.index
        val speedPercent = state.value.trajectorySpeedPercent
        // Heading not confirmed, or pivot not measured yet: slow advance until the next position.
        val setLinear = AdaptiveSpeed.setLinear(speedPercent,speedCaps.of(path),path,follower.index,predicted.position,live,Clock.now())
        val linearLimit = if (!headingTrusted) minOf(setLinear, DeadReckoning.UNCONFIRMED_LINEAR) else routeReckoning.postPivotLinear(setLinear)
        val command = follower.command(predicted.position,predicted.headingDegrees,linearLimit,
            PathFollower.angularLimit(speedPercent),routeReckoning.degreesPerUnit,routeReckoning.metersPerUnit,
            RangeArrival.APPROACH_MIN_LINEAR,follower.deviation(position),routeReckoning.rotationCalibrated)
        if (follower.index != previousIndex) showRangeIndex(shown, blades, follower.index)
        manoeuvreStats.update(Clock.now(), follower.index, position)?.let { host.logManoeuvre(it, "local") }
        if (shown) (routeOrigins?.get(follower.index) ?: follower.index).let { origin -> if (origin >= 0) recordMissionProgress(origin, position) }
        val edge = path[follower.index]
        // Return to base: drift tolerated up to 1 m, chassis within the safe surface and outside the base zone.
        val sliding = routeSlide.update(follower.pivoting,position,follower.deviation(position))
        ReturnDrift.failure(
            follower.deviation(position), follower.index, follower.index >= returnFrom, position, routeBaseZone, sliding,
            maxDeviationM = TrackingTolerance.routeDeviationM(state.value.robotProfile),
        ) { p -> missionRoutes.bodySafe(p) }?.let { if (DriftRecovery.recoverable(it)) throw RouteDrift(follower.index, it) else error(it) }
        if (signalSurveys.surveyContours.isNotEmpty() && shown && edge.cutting && state.value.robotRoute.phase == RoutePhase.FOLLOWING) {
            Clock.now().let { now -> SignalCoverage.sample(live,now,signalSurveys.surveyContours,RobotTilt.current(now)) }
                ?.let(signalSurveys::recordSurveySample)
        }
        update { it.copy(robotRoute=it.robotRoute.copy(trail=MissionTrail.append(it.robotRoute.trail,position))) }
        if (command.done) {
            // Very short range: wait for blade confirmation while stopped rather than failing.
            if (blades && !bladeObserved) { host.send(commands.movement(0,0),"ROUTE_WAIT_BLADES"); routeReckoning.sent(now,0,0); delay(200); continue }
            when (RangeArrival.settle(arrival,now,fixAt,position,follower,path[to-1].b)) {
                null -> {
                    // Commanded stop: normal immobility, blades and bumper detection kept alive.
                    motionProgress.reset(); progressAt = now
                    if (blades && now>=keepalive) { host.send(commands.manualBlades(true,heightMm),"ROUTE_BLADES_KEEPALIVE",periodic=true); keepalive=now+600 }
                    if (!blades && bumperWatch && now>=keepalive) { host.send(commands.manualMow(1,0,heightMm),"ROUTE_BUMPER_KEEPALIVE_OFF",periodic=true); keepalive=now+500 }
                    if (now>=queryAt) { host.send(commands.errorQuery(),"ROUTE_ERRORS",periodic=true); queryAt=now+500 }
                    host.send(commands.movement(0,0),"ROUTE_SETTLE $to"); routeReckoning.sent(now,0,0); delay(200); continue
                }
                false -> {
                    event(
                        "route_settle",
                        tr("Stopped before the end-of-range point: approach resumed", "Arrêt avant le point de fin de plage : approche reprise"),
                        mapOf(
                            "edge" to to, "approach" to arrival?.approaches, "distanceM" to arrival?.distanceM,
                            "remainingM" to arrival?.remainingM, "x" to position.x, "y" to position.y,
                        ),
                    )
                    continue
                }
                true -> break
            }
        }
        val distance = position.distance(edge.b)
        if (follower.index > bestIndex || distance < best-0.03) { bestIndex=follower.index; best=distance; progressAt=now }
        val linear = command.linear
        if (motionStart < 0 && (linear != 0 || command.angular != 0)) motionStart = now
        val angular = TurnStart.limit(command.angular, now - motionStart)
        when (pivotStall.update(now, linear, angular, reportedHeading)) {
            PivotStall.Verdict.BLOCKED -> throw RouteBlocked(follower.index, TurnStart.blocked(follower.index + 1))
            PivotStall.Verdict.RETRY -> {
                event(
                    "route_turn_retry",
                    tr(
                        "No rotation for ${TurnStart.STALL_MS / 1000} s: spin asked again (${pivotStall.retried}/${TurnStart.STALL_RETRIES})",
                        "Aucune rotation depuis ${TurnStart.STALL_MS / 1000} s : pivot redemandé (${pivotStall.retried}/${TurnStart.STALL_RETRIES})",
                    ),
                    mapOf("edge" to follower.index + 1, "x" to position.x, "y" to position.y, "heading" to reportedHeading),
                )
                host.send(commands.movement(0, 0), "ROUTE_TURN_RETRY")
                routeReckoning.sent(now, 0, 0)
                delay(TurnStart.STALL_PAUSE_MS)
                motionStart = -1L
                progressAt = SystemClock.elapsedRealtime()
                continue
            }
            PivotStall.Verdict.TURNING -> Unit
        }
        if (linear == 0) progressAt = now
        if (now - progressAt >= 15000) {
            val msg = tr("No progress for 15 s (edge ${follower.index + 1})", "Absence de progression depuis 15 s (arête ${follower.index + 1})")
            throw RouteBlocked(follower.index, msg)
        }
        check(now - begin < budgetMs) { tr("Range too long: %.0f m not covered in %d s", "Plage trop longue : %.0f m non parcourus en %d s").format(meters, budgetMs / 1000) }
        if (motionProgress.blocked(position, positionPrevious, now, linear)) {
            val msg = tr(
                "Presumed blockage: no translation for 3 s, bumper contact not confirmed",
                "Blocage présumé : aucune translation depuis 3 s, contact bumper non confirmé",
            )
            throw RouteBlocked(follower.index, msg)
        }
        guardNextStep(range, position, heading, headingTrusted, linear, angular, command.stopDistanceM)
        if (blades && now>=keepalive) { host.send(commands.manualBlades(true,heightMm),"ROUTE_BLADES_KEEPALIVE"); keepalive=now+600 }
        if (!blades && bumperWatch && now>=keepalive) { host.send(commands.manualMow(1,0,heightMm),"ROUTE_BUMPER_KEEPALIVE_OFF"); keepalive=now+500 }
        // Bumper contact read from the error history: polled twice per second.
        if (now>=queryAt) { host.send(commands.errorQuery(),"ROUTE_ERRORS"); queryAt=now+500 }
        host.send(commands.movement(linear,angular),"ROUTE_MOVE ${follower.index} $linear $angular")
        routeReckoning.sent(now,linear,angular)
        delay(200)
    } } finally { routeBypassArmed = false }
    host.purgeQueuedCommands(); host.send(commands.stop(), "ROUTE_SEGMENT_STOP")
    routeReckoning.sent(SystemClock.elapsedRealtime(),0,0)
    calibration.save(routeReckoning, force = true)
    to
}

/** Confirms target cutting height before cutting resumes; returns `true` when the caller should keep waiting. */
private suspend fun RouteMission.ensureHeightReady(range: TrackedRange, now: Long, live: Telemetry, bladeBits: Int): Boolean = with(range) {
    if (heightReady) return@with false
    if (HeightSequence.reached(live, heightMm, heightSince)) {
        heightReady = true
        event("route_height", tr("Height $heightMm mm reported before cutting", "Hauteur $heightMm mm rapportée avant la coupe"), mapOf("waitMs" to now - begin))
        return@with false
    }
    check(now - begin < heightBudgetMs) {
        tr("Height $heightMm mm not reported (${live.bladeHeightMm ?: "—"} mm)", "Hauteur $heightMm mm non rapportée (${live.bladeHeightMm ?: "—"} mm)")
    }
    if (blades && bladeObserved) check(bladeBits == 1) { tr("Blade rotation interrupted", "Rotation des lames interrompue") }
    if (shown) {
        update {
            it.copy(
                robotRoute = it.robotRoute.copy(
                    status = tr(
                        "Setting height $heightMm mm · ${live.bladeHeightMm ?: "—"} mm reported",
                        "Réglage hauteur $heightMm mm · ${live.bladeHeightMm ?: "—"} mm rapportés",
                    ),
                ),
            )
        }
    }
    progressAt = now
    delay(200)
    return@with true
}

/** Projects the next step ahead of the robot and checks obstacle intrusion and safe corridor containment. */
private fun RouteMission.guardNextStep(
    range: TrackedRange,
    position: Point,
    heading: Double,
    headingTrusted: Boolean,
    linear: Int,
    angular: Int,
    stopDistanceM: Double,
) = with(range) {
    val rad = Math.toRadians(heading)
    // Projection ahead of the robot: distance covered before the next position (1 Hz)
    // and the reaction, bounded by the next stop (corner or end of range).
    val reach = minOf(maxOf(0.25, linear * routeReckoning.metersPerUnit * 1.5), stopDistanceM)
    val next = if (linear == 0) RobotPose(position, heading + if (angular > 0) 6.0 else -6.0)
    else RobotPose(Point(position.x + reach * cos(rad), position.y + reach * sin(rad)), heading)
    // Clearance out of an obstacle's reserve: same checks, obstacles at their physical radius.
    // Recorded obstacles and those discovered during the mission (contacts) checked together.
    val escaping = follower.escaping(position)
    val intruding = dockFitted(state.value.obstacles + presumedObstacles + discovered).filter { obstacle ->
        FollowObstacleGuard.intrudes(Point(obstacle.x, obstacle.y), position, next.position,
            obstacle.radiusM, obstacle.exclusionRadiusM, obstacle.id in plannedObstacles, escaping)
    }
    // Obstacle added during the mission (absent from the prepared route): bypass.
    val added = intruding.filter { it.id !in plannedObstacles }
    if (shown && added.isNotEmpty()) throw ObstacleEncounter(follower.index, null, added, tr("Obstacle added on the route", "Obstacle ajouté sur le trajet"))
    // Obstacle already bypassed by the route, robot entered its reserve (slip, pivot): back-off and link.
    if (intruding.isNotEmpty() && added.isEmpty()) throw RouteDrift(follower.index, DriftRecovery.OBSTACLE_RESERVE)
    check(intruding.isEmpty()) { tr("Local obstacle added inside the robot envelope", "Obstacle local ajouté dans l'enveloppe robot") }
    val envelopeRoutes = if (escaping) routePhysicalRoutes ?: missionRoutes else missionRoutes
    // Oriented envelope only with a confirmed heading; otherwise slow advance, centre and deviation checked.
    // Escape in a straight line of a chassis already overlapping an edge: allowed while it only moves away.
    val leaving = escaping && next.position != position && envelopeRoutes.leavesStraight(position, next.position, heading)
    if (headingTrusted && !leaving && envelopeRoutes.motionCollision(RobotPose(position, heading), next) != null) {
        throw RouteDrift(follower.index, tr("Robot envelope outside the safe corridor", "Enveloppe robot hors du couloir sûr"))
    }
}

/**
 * Robot protection during a range: positioning loss ridden through for a few seconds, collision lock held while the
 * contact code is awaited, otherwise a pause or a stop. Returns true while the range waits (robot stopped, blades
 * OFF, manual mode and error polling kept alive), after a short delay.
 */
private suspend fun RouteMission.waitOnProtection(range: TrackedRange, now: Long, live: Telemetry): Boolean = with(range) {
    val protectionUp = live.robotState !in (if (departure) listOf(11,15,20,39) else listOf(11,20)) || !SelfCheck.nominal(live.selfCheck)
    // Protection the robot can clear by itself: the mission waits then resumes ([ProtectionPause]).
    fun protectionStop(reason: String): Nothing = if (ProtectionPause.pausable(reason)) throw RouteProtection(follower.index,reason) else error(reason)
    // Protection waiting for the contact code: cleared, or delay elapsed without contact → stop on the protection.
    latch?.let { (since, reason) -> if (!protectionUp || now-since >= CollisionLatch.CONTACT_GRACE_MS) protectionStop(reason) }
    // Positioning loss (weak satellite signal) with the robot still driving: ridden through for a few seconds.
    val riding = protectionUp && latch == null &&
        routePositioningGrace.rides(now,live.robotState,live.selfCheck,live.x?.let { x -> live.y?.let { y -> Point(x,y) } })
    if (!protectionUp) routePositioningGrace.reset()
    if (riding && !routeRidingPositioning) {
        event(
            PositioningGrace.EVENT,
            tr(
                "Positioning lost (self-check ${live.selfCheck}): route continued for a few seconds",
                "Positionnement perdu (self-check ${live.selfCheck}) : trajet poursuivi quelques secondes",
            ),
            mapOf("selfCheck" to live.selfCheck, "edge" to follower.index, "x" to live.x, "y" to live.y, "maxMs" to PositioningGrace.MAX_MS, "maxM" to PositioningGrace.MAX_M),
        )
    }
    if (!riding && routeRidingPositioning && protectionUp) event(PositioningGrace.EVENT+"_spent",
        tr("Positioning still lost after the grace: robot stopped", "Positionnement toujours perdu après le délai de grâce : robot arrêté"),
        mapOf("selfCheck" to live.selfCheck,"elapsedMs" to routePositioningGrace.elapsedMs(now),"edge" to follower.index))
    routeRidingPositioning = riding
    if (protectionUp && !riding) {
        val reason = ProtectionPause.reason(live.robotState,live.selfCheck)
        // Collision lock (25) published before the contact code (10-15, 11:00:06): immediate stop, then the
        // contact read from the error history gives the back-off and the bypass ([CollisionLatch]).
        if (latch == null) {
            if (!CollisionLatch.mayAnnounceContact(live.robotState,live.selfCheck)) protectionStop(reason)
            latch = now to reason
            host.purgeQueuedCommands(); host.send(commands.movement(0,0),"ROUTE_LATCH_STOP"); routeReckoning.sent(now,0,0)
            event("route_latch_wait",tr("Robot protection: stop, contact code awaited", "Protection du robot : arrêt, code de contact attendu"),mapOf("selfCheck" to live.selfCheck,
                "robotState" to live.robotState,"edge" to follower.index,"graceMs" to CollisionLatch.CONTACT_GRACE_MS))
            keepalive = 0L; queryAt = 0L
        }
        // Blades stopped, manual mode kept alive (the robot only publishes the contact that way), errors polled.
        if ((blades || bumperWatch) && now>=keepalive) { host.send(commands.manualMow(1,0,heightMm),"ROUTE_LATCH_BUMPER_OFF",periodic=true); keepalive=now+500 }
        if (now>=queryAt) { host.send(commands.errorQuery(),"ROUTE_LATCH_ERRORS",periodic=true); queryAt=now+500 }
        delay(100); return@with true
    }
    false
}
/** Successive ranges with the same blade state; returns the edge interrupted by the battery, or path.size. */
internal suspend fun RouteMission.followAllLocal(path: List<SimEdge>, from: Int = 0, shown: Boolean = false, watchBattery: Boolean = false,
                      departure: Boolean = false, lastArrivalM: Double? = null): Int {
    var index = from
    while (index < path.size) {
        // Blades running continuously within a zone: stop only when the zone changes and for the base.
        val blades = cutting && path[index].bladesOn
        var to = index + 1
        while (to < path.size && (cutting && path[to].bladesOn) == blades) to++
        val reached = if (lastArrivalM != null && to == path.size) followPath(path,index,to,shown,watchBattery,departure,lastArrivalM)
            else followPath(path,index,to,shown,watchBattery,departure)
        if (reached < to) return reached
        index = to
    }
    return path.size
}
/**
 * Same contract as [followAllLocal], but tracking is run by the gateway (phone mounted on the robot): the
 * route and envelope surfaces are sent to it once, it follows without depending on Wi-Fi and returns the
 * outcome (end, low battery, contact, added obstacle, safety stop). Good Wi-Fi: live progress, surveys and
 * telemetry; Wi-Fi down: the robot carries on, the link is re-established and the state replayed.
 */
internal suspend fun RouteMission.followAllRemote(path: List<SimEdge>, from: Int = 0, shown: Boolean = false, watchBattery: Boolean = false,
                                                  departure: Boolean = false, lastArrivalM: Double? = null): Int {
    val link = gatt as? GatewayLink ?: error(tr("Autonomous tracking: no gateway link", "Suivi autonome : liaison passerelle absente"))
    fun knownObstacles() = dockFitted(state.value.obstacles + presumedObstacles + discovered).map { o ->
        LegObstacle(o.id, o.x, o.y, o.radiusM, o.exclusionRadiusM, o.id in plannedObstacles) }
    var attempt = 0
    while (true) {
        attempt++
        try {
            val routeId = legs.ensureRoute(path)
            val guardId = legs.ensureGuard(missionRoutes.physicalSurface)
            val physicalId = (routePhysicalRoutes ?: missionRoutes).let { if (it === missionRoutes) guardId else legs.ensureGuard(it.physicalSurface) }
            val spec = LegSpec(
                legs.nextLegId(), routeId, from, cutting, shown, watchBattery, departure, lastArrivalM,
                heightMm, state.value.trajectorySpeedPercent.coerceIn(10, 100),
                if (watchBattery) { calibrateReturn(); batteryWatch() } else lowWatch,
                engine.baseApproach, guardId, physicalId,
                calibration.saved(), knownObstacles(), sampling = shown && signalSurveys.surveyContours.isNotEmpty(), baseZone = routeBaseZone,
                slideField = difficulties.slideFor(path), speedCaps = speedCaps.of(path).take(LegSpec.MAX_SPEED_CAPS),
                fixedHeight = state.value.robotProfile.fixedCutHeight,
                returnCost = if (watchBattery) returnCost() else null,
            ).fitted {
                event(
                    "gateway_speed_caps_dropped",
                    tr("Speed limits too large for the gateway: set speed everywhere", "Limites de vitesse trop volumineuses pour la passerelle : vitesse réglée partout"),
                )
            }
            // Obstacle list too long for one frame: tracked from here rather than a send that would cut the link.
            if (spec.encode().size > LegFrames.MAX_PAYLOAD) {
                event(
                    "gateway_leg_fallback",
                    tr(
                        "Tracking too large for the gateway (${spec.obstacles.size} obstacles): tracked from here",
                        "Suivi trop volumineux pour la passerelle (${spec.obstacles.size} obstacles) : suivi d'ici",
                    ),
                )
                return followAllLocal(path, from, shown, watchBattery, departure, lastArrivalM)
            }
            return runRemoteLeg(link, spec, path, obstacles = { dockFitted(state.value.obstacles + discovered) },
                planned = { plannedObstacles }, originOf = { index -> routeOrigins?.get(index) ?: index })
        } catch (cut: RemoteLegs.UploadCut) {
            // Wi-Fi cut during the upload: sent again on the new connection.
            if (attempt >= 4) throw cut
            event("gateway_upload_resend", tr("Gateway link cut during the upload: route sent again", "Liaison passerelle coupée pendant l'envoi : trajet renvoyé"))
        } catch (refused: RemoteLegs.RefusedLeg) {
            // Route forgotten by the gateway (restarted): a single new send.
            if (attempt >= 2) throw refused
            event("gateway_leg_resend", tr("Tracking refused (${refused.message}): route sent again", "Suivi refusé (${refused.message}) : trajet renvoyé"))
        }
    }
}
/** Height passes: tracking split at every height change ([SimEdge.heightMm]); the next range stops,
 * sets the new height and waits for it before cutting ([HeightSequence]).
 * Edge without a height (transit, bypass): height of the previous range. */
internal suspend fun RouteMission.followAll(path: List<SimEdge>, from: Int = 0, shown: Boolean = false, watchBattery: Boolean = false,
                                            departure: Boolean = false, lastArrivalM: Double? = null): Int {
    var index = from
    while (index < path.size) {
        val (end, height) = RobotRoute.heightRange(path, index, heightMm, cutting)
        if (height != heightMm) {
            event("route_pass_height", tr("Next pass: height $heightMm → $height mm", "Passe suivante : hauteur $heightMm → $height mm"),
                mapOf("fromMm" to heightMm, "toMm" to height, "edge" to index, "pass" to engine.preview.cutHeights.indexOf(height) + 1,
                    "passes" to engine.preview.cutHeights.size))
            heightMm = height; bladeHeightRequest = height
            if (shown) update { it.copy(robotRoute = it.robotRoute.copy(heightMm = height)) }
            routeCheckpoint = routeCheckpoint?.copy(heightMm = height)
        }
        val (segment, arrival) = if (end == path.size) path to lastArrivalM else path.subList(0, end) to null
        val reached = if (host.autonomousLegsAvailable()) followAllRemote(segment, index, shown, watchBattery, departure, arrival)
            else followAllLocal(segment, index, shown, watchBattery, departure, arrival)
        if (reached < end) return reached
        index = end
    }
    return path.size
}
/**
 * Station route (return to base at the low threshold, resume towards the interrupted point after the high
 * threshold) followed with the same recoveries as mowing: bypass after a contact, recovery from a trajectory exit,
 * pause on protection, tracking lost by the gateway. Before, the slightest incident stopped the mission far from
 * the base. The mowing route, its progress and its drawing are restored afterwards.
 */
internal suspend fun RouteMission.followStation(path: List<SimEdge>, phase: RoutePhase, status: String, lastArrivalM: Double? = null) {
    val missionEdges=routeEdges; val missionOrigins=routeOrigins
    val shownPlan=state.value.robotRoute.let { it.count to it.planned }
    routeEdges=path; routeOrigins=null
    val stationBefore=stationActive
    stationActive=true
    try {
        var at=0
        while (at<routeEdges.size) {
            routeStatus(phase,status)
            at=try { followAll(routeEdges,at,lastArrivalM=lastArrivalM) }
                catch (encounter: ObstacleEncounter) { try { avoidObstacle(encounter) } catch (drift: RouteDrift) { recoverDrift(drift) } }
                catch (drift: RouteDrift) { recoverDrift(drift) }
                catch (pause: RouteProtection) { pauseForProtection(pause) }
                catch (lost: RouteLegLost) { recoverLostLeg(lost) }
                catch (blocked: RouteBlocked) { stalled(blocked) }
        }
    } finally {
        stationActive=stationBefore
        routeEdges=missionEdges; routeOrigins=missionOrigins
        update { it.copy(robotRoute=it.robotRoute.copy(count=shownPlan.first,planned=shownPlan.second)) }
    }
}

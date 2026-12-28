package fr.luba.poc.ble

import android.os.SystemClock
import fr.luba.poc.Clock
import fr.luba.poc.gateway.GatewayLink
import fr.luba.poc.history.MowingCalibration
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.*
import fr.luba.poc.protocol.*
import fr.luba.poc.simulation.*
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/*
 * Station steps of a route mission ([RouteMission]): docking through the Mammotion return, charging, departure
 * from the base and replanning after a recharge. Extension functions of the mission, whose state they share.
 */

/**
 * Docking: robot stopped at the approach point in front of the base, blades OFF and manual mode left, then
 * the official Mammotion return, which only handles docking from the front of the base. Alignment and
 * back-off driven from here (test of 10-13: rotation of 20 had no effect, back-off at ~1 cm/s) were dropped.
 * End: charging contact reported after the request. STOP here: Mammotion return cancelled ([requestStop]).
 */
internal suspend fun RouteMission.dockHeld() {
    // Reports at 1 Hz through the gateway: a late report (2.1 s on 10-13) does not fail docking;
    // a held Wi-Fi outage is waited out (1 min at most), the robot being stopped or in Mammotion return.
    suspend fun settledState(): Telemetry {
        val began=SystemClock.elapsedRealtime()
        while (true) {
            val attempt=runCatching { freshState() }
            attempt.getOrNull()?.let { return it }
            val waited=SystemClock.elapsedRealtime()-began
            check(waited<4000 || (gatewayOutageSince!=0L && waited<60_000)) { attempt.exceptionOrNull()?.message ?: tr("Robot state stale", "État robot périmé") }
            delay(200)
        }
    }
    // Docking already requested by the gateway while the pilot was away (OrphanDock, tests of 10-14):
    // write nothing (blades OFF or STOP would interrupt the official return), watch until the charging contact.
    val before=settledState()
    val alreadyDocking=NativeDocking.inProgress(before.robotState,before.chargeState)
    if (!alreadyDocking) bladesOff()
    val live=if (alreadyDocking) before else settledState()
    val position=Point(requireNotNull(live.x),requireNotNull(live.y))
    if (alreadyDocking) {
        event(
            "native_return_already",
            tr(
                "Mammotion docking already in progress (requested by the gateway): monitoring only",
                "Accostage Mammotion déjà en cours (demandé par la passerelle) : surveillance seule",
            ),
        mapOf("robotState" to live.robotState,"chargeState" to live.chargeState,"x" to position.x,"y" to position.y))
    } else check(position.distance(engine.baseApproach) <= RobotBle.NATIVE_HANDOFF_APPROACH_M) {
        tr(
            "Point in front of the base not reached (%.0f cm): Mammotion docking not triggered",
            "Point devant la base non atteint (%.0f cm) : accostage Mammotion non déclenché",
        ).format(position.distance(engine.baseApproach) * 100)
    }
    routeStatus(RoutePhase.DOCKING,tr("In front of the base · docking through the official Mammotion return", "Devant la base · accostage par le retour officiel Mammotion"))
    if (!alreadyDocking) {
        // The official return is ignored in manual mode: state 20 left (blades OFF written by bladesOff).
        val modeDeadline=SystemClock.elapsedRealtime()+4000
        while (state.value.telemetry.robotState==20) {
            check(SystemClock.elapsedRealtime() < modeDeadline) {
                tr(
                    "Manual mode not left: Mammotion docking not triggered",
                    "Mode manuel non quitté : accostage Mammotion non déclenché",
                )
            }
            delay(200)
        }
        settledState()
        host.purgeQueuedCommands()
        host.send(commands.stop(),"ROUTE_DOCK_ZERO")
        host.send(commands.returnToDock(),"ROUTE_NATIVE_DOCK",nativeReturn=true)
    }
    var attempt = 1
    var requestedAt = SystemClock.elapsedRealtime()
    update { it.copy(nativeReturnStatus=tr("Docking through the Mammotion return requested", "Accostage par le retour Mammotion demandé")) }
    if (!alreadyDocking) {
        event(
            "native_return_request",
            tr(
                "Docking through the official Mammotion return from the approach point",
                "Accostage par le retour officiel Mammotion depuis le point d'approche",
            ),
        mapOf("robotState" to live.robotState,"battery" to live.battery,"x" to position.x,"y" to position.y,
            "approachDistanceM" to position.distance(engine.baseApproach)))
    }
    // Already in progress: NativeDocking requires a later report, so the request is dated just before.
    var watch = NativeDocking(if (alreadyDocking) requestedAt - 1 else requestedAt)
    while (true) {
        check(state.value.ready && !closing && log.healthy) {
            tr(
                "Link lost during Mammotion docking: check the robot",
                "Liaison perdue pendant l'accostage Mammotion : vérifier le robot",
            )
        }
        val now=SystemClock.elapsedRealtime()
        val current=state.value.telemetry
        current.x?.let { x -> current.y?.let { y -> Point(x,y) } }?.let { here ->
            update { it.copy(robotRoute=it.robotRoute.copy(trail=MissionTrail.append(it.robotRoute.trail,here))) }
        }
        when (val step=watch.observe(now,devicePrevious,current.robotState,current.chargeState)) {
            NativeDocking.Step.Docked -> break
            NativeDocking.Step.Returning -> update { it.copy(nativeReturnStatus=tr("Mammotion docking in progress", "Accostage Mammotion en cours")) }
            NativeDocking.Step.Waiting -> Unit
            is NativeDocking.Step.Failed -> {
                val away = current.x?.let { x -> current.y?.let { y -> Point(x, y).distance(engine.baseApproach) } }
                event(
                    "native_return_failed",
                    step.reason,
                    mapOf("robotState" to current.robotState, "chargeState" to current.chargeState, "attempt" to attempt, "approachDistanceM" to away),
                )
                if (!NativeDocking.retry(step, attempt, away)) error(step.reason)
                attempt++
                requestedAt = requestDockRetry(attempt, away)
                watch = NativeDocking(requestedAt)
            }
        }
        delay(300)
    }
    // Charging contact reported while the robot is still returning (state 14 for 1 s on 10-15):
    // recharging requires a station state (11, 15, 39). Wait for it to leave the return rather than
    // interrupting the mowing ("Robot state incompatible with the station" while it was charging).
    val settleDeadline=SystemClock.elapsedRealtime()+NativeDocking.SETTLE_TIMEOUT_MS
    while (!NativeDocking.settled(state.value.telemetry.robotState)) {
        check(state.value.ready && !closing && log.healthy) {
            tr(
                "Link lost during Mammotion docking: check the robot",
                "Liaison perdue pendant l'accostage Mammotion : vérifier le robot",
            )
        }
        check(SystemClock.elapsedRealtime()<settleDeadline) {
            tr(
                "Robot still in Mammotion return (state ${state.value.telemetry.robotState}) despite the charging contact",
                "Robot toujours en retour Mammotion (état ${state.value.telemetry.robotState}) malgré le contact de charge",
            )
        }
        delay(300)
    }
    val docked=state.value.telemetry
    update { it.copy(nativeReturnStatus=tr("Mammotion docking finished: charging contact confirmed", "Accostage Mammotion terminé : contact de charge confirmé")) }
    event(
        "native_return_docked",
        tr("Charging contact after Mammotion docking", "Contact de charge après l'accostage Mammotion"),
        mapOf(
            "waitMs" to SystemClock.elapsedRealtime() - requestedAt,
        "x" to docked.x,"y" to docked.y,"baseDistanceM" to docked.x?.let { x -> docked.y?.let { y -> Point(x,y).distance(engine.base) } }))
}
internal suspend fun RouteMission.dock() {
    // Docking (official Mammotion return): gateway link held as during charging. On 10-16 at 16:28:54,
    // 2 s of Wi-Fi silence during docking closed the link and abandoned the mowing ([DockResume]).
    val link=gatt as? GatewayLink
    if (link!=null) link.holdUntil=Long.MAX_VALUE
    try { dockHeld() }
    finally { if (link!=null) link.holdUntil=if (gatewayOutageSince!=0L) Clock.now()+RobotBle.ABORT_HOLD_MS else 0L }
}

private suspend fun RouteMission.requestDockRetry(attempt: Int, away: Double?): Long {
    routeStatus(
        RoutePhase.DOCKING,
        tr(
            "Docking failed · trying again ($attempt/${NativeDocking.MAX_ATTEMPTS})",
            "Accostage échoué · nouvel essai ($attempt/${NativeDocking.MAX_ATTEMPTS})",
        ),
    )
    delay(NativeDocking.RETRY_PAUSE_MS)
    check(state.value.ready && !closing && log.healthy) {
        tr(
            "Link lost during Mammotion docking: check the robot",
            "Liaison perdue pendant l'accostage Mammotion : vérifier le robot",
        )
    }
    host.purgeQueuedCommands()
    host.send(commands.stop(), "ROUTE_DOCK_ZERO")
    host.send(commands.returnToDock(), "ROUTE_NATIVE_DOCK", nativeReturn = true)
    val requestedAt = SystemClock.elapsedRealtime()
    event(
        "native_return_retry",
        tr("Docking through the official Mammotion return asked again", "Accostage par le retour officiel Mammotion redemandé"),
        mapOf("attempt" to attempt, "approachDistanceM" to away),
    )
    return requestedAt
}
/** High threshold reached: slow straight forward drive to the link point, without pivoting. */
internal suspend fun RouteMission.leaveDockStraight() {
    routeStatus(RoutePhase.RESUMING,tr("Leaving the base in a straight line, slowly · blades OFF", "Sortie de base en ligne droite, lentement · lames OFF"))
    val began=SystemClock.elapsedRealtime()
    val exit=host.dockExit.straightDockExit(engine.base, engine.baseApproach, engine.routes, heightMm, recharge.low,
        obstacles = { dockFitted(state.value.obstacles) }, live = { freshState(charging=true) },
        onPosition = { position -> update { it.copy(robotRoute=it.robotRoute.copy(trail=MissionTrail.append(it.robotRoute.trail,position))) } },
        onGateway = {
            routeStatus(
                RoutePhase.RESUMING,
                tr(
                    "Leaving the base in a straight line, slowly · blades OFF · run by the gateway",
                    "Sortie de base en ligne droite, lentement · lames OFF · exécutée par la passerelle",
                ),
            )
        },
        stopLabel = "ROUTE_DOCK_EXIT")
    if (exit.viaGateway) {
        event(
            "route_dock_exit",
            tr("Slow straight exit to the link point (gateway)", "Sortie rectiligne lente jusqu'au point de liaison (passerelle)"),
            mapOf("durationMs" to SystemClock.elapsedRealtime() - began),
        )
    } else {
        event(
            "route_dock_exit",
            tr("Slow straight exit to the link point", "Sortie rectiligne lente jusqu'au point de liaison"),
            mapOf(
                "durationMs" to SystemClock.elapsedRealtime() - began,
        "headingJumpDeg" to exit.headingJump))
    }
}
/** Recharge incident according to [ChargeWatch]: logged, tolerated while it does not last, then the mission stops. */
internal fun RouteMission.chargeIncident(step: ChargeWatch.Step, phase: String) {
    when (step) {
        is ChargeWatch.Step.Started -> {
            event(
                "route_charge_incident",
                tr(
                    "$phase: incident tolerated for at most ${ChargeWatch.GRACE_MS / 1000} s",
                    "$phase : incident toléré pendant ${ChargeWatch.GRACE_MS / 1000} s au plus",
                ),
                mapOf("reason" to step.reason),
            )
            routeStatus(
                RoutePhase.CHARGING,
                tr(
                    "$phase · ${step.reason} · retrying, the robot stays on the base",
                    "$phase · ${step.reason} · nouvel essai, le robot reste sur la base",
                ),
            )
        }
        is ChargeWatch.Step.Cleared -> {
            event("route_charge_incident_cleared",tr("$phase: incident over", "$phase : incident terminé"),mapOf("reason" to step.reason,"durationMs" to step.ms))
            if (phase=="Recharge") routeStatus(RoutePhase.CHARGING,state.value.robotRoute.chargeTarget?.let { t ->
                tr(
                    "Actual recharge · departure at $t % (short remainder) instead of ${recharge.high} %",
                    "Recharge réelle · départ à $t % (reste court) au lieu de ${recharge.high} %",
                )
            } ?: tr(
                "Actual recharge · resume at ${recharge.high} %",
                "Recharge réelle · reprise à ${recharge.high} %",
            ),
        )
        }
        is ChargeWatch.Step.Failed -> error(tr("${step.reason} for ${step.ms/1000} s: resume refused", "${step.reason} depuis ${step.ms/1000} s : reprise refusée"))
        else -> Unit
    }
}
/**
 * Battery points needed to finish from edge [from] ([FinishPolicy]): [extraMeters] (base exit, link) then
 * the remaining edges, final return included, at the estimate's speed and with the most cautious duration
 * factor. Null without a mowing measurement (survey, debug mowing): the robot returns and recharges as before.
 */
internal fun RouteMission.restNeed(from: Int, extraMeters: Double): Double? {
    if (intent!=RouteIntent.FOLLOW) return null
    val record=state.value.mowingRecord ?: return null
    val (autonomy,factor)=MowingCalibration.finishModel(record)
    val meters=extraMeters+routeEdges.drop(from).sumOf { it.meters }
    return runCatching { FinishPolicy.neededPercent(FinishPolicy.restSeconds(meters,record.speedMps,factor),autonomy) }.getOrNull()
}
/**
 * [restNeed]: battery points needed to finish from the base ([FinishPolicy], margin included); the robot
 * leaves before the high threshold as soon as the battery covers that remainder above the low threshold.
 */
internal suspend fun RouteMission.chargeAndDepart(waitForCharge: Boolean = true, restNeed: Double? = null) {
    val target=restNeed?.let { FinishPolicy.chargeTarget(it,recharge.low.toDouble(),recharge.high.toDouble()) }?.let { ceil(it).toInt() }
    update { it.copy(robotRoute=it.robotRoute.copy(chargeTarget=target?.takeIf { t -> t < recharge.high && waitForCharge })) }
    val chargeStatus = if (target != null && target < recharge.high) {
        tr(
            "Actual recharge · departure at $target % (short remainder) instead of ${recharge.high} %",
            "Recharge réelle · départ à $target % (reste court) au lieu de ${recharge.high} %",
        )
    }
        else tr("Actual recharge · resume at ${recharge.high} %", "Recharge réelle · reprise à ${recharge.high} %")
    if (waitForCharge) routeStatus(RoutePhase.CHARGING,chargeStatus)
    val began=SystemClock.elapsedRealtime()
    val afterStop=devicePrevious
    val link=gatt as? GatewayLink
    // Recharge through the gateway (30 to 60 min): a Wi-Fi outage is recovered without stopping the mission,
    // the robot stays still on the base ([ChargeWatch]).
    if (waitForCharge && link!=null) link.holdUntil=Long.MAX_VALUE
    try {
        val watch=ChargeWatch()
        while (waitForCharge) {
            // End of the working hours during the recharge: the robot stays on the base, the mission stops.
            if (workWindowEnding) throw WorkWindowEnded()
            val now=SystemClock.elapsedRealtime()
            check(now-began<6*60*60*1000L) { tr("Recharge timed out", "Recharge expirée") }
            val attempt=runCatching { freshState(requirePosition=false,charging=true) }
            val live=attempt.getOrNull()
            val issue=when {
                gatewayOutageSince!=0L -> tr("Gateway Wi-Fi down", "Wi-Fi de la passerelle coupé")
                live==null -> attempt.exceptionOrNull()?.message ?: tr("Robot state unavailable", "État du robot indisponible")
                live.chargeState !in setOf(1,2) -> tr("Charging contact lost", "Contact de charge perdu")
                else -> null
            }
            chargeIncident(watch.observe(now,issue),"Recharge")
            if(issue==null && live!=null && devicePrevious>afterStop &&
                recharge.resumeAllowed(requireNotNull(live.battery),live.chargeState,SystemClock.elapsedRealtime()-devicePrevious)) break
            // Short remainder: leave as soon as the battery covers it above the low threshold ([FinishPolicy]).
            val level=live?.battery
            if(issue==null && level!=null && devicePrevious>afterStop && restNeed!=null &&
                FinishPolicy.earlyDeparture(level.toDouble(),restNeed,recharge.low.toDouble())) {
                event(
                    "route_early_departure",
                    tr(
                        "Battery sufficient to finish the mowing: leaving before the high threshold",
                        "Batterie suffisante pour finir la tonte : départ avant le seuil haut",
                    ),
                    mapOf("battery" to level,"neededPercent" to restNeed,"returnPercent" to recharge.low,"resumePercent" to recharge.high))
                break
            }
            delay(500)
        }
        // High threshold reached (or direct departure): fresh and nominal state required, a late report is waited for.
        val watch2=ChargeWatch()
        while (true) {
            val now=SystemClock.elapsedRealtime()
            val attempt=runCatching { freshState() }
            val live=attempt.getOrNull()
            val issue =
                if (gatewayOutageSince != 0L) {
                    tr("Gateway Wi-Fi down", "Wi-Fi de la passerelle coupé")
                } else {
                    attempt.exceptionOrNull()?.let { it.message ?: tr("Robot state unavailable", "État du robot indisponible") }
                }
            chargeIncident(watch2.observe(now,issue),tr("Leaving the base", "Départ de la base"))
            if (issue==null && live!=null) {
                val position=Point(requireNotNull(live.x),requireNotNull(live.y))
                check(position.distance(engine.base)<=0.25) { tr("Base position lost", "Position de base perdue") }
                break
            }
            delay(500)
        }
    } finally {
        update { it.copy(robotRoute=it.robotRoute.copy(chargeTarget=null)) }
        // Outage in progress: held a little longer so that a stop order can arrive; otherwise released.
        if (waitForCharge && link!=null) link.holdUntil=if (gatewayOutageSince!=0L) Clock.now()+RobotBle.ABORT_HOLD_MS else 0L
    }
    if (workWindowEnding) throw WorkWindowEnded()
    // Leaving the base: the robot leaves the charging contact, a resume from the base alone no longer applies.
    rechargeCycle=false
    leaveDockStraight()
}
/**
 * Mission route rebuilt from [start] (heading [heading]) for the reordered progress [next] ([SmartResume]):
 * prepared edges of the remaining portions, blades-OFF links between them, return in front of the base, then
 * the same repair around the obstacles discovered during the mission. False if no safe route exists (the
 * caller keeps its usual behaviour).
 */
internal suspend fun RouteMission.replanMission(next: MissionCheckpoint, start: Point, heading: Double): Boolean {
    if (routePlan == null) return false
    val obstaclesNow=dockFitted(discovered.toList())
    val zones=engine.map.shapes.filter { it.kind==ShapeKind.ZONE && it.id in engine.preview.zoneIds }.map { it.points }
    val escape=routePhysicalRoutes ?: physicalRoutes
    val built=withContext(Dispatchers.Default) { runCatching {
        val mission=RobotRoute.missionEdges(engine,start,heading,escape,MissionResume.of(next),returnLanes)
        mission to if (obstaclesNow.isEmpty()) null else ObstacleBypass.repair(engine.routes,physicalRoutes,mission.edges,null,0,start,heading,obstaclesNow,zones,false)
    } }.getOrElse { error ->
        event(
            "route_replan_failed",
            tr(
                "Reordered remainder impossible to follow: usual resume kept",
                "Reste réordonné impossible à suivre : reprise habituelle conservée",
            ),
            mapOf("reason" to error.message),
        )
        return false
    }
    val (mission,repair)=built
    routeEdges=repair?.edges ?: mission.edges; routeOrigins=repair?.origins
    repair?.let { missionRoutes=it.routes; routePhysicalRoutes=it.physical }
    routePlan=mission
    routeCheckpoint=next.copy(updatedAt=Clock.now()).also { persistCheckpoint(it,force=true) }
    update { it.copy(robotRoute=it.robotRoute.copy(count=routeEdges.size,planned=listOf(routeEdges.first().a)+routeEdges.map { e -> e.b })) }
    return true
}
/** Return from [start] to the approach point once nothing is left to mow ([next]): the stripes are finished on the first progress. */
internal suspend fun RouteMission.homeRoute(next: MissionCheckpoint, start: Point, heading: Double): Boolean {
    val plan=routePlan ?: return false
    val routesNow=missionRoutes; val escape=routePhysicalRoutes ?: physicalRoutes
    val path = withContext(Dispatchers.Default) {
        runCatching {
            RobotRoute.returning(engine, routesNow, start, heading, returnLanes) { s, h, t, th ->
                RobotRoute.departure(routesNow, escape, s, h, t, th)
            }
        }.getOrNull()
    }
    if (path.isNullOrEmpty()) return false
    routeEdges=path; routeOrigins=path.map { plan.mowingTo }
    routeCheckpoint=next.copy(updatedAt=Clock.now()).also { persistCheckpoint(it,force=true) }
    update { it.copy(robotRoute=it.robotRoute.copy(count=routeEdges.size,planned=listOf(routeEdges.first().a)+routeEdges.map { e -> e.b })) }
    return true
}

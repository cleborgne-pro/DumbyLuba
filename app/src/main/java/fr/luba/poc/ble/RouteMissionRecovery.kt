package fr.luba.poc.ble

import android.os.SystemClock
import fr.luba.poc.Clock
import fr.luba.poc.alerts.*
import fr.luba.poc.difficulty.DifficultyKind
import fr.luba.poc.history.TaskEventType
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.*
import fr.luba.poc.obstacles.*
import fr.luba.poc.protocol.*
import fr.luba.poc.simulation.*
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/*
 * Recovery steps of a route mission ([RouteMission]): deferred blockages, stalls, contacts at the limit,
 * obstacles, drift, protection pauses and lost gateway legs. Extension functions of the mission, whose state
 * they share.
 */

/**
 * Blockage while mowing (wheels turning without moving, bypass impossible, repeated exits at the same place):
 * position memorised (difficulty and deferred portion), short straight back-off along the trail, then the
 * segment is deferred to the end of the mowing and the mowing goes on [SmartResume.CLEARANCE_M] further
 * ([SmartResume.deferBlocked]); blocked again during that retry, the segment is given up. Otherwise (station
 * route, no progress saved, too many blockages, no remainder far enough), the stop [reason] is kept.
 * Returns the resume edge.
 */
internal suspend fun RouteMission.deferBlockage(reason: String, contact: Boolean = false, keep: (suspend (Point, Double) -> Int)? = null): Int {
    val checkpoint=routeCheckpoint
    if (stationActive || intent!=RouteIntent.FOLLOW || checkpoint==null || blockages>=SmartResume.MAX_BLOCKAGES) error(reason)
    routeStatus(RoutePhase.FOLLOWING,tr("$reason · stop, blades OFF", "$reason · arrêt, lames OFF"))
    bladesOff(contactLatch=contact)
    val live=freshState(contactLatch=contact)
    val position=Point(requireNotNull(live.x),requireNotNull(live.y))
    val heading=routeReckoning.heading(requireNotNull(live.heading))
    val deferral=SmartResume.deferBlocked(engine.edges,checkpoint,position) ?: error(reason)
    blockages++
    difficulties.recordDifficulty(DifficultyKind.BLOCKED,reason,position,null,heading)
    val physical=routePhysicalRoutes ?: missionRoutes
    val starts=DriftRecovery.starts(physical,position,heading,state.value.robotRoute.trail.takeLast(400)).filterNotNull()
    val backOff=starts.firstOrNull { it.distance(position)>=SmartResume.BACK_OFF_M } ?: starts.lastOrNull()
    if (contact && backOff==null) error(tr("$reason: back-off impossible", "$reason : recul impossible"))
    backOff?.let { target ->
        routeStatus(
            RoutePhase.FOLLOWING,
            tr(
                "Blockage: straight back-off of %.0f cm · blades OFF",
                "Blocage : recul de %.0f cm en ligne droite · lames OFF",
            ).format(target.distance(position) * 100),
        )
        try { safetyTests.reverseStraight(position,target,heading,physical,heightMm,"ROUTE",recovering=!contact,afterContact=contact,degreesPerUnit=routeReckoning.degreesPerUnit) }
        catch (deviation: BackOffDeviation) { event("route_blockage_back_off",deviation.message ?: tr("Back-off deviation", "Écart au recul")) }
    }
    if (contact) safetyTests.awaitCollisionLatchCleared("ROUTE",heightMm)
    val after=freshState()
    val start=Point(requireNotNull(after.x),requireNotNull(after.y))
    val startHeading=routeReckoning.heading(requireNotNull(after.heading))
    // Nothing left to mow (last retried segment given up): straight back to the base.
    suspend fun follow(checkpoint: MissionCheckpoint) = if (SmartResume.mowingDone(engine.edges,checkpoint)) homeRoute(checkpoint,start,startHeading)
        else replanMission(checkpoint,start,startHeading)
    var next=deferral.checkpoint; var abandoned=deferral.abandonedM
    if (!follow(next)) {
        // Deferred segment impossible to route around the obstacles found there: given up.
        val (fallback,dropped)=SmartResume.abandonNear(engine.edges,next,position)
        if (dropped<=0.0 || !follow(fallback)) {
            // Deferral asked by the detour budget ([ObstacleBypass.detourRefusal]): never worse than before, the repair is kept.
            keep?.let { return it(start,startHeading) }
            error(reason)
        }
        next=fallback; abandoned+=dropped
    }
    event("route_blockage_deferred",tr("Blockage: segment deferred to the end of the mowing", "Blocage : segment reporté en fin de tonte"),mapOf("reason" to reason,
        "x" to position.x,"y" to position.y,"heading" to heading,"contact" to contact,"count" to blockages,"deferredM" to deferral.deferredM,
        "abandonedM" to abandoned,"targetX" to deferral.target.x,"targetY" to deferral.target.y,"backOffM" to backOff?.distance(position),
        "portions" to 1+next.deferred.size))
    routeStatus(
        RoutePhase.FOLLOWING,
        if (abandoned > 0.0) {
            tr(
                "Blocked again at the same place: %.1f m given up, mowing goes on",
                "Bloqué de nouveau au même endroit : %.1f m abandonnés, la tonte continue",
            ).format(abandoned)
        } else {
            tr(
                "Blockage: %.1f m deferred to the end of the mowing, mowing goes on",
                "Blocage : %.1f m reportés en fin de tonte, la tonte continue",
            ).format(deferral.deferredM)
        },
    )
    return 0
}
/** Wheels turning without moving: run-up retry of the same route first ([StallRetry]), then the obstacle path ([avoidObstacle]). */
internal suspend fun RouteMission.stalled(blocked: RouteBlocked): Int {
    val live=state.value.telemetry
    val x=live.x ?: throw blocked; val y=live.y ?: throw blocked; val h=live.heading ?: throw blocked; val heading=routeReckoning.heading(h)
    val path=routeEdges; val origins=routeOrigins; val trail=state.value.robotRoute.trail.takeLast(400)
    withContext(Dispatchers.Default) {
        val routes = routePhysicalRoutes ?: missionRoutes
        stallRetry.plan(missionRoutes, routes, path, origins, blocked.index.coerceIn(path.indices), Point(x, y), heading, trail)
    }
        ?.let { return recoverDrift(RouteDrift(blocked.index,StallRetry.reason(blocked.message)),protection=true,runUp=it) }
    return try { avoidObstacle(ObstacleEncounter(blocked.index,RouteContact(0,x,y,heading,Clock.now()),emptyList(),
        blocked.message ?: tr("Presumed blockage", "Blocage présumé"),blockage=true)) } catch (drift: RouteDrift) { recoverDrift(drift) }
}
/**
 * Contact at the limit of the task area ([fr.luba.poc.simulation.EdgeContactKind.LIMIT]): the robot drifted
 * onto the border, nothing to avoid. No estimated obstacle, no bypass (the 8-bypass budget is untouched), no
 * photo, no teach proposal: straight back-off of at least 30 cm along the trail (collision lock accepted),
 * wait for the lock to clear, then the blades-OFF link of a trajectory exit back onto the same route
 * ([DriftRecovery.plan]). Returns the resume edge, or null when no back-off is possible or the resume link
 * exceeds [fr.luba.poc.simulation.EdgeContact.MAX_LINK_M] (obstacle path then, not counted).
 */
internal suspend fun RouteMission.limitContact(encounter: ObstacleEncounter, contact: RouteContact, edge: EdgeContactClass,
                                               position: Point, heading: Double): Int? {
    EdgeContact.refusal(routeEdgeLimits.size)?.let { error(tr("${encounter.message}: $it", "${encounter.message} : $it")) }
    val physical=routePhysicalRoutes ?: missionRoutes
    val trail=state.value.robotRoute.trail.takeLast(400)
    val pathNow=routeEdges; val originsNow=routeOrigins; val routesNow=missionRoutes
    val plan=try { withContext(Dispatchers.Default) {
        DriftRecovery.plan(routesNow,physical,pathNow,originsNow,encounter.index.coerceIn(pathNow.indices),position,heading,trail,afterContact=true) } }
        catch (error: IllegalArgumentException) {
            event(
                "route_edge_contact_fallback",
                tr(
                    "Border contact: no back-off along the trail, handled as an obstacle",
                    "Contact en bordure : pas de recul le long de la trace, traité comme un obstacle",
                ),
                mapOf("reason" to error.message,"x" to position.x,"y" to position.y,"heading" to heading))
            return null
        }
    // Resume link too long (it would go around an obstacle or far along the route): obstacle path instead.
    EdgeContact.longLink(plan.rejoinMeters)?.let { reason ->
        event("route_edge_contact_fallback",tr("Border contact: $reason", "Contact en bordure : $reason"),
            mapOf("reason" to reason,"rejoinM" to plan.rejoinMeters,"x" to position.x,"y" to position.y,"heading" to heading))
        return null
    }
    routeEdgeLimits += edge.bumper
    val coded = contact.code != CollisionLatch.VALUE.toInt()
    val contactAt = state.value.obstaclePhoto.request?.contactAt ?: contact.atMs
    // Nothing to photograph or to teach: the pending photo and the proposal of this contact are dropped.
    update { it.copy(obstaclePhoto=it.obstaclePhoto.copy(request=null,status=tr("Border contact: no photo", "Contact en bordure : pas de photo")),
        teach=it.teach.proposal?.takeIf { p -> p.estimated.distance(edge.bumper) < 2.0 }
            ?.let { _ -> it.teach.copy(proposal=null,status=tr("Border contact: no obstacle proposal", "Contact en bordure : pas de proposition d'obstacle")) } ?: it.teach) }
    val note =
        if (coded) {
            tr("Border contact (${contact.code})", "Contact en bordure (${contact.code})")
        } else {
            tr("Border contact (collision lock)", "Contact en bordure (verrou de collision)")
        }
    difficulties.recordDifficulty(DifficultyKind.EDGE,note,position,contact.code.takeIf { coded },heading,edge.bumper,contactAt)
    taskHistory.taskEvent(TaskEventType.CONTACT,note,mapOf("kind" to edge.kind.code,"cause" to edge.cause))
    event("route_edge_contact",tr("Border contact: back-off, then the route resumes", "Contact en bordure de zone : recul puis reprise du trajet"),mapOf(
        "kind" to edge.kind.code,"code" to contact.code.takeIf { coded },"selfCheck" to state.value.telemetry.selfCheck,"sensors" to state.value.telemetry.sensorStatus,
        "x" to position.x,"y" to position.y,"heading" to heading,"borderDistM" to edge.borderDistM,"centerBorderDistM" to edge.centerBorderDistM,
        "driftM" to edge.driftM,"approachDeg" to edge.approachDegrees,"cause" to edge.cause,"backOffM" to plan.backOff?.distance(position),
        "rejoinM" to plan.rejoinMeters,"skippedCuttingM" to plan.skippedCuttingMeters,"count" to routeEdgeLimits.size,"sameSpot" to edge.sameSpot))
    routeStatus(RoutePhase.FOLLOWING,tr("Border contact: back-off, then the route resumes", "Contact en bordure de zone : recul puis reprise du trajet"))
    plan.backOff?.let { target ->
        try {
            safetyTests.reverseStraight(position,target,heading,physical,heightMm,"ROUTE",recovering=true,afterContact=true,degreesPerUnit=routeReckoning.degreesPerUnit)
        } catch (deviation: BackOffDeviation) {
            // Robot yawed while reversing (slip): brought back like after a trajectory exit.
            safetyTests.awaitCollisionLatchCleared("ROUTE",heightMm)
            throw RouteDrift(encounter.index.coerceIn(pathNow.indices),deviation.message ?: tr("Back-off deviation", "Écart au recul"))
        }
    }
    routeStatus(
        RoutePhase.FOLLOWING,
        tr(
            "Border contact: waiting for the robot's protection to clear · blades OFF",
            "Contact en bordure : attente de la levée de la protection du robot · lames OFF",
        ),
    )
    safetyTests.awaitCollisionLatchCleared("ROUTE",heightMm)
    routeEdges=plan.edges; routeOrigins=plan.origins
    update { it.copy(robotRoute=it.robotRoute.copy(count=plan.edges.size,planned=listOf(plan.edges.first().a)+plan.edges.map { e -> e.b })) }
    routeStatus(
        RoutePhase.FOLLOWING,
        tr(
            "Resuming after the border contact · %.1f m link with blades OFF",
            "Reprise après le contact en bordure · raccord de %.1f m lames OFF",
        ).format(plan.rejoinMeters),
    )
    return 0
}
internal suspend fun RouteMission.avoidObstacle(encounter: ObstacleEncounter): Int {
    val contact = encounter.contact
    routeContact = null
    routeStatus(RoutePhase.FOLLOWING,tr("${encounter.message} · stop, blades OFF", "${encounter.message} · arrêt, lames OFF"))
    // Collision lock published with the contact (10-15): without this tolerance, the stop confirmation
    // failed with "Protection robot active" before the back-off, which alone clears the lock.
    bladesOff(contactLatch=contact!=null)
    val live=freshState(contactLatch=contact!=null)
    val position=Point(requireNotNull(live.x),requireNotNull(live.y))
    val heading=contact?.heading ?: routeReckoning.heading(requireNotNull(live.heading))
    // Contact at the border ([EdgeContact]), from the stopped pose: limit (back-off and resume), object at the
    // edge (tighter estimate) or object. A lock without a code arrives here with the code 25.
    val edge = contact?.takeIf { !encounter.blockage }?.let { c ->
        val coded = c.code != CollisionLatch.VALUE.toInt()
        EdgeContact.classify(coded,if (coded) live.selfCheck else CollisionLatch.VALUE,live.sensorStatus,position,heading,
            routeEdgeBorder,routeEdges,encounter.index,state.value.robotRoute.trail.takeLast(400),routeEdgeLimits.toList(),discovered.toList())
    }
    if (contact != null && edge?.kind == EdgeContactKind.LIMIT) limitContact(encounter,contact,edge,position,heading)?.let { return it }
    check(bypassCount < ObstacleBypass.MAX_BYPASSES) {
        tr(
            "${encounter.message}: ${ObstacleBypass.MAX_BYPASSES} bypasses already done, stop maintained",
            "${encounter.message} : ${ObstacleBypass.MAX_BYPASSES} contournements déjà effectués, arrêt maintenu",
        )
    }
    bypassCount++
    taskHistory.historyObstacle(encounter.message ?: "")
    var touched: LocalObstacle? = null
    if (contact != null) {
        // Stopped position (two stationary positions): more accurate than the contact report (1 Hz). Object at the
        // border: tighter planning margin ([ObstacleBypass.CONTACT_EDGE_MARGIN_M]).
        val obstacle=ObstacleBypass.contactObstacle("mission-${UUID.randomUUID()}",position,heading,Clock.now(),
            marginM=edge?.let { EdgeContact.marginM(it.kind) } ?: ObstacleBypass.CONTACT_MARGIN_M)
            .let { if (encounter.blockage) it.copy(label=tr("Blockage during the mission", "Blocage pendant la mission")) else it }
        touched = obstacle
        ObstacleBypass.contactFailure(discovered,obstacle,bypassCount-1)?.let { failure ->
            // Object too large to bypass: avoided by the links, its segment deferred to the end of the mowing.
            discovered += obstacle; plannedObstacles += obstacle.id
            return deferBlockage(tr("${encounter.message}: $failure", "${encounter.message} : $failure"),contact=true)
        }
        discovered += obstacle; plannedObstacles += obstacle.id
        if (!encounter.blockage) {
            val proposal = TeachSafety.proposal(TeachContact(position.x, position.y, heading, contact.atMs), ObstacleKind.OTHER.defaultRadiusM)
            update { it.copy(teach = it.teach.copy(proposal = proposal)) }
        }
    } else encounter.added.forEach { obstacle -> discovered += obstacle; plannedObstacles += obstacle.id }
    val zones=engine.map.shapes.filter { it.kind==ShapeKind.ZONE && it.id in engine.preview.zoneIds }.map { it.points }
    val trail=state.value.robotRoute.trail.takeLast(400)
    val pathNow=routeEdges; val originsNow=routeOrigins; val obstaclesNow=dockFitted(discovered.toList())
    val hardship=difficulties.difficultyCost()
    val repair=try { withContext(Dispatchers.Default) {
        ObstacleBypass.repair(engine.routes,physicalRoutes,pathNow,originsNow,encounter.index,position,heading,
            obstaclesNow,zones,contact!=null,trail,hardship) } }
        catch (error: IllegalArgumentException) {
            touched?.let {
                difficulties.recordDifficulty(
                    if (encounter.blockage) DifficultyKind.BLOCKED else DifficultyKind.CONTACT,
                    tr("${encounter.message}: bypass impossible", "${encounter.message} : contournement impossible"),
                    position,
                contact?.code, heading, Point(it.x,it.y), state.value.obstaclePhoto.request?.contactAt ?: contact?.atMs) }
            // Bypass impossible: the segment is deferred to the end of the mowing rather than stopping it.
            return deferBlockage(tr("${encounter.message}: ${error.message}", "${encounter.message} : ${error.message}"),contact=contact!=null)
        }
    // Detour budget ([ObstacleBypass.detourRefusal]): a repair costing far more transit than the cutting it skips,
    // on a cutting edge, defers the segment to the end of the mowing instead; a transit contact keeps its repair
    // (deferring cannot shorten the way to its destination), and so does a station route or a mission without saved progress.
    val refusal=if (pathNow[encounter.index.coerceIn(pathNow.indices)].cutting) ObstacleBypass.detourRefusal(repair) else null
    if (refusal != null) {
        val checkpoint=routeCheckpoint
        val deferrable=!stationActive && intent==RouteIntent.FOLLOW && checkpoint!=null && blockages<SmartResume.MAX_BLOCKAGES &&
            SmartResume.deferBlocked(engine.edges,checkpoint,position)!=null
        event("route_detour_refused",refusal,mapOf("bypassM" to repair.bypassMeters,"skippedCuttingM" to repair.skippedCuttingMeters,
            "budgetM" to ObstacleBypass.detourBudgetM(repair.skippedCuttingMeters),"links" to repair.bypasses,"deferred" to deferrable,
            "edgeKind" to edge?.kind?.code,"x" to position.x,"y" to position.y))
        if (deferrable) {
            touched?.let {
                difficulties.recordDifficulty(
                    if (encounter.blockage) DifficultyKind.BLOCKED else DifficultyKind.CONTACT,
                    tr("${encounter.message}: $refusal", "${encounter.message} : $refusal"),
                    position,
                contact?.code, heading, Point(it.x,it.y), state.value.obstaclePhoto.request?.contactAt ?: contact?.atMs) }
            return deferBlockage(tr("${encounter.message}: $refusal", "${encounter.message} : $refusal"),contact=contact!=null) { start, startHeading ->
                // Deferral impossible after the back-off: the repair is computed again from here and kept.
                val again=withContext(Dispatchers.Default) {
                    ObstacleBypass.repair(engine.routes,physicalRoutes,pathNow,originsNow,encounter.index,start,startHeading,obstaclesNow,zones,false,
                        state.value.robotRoute.trail.takeLast(400),hardship) }
                missionRoutes=again.routes; routePhysicalRoutes=again.physical
                routeEdges=again.edges; routeOrigins=again.origins
                update { it.copy(robotRoute=it.robotRoute.copy(count=again.edges.size,planned=listOf(again.edges.first().a)+again.edges.map { e -> e.b })) }
                event(
                    "route_detour_kept",
                    tr("Deferral impossible: the long bypass is kept", "Report impossible : le long contournement est conservé"),
                    mapOf("bypassM" to again.bypassMeters),
                )
                0
            }
        }
    }
    // Obstacle encountered: on the map (Encountered obstacles layer), linked to its photo by the contact time.
    touched?.let {
        difficulties.recordDifficulty(
            if (encounter.blockage) DifficultyKind.BLOCKED else DifficultyKind.CONTACT,
            encounter.message ?: tr("Bumper contact", "Contact pare-chocs"),
            position,
            contact?.code,
            heading,
        Point(it.x,it.y), state.value.obstaclePhoto.request?.contactAt ?: contact?.atMs,
        repair.detours.firstOrNull { d -> d.center.distance(Point(it.x,it.y)) < 1e-6 }) }
    missionRoutes=repair.routes; routePhysicalRoutes=repair.physical
    event("route_obstacle_bypass",tr("Remaining route repaired around the obstacle", "Trajet restant réparé autour de l'obstacle"),mapOf("reason" to encounter.message,
        "x" to position.x,"y" to position.y,"heading" to heading,"obstacles" to obstaclesNow.map { mapOf("x" to it.x,"y" to it.y,"radiusM" to it.radiusM,"marginM" to it.marginM) },
        "backOffM" to repair.backOff?.distance(position),"bypasses" to repair.bypasses,"bypassM" to repair.bypassMeters,
        "skippedCuttingM" to repair.skippedCuttingMeters,"edges" to repair.edges.size,"count" to bypassCount,
        "edgeKind" to edge?.kind?.code,"borderDistM" to edge?.borderDistM,"driftM" to edge?.driftM,"edgeCause" to edge?.cause,
        "detours" to repair.detours.map { d -> mapOf("x" to d.center.x,"y" to d.center.y,"side" to d.side,"radiusM" to d.radiusM,
            "meters" to d.meters,"borderClearanceM" to d.borderClearanceM,"bladesOn" to d.bladesOn,"inner" to d.inner) }))
    executeBypassBackOff(
        repair,
        position,
        heading,
        afterContact = contact != null,
        takePhoto = contact != null && !encounter.blockage,
    )
    routeEdges=repair.edges; routeOrigins=repair.origins
    update { it.copy(robotRoute=it.robotRoute.copy(count=repair.edges.size,planned=listOf(repair.edges.first().a)+repair.edges.map { e -> e.b })) }
    val sideLabel = ObstacleBypass.sideLabel(repair.detours.firstOrNull())
    routeStatus(
        RoutePhase.FOLLOWING,
        tr(
            "Obstacle bypassed$sideLabel · %d link(s), %.1f m of cutting left around it",
            "Obstacle contourné$sideLabel · %d raccord(s), %.1f m de coupe laissés autour",
        ).format(repair.bypasses, repair.skippedCuttingMeters),
    )
    return 0
}

private suspend fun RouteMission.executeBypassBackOff(
    repair: RouteRepair,
    position: Point,
    heading: Double,
    afterContact: Boolean,
    takePhoto: Boolean,
) {
    repair.backOff?.let { target ->
        routeStatus(
            RoutePhase.FOLLOWING,
            tr(
                "Straight back-off of %.0f cm · blades OFF",
                "Recul de %.0f cm en ligne droite · lames OFF",
            ).format(target.distance(position) * 100),
        )
        try {
            safetyTests.reverseStraight(
                position,
                target,
                heading,
                requireNotNull(repair.physical),
                heightMm,
                "ROUTE",
                afterContact = afterContact,
                degreesPerUnit = routeReckoning.degreesPerUnit,
            )
        } catch (deviation: BackOffDeviation) {
            // Robot yawed while reversing (slip): the repaired route is kept and the robot is brought back
            // like after a trajectory exit (back-off along its trail into the safe surface, then link).
            routeEdges = repair.edges
            routeOrigins = repair.origins
            update {
                it.copy(
                    robotRoute = it.robotRoute.copy(
                        count = repair.edges.size,
                        planned = listOf(repair.edges.first().a) + repair.edges.map { e -> e.b },
                    ),
                )
            }
            if (afterContact) safetyTests.awaitCollisionLatchCleared("ROUTE", heightMm)
            throw RouteDrift(0, deviation.message ?: tr("Back-off deviation", "Écart au recul"))
        }
        if (takePhoto) {
            routeStatus(
                RoutePhase.FOLLOWING,
                tr("Obstacle photo · robot still, blades OFF", "Photo de l'obstacle · robot immobile, lames OFF"),
            )
            obstaclePhotos.holdForObstaclePhoto("ROUTE", heightMm)
        }
    }
    // Collision lock cleared by the robot once it has moved away from the object, before resuming the route.
    if (afterContact) {
        routeStatus(
            RoutePhase.FOLLOWING,
            tr(
                "Contact: waiting for the robot's protection to clear · blades OFF",
                "Contact : attente de la levée de la protection du robot · lames OFF",
            ),
        )
        safetyTests.awaitCollisionLatchCleared("ROUTE", heightMm)
    }
}
/**
 * Leaving the trajectory (route deviation, footprint outside the safe corridor): STOP and blades OFF confirmed,
 * straight back-off along the trail until the chassis is back within the safe surface, then a blades-OFF link
 * to the route ([DriftRecovery]), or the prepared [runUp] of a stall ([StallRetry]). Returns the resume edge.
 */
internal suspend fun RouteMission.recoverDrift(drift: RouteDrift, protection: Boolean = false, runUp: DriftPlan? = null): Int {
    routeStatus(RoutePhase.FOLLOWING,tr("${drift.message} · stop, blades OFF", "${drift.message} · arrêt, lames OFF"))
    bladesOff()
    val live=freshState()
    val position=Point(requireNotNull(live.x),requireNotNull(live.y))
    val heading=routeReckoning.heading(requireNotNull(live.heading))
    // Pause on protection: no trajectory exit at the same spot, no skipped cutting.
    if (!protection) {
        driftStreak=if (lastDrift?.let { it.distance(position) < DriftRecovery.SAME_SPOT_M } == true) driftStreak+1 else 0
        lastDrift=position
        DriftRecovery.refusal(driftRecoveries,driftStreak)?.let { refusal ->
            // Same tricky passage again and again: deferred to the end of the mowing ([SmartResume]).
            if (driftStreak>=DriftRecovery.MAX_SAME_SPOT && !stationActive && routeCheckpoint!=null) {
                driftStreak=0; lastDrift=null
                return deferBlockage(tr("${drift.message}: $refusal", "${drift.message} : $refusal"))
            }
            error(tr("${drift.message}: $refusal", "${drift.message} : $refusal"))
        }
        driftRecoveries++
    }
    val physical=routePhysicalRoutes ?: missionRoutes
    val trail=state.value.robotRoute.trail.takeLast(400)
    val pathNow=routeEdges; val originsNow=routeOrigins; val routesNow=missionRoutes
    val plan=runUp ?: try { withContext(Dispatchers.Default) {
        DriftRecovery.plan(
            routesNow, physical, pathNow, originsNow, drift.index.coerceIn(pathNow.indices), position, heading, trail,
            skipM = if (protection) 0.0 else driftStreak * DriftRecovery.SAME_SPOT_M,
            // Front casters: back off before turning, its front corners swing wide in a pivot.
            backOffFirst = ModelSupport.casterFront(state.value.selected?.name),
        ) } }
        catch (error: IllegalArgumentException) { throw IllegalStateException(tr("${drift.message}: ${error.message}", "${drift.message} : ${error.message}")) }
    event(
        if (runUp != null) "route_stall_retry" else "route_drift_recovery",
        if (runUp != null) {
            tr("Presumed blockage: run-up retry of the same route", "Blocage présumé : nouvel essai du même trajet avec élan")
        } else {
            tr("Trajectory exit recovered: back-off then link to the route", "Sortie de trajectoire rattrapée : recul puis raccord au trajet")
        },
        mapOf(
            "reason" to drift.message,
        "edge" to drift.index,"x" to position.x,"y" to position.y,"heading" to heading,"count" to driftRecoveries,"streak" to driftStreak,
        "backOffM" to plan.backOff?.distance(position),"rejoinM" to plan.rejoinMeters,"skippedCuttingM" to plan.skippedCuttingMeters,
        "edges" to plan.edges.size,"runUps" to stallRetry.retries))
    plan.backOff?.let { target ->
        val backOffReason =
            if (runUp != null) {
                tr("Back-off of %.0f cm for a run-up · blades OFF", "Recul de %.0f cm pour prendre de l'élan · lames OFF")
            } else {
                tr("Back-off of %.0f cm towards the safe surface · blades OFF", "Recul de %.0f cm vers la surface sûre · lames OFF")
            }
        routeStatus(RoutePhase.FOLLOWING, backOffReason.format(target.distance(position) * 100))
        safetyTests.reverseStraight(position,target,heading,physical,heightMm,"ROUTE",recovering=true,degreesPerUnit=routeReckoning.degreesPerUnit)
    }
    routeEdges=plan.edges; routeOrigins=plan.origins
    update { it.copy(robotRoute=it.robotRoute.copy(count=plan.edges.size,planned=listOf(plan.edges.first().a)+plan.edges.map { e -> e.b })) }
    routeStatus(
        RoutePhase.FOLLOWING,
        tr(
            "Resuming after trajectory exit · %.1f m link with blades OFF",
            "Reprise après sortie de trajectoire · raccord de %.1f m lames OFF",
        ).format(plan.rejoinMeters),
    )
    return 0
}
/**
 * Transient protection cleared by the robot ([ProtectionPause]): STOP and blades OFF, wait for the protection
 * to clear (stable for [ProtectionPause.STABLE_MS], at most [ProtectionPause.WAIT_MS]), then the same resume
 * as after a trajectory exit, without skipped cutting. Returns the resume edge.
 */
internal suspend fun RouteMission.pauseForProtection(pause: RouteProtection): Int {
    // Collision lock (25) without a contact code: the robot is against an object and will not clear its
    // protection by itself (10-15, 17:36: 30 s wait then mowing stopped). Same handling as a contact: back-off,
    // wait for the lock to clear, estimated obstacle and bypass. At the limit of the task area (beyond the zones
    // or less than 35 cm inside, sensors clear), a border contact instead: back-off and resume ([EdgeContact]).
    val latched=state.value.telemetry
    // 25 without a contact code at a no-go zone (2026-10-25, 15:33: rear of the chassis inside it after a
    // pivot): the robot left its task area, nothing was hit. No estimated obstacle, no back-off into the
    // no-go: stop, the joystick takes it out ([edgeLatchIgnored]), then resume. Elsewhere, unchanged.
    if (OffMapLatch.ignored(latched.selfCheck,host.guardSensors(latched.sensorStatus),
            PointPlanner.atExclusion(state.value.robotMap,latched.x?.let { x -> latched.y?.let { y -> Point(x,y) } }))) {
        event(
            "route_exclusion_latch",
            tr(
                "Self-check 25 at a no-go zone without a contact code: stop without an obstacle",
                "Self-check 25 contre une zone interdite sans code de contact : arrêt sans obstacle",
            ),
            mapOf("edge" to pause.index,"x" to latched.x,"y" to latched.y,"heading" to latched.heading))
        error(tr("Robot outside its task area (self-check 25) against a no-go zone: take it out with the joystick, blades stopped, then resume",
            "Robot hors de sa zone de travail (self-check 25) contre une zone interdite : le sortir au joystick, lames arrêtées, puis reprendre"))
    }
    if (CollisionLatch.latched(latched.selfCheck) && latched.x!=null && latched.y!=null && latched.heading!=null) {
        val heading=routeReckoning.heading(requireNotNull(latched.heading))
        // At the limit of the task area, [avoidObstacle] classifies it as a border contact ([EdgeContact]):
        // back-off and resume, logged as route_edge_contact.
        if (!OffMapLatch.ignored(latched.selfCheck,latched.sensorStatus,
                PointPlanner.beyondMapped(state.value.robotMap,Point(requireNotNull(latched.x),requireNotNull(latched.y)),state.value.robotProfile.envelope)))
            event("route_latch_contact",tr("Collision lock without a contact code: handled as a contact", "Verrou de collision sans code de contact : traité comme un contact"),
                mapOf("edge" to pause.index,"x" to latched.x,"y" to latched.y,"heading" to heading))
        return try { avoidObstacle(ObstacleEncounter(pause.index,RouteContact(CollisionLatch.VALUE.toInt(),requireNotNull(latched.x),
            requireNotNull(latched.y),heading,Clock.now()),emptyList(),tr("Contact (collision lock)", "Contact (verrou de collision)"))) }
            catch (drift: RouteDrift) { recoverDrift(drift) }
    }
    ProtectionPause.refusal(protectionPauses)?.let { error(tr("${pause.message}: $it", "${pause.message} : $it")) }
    protectionPauses++
    host.purgeQueuedCommands(); host.send(commands.stop(),"ROUTE_PROTECTION_STOP")
    routeStatus(
        RoutePhase.FOLLOWING,
        tr(
            "${pause.message} · paused, blades OFF, resuming as soon as the robot clears its protection",
            "${pause.message} · pause, lames OFF, reprise dès que le robot lève sa protection",
        ),
    )
    val began=SystemClock.elapsedRealtime()
    event(
        "route_protection_pause",
        tr("Robot protection during mowing: waiting for it to clear", "Protection du robot pendant la tonte : attente de sa levée"),
        mapOf(
            "reason" to pause.message,
        "edge" to pause.index,"count" to protectionPauses,"waitMs" to ProtectionPause.waitMs(state.value.telemetry.selfCheck),
        "selfCheckName" to SelfCheck.name(state.value.telemetry.selfCheck)))
    val wait=ProtectionPause.Wait(began)
    try {
        while (true) {
            check(state.value.ready && !closing && log.healthy) { tr("BLE interrupted during the pause", "BLE interrompu pendant la pause") }
            val now=SystemClock.elapsedRealtime()
            check(now-devicePrevious in 0..2000) { tr("Robot state stale during the pause", "État robot périmé pendant la pause") }
            val live=state.value.telemetry
            if (wait.update(now,live.robotState,live.selfCheck)) break
            delay(200)
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: IllegalStateException) {
        throw IllegalStateException(tr("${pause.message}: ${error.message}", "${pause.message} : ${error.message}"))
    }
    event("route_protection_cleared",tr("Protection cleared by the robot: mowing resumes", "Protection levée par le robot : reprise de la tonte"),mapOf("reason" to pause.message,
        "waitedMs" to SystemClock.elapsedRealtime()-began,"count" to protectionPauses))
    return recoverDrift(RouteDrift(pause.index,pause.message ?: tr("Protection cleared", "Protection levée")),protection=true)
}
/**
 * Tracking lost by the gateway ([RouteLegLost]): start order lost in a Wi-Fi outage (return at the low
 * threshold on 10-15, 16:15:10) or gateway restarted; robot stopped by it. Same resume as after a trajectory
 * exit, from the real pose and without skipped cutting. Returns the resume edge.
 */
internal suspend fun RouteMission.recoverLostLeg(lost: RouteLegLost): Int {
    if (lost.stall) {
        // Congested gateway Bluetooth with the robot stop confirmed: own budget, and a pause for the queue to drain.
        check(linkStallRecoveries < LinkStall.MAX_RESUMES) {
            tr(
                "${lost.message}: ${LinkStall.MAX_RESUMES} resumes already done, link too unstable",
                "${lost.message} : ${LinkStall.MAX_RESUMES} reprises déjà faites, liaison trop instable",
            )
        }
        linkStallRecoveries++
        event(
            "route_link_stall_recovery",
            tr(
                "Gateway Bluetooth congested, robot stopped: resuming from the robot's real position",
                "Bluetooth de la passerelle saturé, robot arrêté : reprise depuis la position réelle du robot",
            ),
            mapOf("edge" to lost.index, "count" to linkStallRecoveries, "reason" to lost.message, "settleMs" to LinkStall.SETTLE_MS),
        )
        routeStatus(
            RoutePhase.FOLLOWING,
            tr(
                "${lost.message} · robot stopped, resuming in ${LinkStall.SETTLE_MS / 1000} s",
                "${lost.message} · robot arrêté, reprise dans ${LinkStall.SETTLE_MS / 1000} s",
            ),
        )
        delay(LinkStall.SETTLE_MS)
    } else {
        check(lostLegRecoveries < MAX_LOST_LEG_RECOVERIES) {
            tr(
                "${lost.message}: $MAX_LOST_LEG_RECOVERIES resumes already done, link too unstable",
                "${lost.message} : $MAX_LOST_LEG_RECOVERIES reprises déjà faites, liaison trop instable",
            )
        }
        lostLegRecoveries++
        event(
            "route_lost_leg_recovery",
            tr(
                "Tracking lost by the gateway: resuming from the robot's real position",
                "Suivi perdu par la passerelle : reprise depuis la position réelle du robot",
            ),
            mapOf("edge" to lost.index, "count" to lostLegRecoveries),
        )
    }
    // Robot reports resumed after reconnection: waited for (10 s at most) before the confirmed stop and the link.
    val deadline=SystemClock.elapsedRealtime()+10_000
    while (gatewayOutageSince!=0L || runCatching { freshState() }.isFailure) {
        if (SystemClock.elapsedRealtime()>=deadline) break
        delay(300)
    }
    return recoverDrift(RouteDrift(lost.index,lost.message ?: tr("Tracking lost by the gateway", "Suivi perdu par la passerelle")),protection=true)
}

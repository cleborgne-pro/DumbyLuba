package fr.luba.poc.ble

import android.os.SystemClock
import androidx.lifecycle.viewModelScope
import fr.luba.poc.Clock
import fr.luba.poc.alerts.AlertKind
import fr.luba.poc.alerts.Severity
import fr.luba.poc.diagnostics.LiftResume
import fr.luba.poc.gateway.GatewayLink
import fr.luba.poc.gateway.GatewayOta
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.Point
import fr.luba.poc.simulation.DockResume
import fr.luba.poc.simulation.MissionCheckpoint
import fr.luba.poc.simulation.MowingSimulation
import fr.luba.poc.simulation.RouteIntent
import fr.luba.poc.simulation.SmartFeatures
import fr.luba.poc.simulation.SmartResume
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Automatic mowing resume schedulers after an announced ESP32 gateway update or a gateway link loss during
 * recharging ([DockResume]).
 */
internal class RouteResumeScheduler(
    private val host: RobotBle,
    private val orchestrator: RouteOrchestrator,
) {
    /** Route of the current or interrupted mowing: resumed as is after a gateway update. */
    internal var checkpointEngine: MowingSimulation? = null
    /** Announcement of a gateway update ([fr.luba.poc.gateway.GatewayProtocol.OTA_BEGIN_EVENT]); 0 otherwise. */
    private var gatewayUpdateAt = 0L
    internal var gatewayUpdateResume: Job? = null

    /** Recharge cycle of a mowing in progress (return at the low threshold, docking, charging, until leaving the base) ([DockResume]). */
    @Volatile internal var rechargeCycle = false
    /** Test benches: simulated link treated as the gateway for [DockResume] (resume reserved for the gateway). */
    internal var dockResumeAnyLink = false
    private var dockResumeJob: Job? = null

    private var liftResumeJob: Job? = null
    /** Spots of the lifts resumed automatically, for the mowing [liftResumeMission] ([LiftResume.decide]). */
    private val liftResumeSpots = mutableListOf<Point>()
    private var liftResumeMission = 0L

    /** Gateway update announced and not finished yet (resume pending or restart window). */
    internal fun gatewayUpdating(): Boolean = gatewayUpdateAt != 0L && (
        gatewayUpdateResume?.isActive == true ||
            SystemClock.elapsedRealtime() - gatewayUpdateAt <= GatewayOta.RESUME_WINDOW_MS && !host.state.value.ready
        )

    internal fun gatewayUpdateRestart(link: RobotLink, code: Int): Boolean = link is GatewayLink &&
        GatewayLink.gatewayDisconnected(code) && gatewayUpdateAt != 0L &&
        SystemClock.elapsedRealtime() - gatewayUpdateAt <= GatewayOta.RESTART_WINDOW_MS

    /**
     * The ESP32 gateway is about to restart for an update: it stops the robot (blades then speed) and closes the session
     * within 3 s. Mowing in progress and the "Updates during mowing" setting on (otherwise the gateway would have refused it):
     * the mowing resumes by itself from its saved progress as soon as the gateway and the robot are back.
     */
    internal fun gatewayUpdateAnnounced(text: String) {
        gatewayUpdateAt = SystemClock.elapsedRealtime()
        val s = host.state.value
        val engine = checkpointEngine
        val mowing = s.robotRoute.running && orchestrator.routeCheckpoint != null && engine != null
        host.event("gateway_update_announced", text, mapOf("mowing" to mowing, "resumeAllowed" to GatewayOta.duringMowing))
        if (mowing && GatewayOta.duringMowing) {
            engine?.let { planGatewayUpdateResume(it) }
        } else {
            host.status(
                tr(
                    "Gateway update: restarting, automatic reconnection when it is back",
                    "Mise à jour de la passerelle : redémarrage, reconnexion automatique à son retour",
                ),
            )
        }
    }

    /**
     * Mowing resume after the gateway restarts: the only automatic resume after a link loss, because the stop was
     * announced then written by the gateway. Bounded by [GatewayOta.RESUME_WINDOW_MS] and 3 attempts;
     * a refusal (map, position, battery…) leaves the resume to the user and raises an alert.
     */
    private fun planGatewayUpdateResume(engine: MowingSimulation) {
        gatewayUpdateResume?.cancel()
        gatewayUpdateResume = host.viewModelScope.launch {
            val began = SystemClock.elapsedRealtime()
            val deadline = began + GatewayOta.RESUME_WINDOW_MS
            var attempts = 0
            var lastRefusal = tr("gateway or robot not back in time", "passerelle ou robot non revenus à temps")
            var lastRetry = 0L
            delay(5000)
            while (SystemClock.elapsedRealtime() < deadline) {
                delay(2000)
                val now = SystemClock.elapsedRealtime()
                val s = host.state.value
                if (host.userDisconnected || host.userStopAt > began) {
                    host.event("gateway_update_resume_cancelled", tr("Resume canceled: STOP or disconnection requested", "Reprise annulée : STOP ou déconnexion demandés"))
                    return@launch
                }
                if (s.robotRoute.running) {
                    host.event("gateway_update_resume_skipped", tr("Mowing already restarted", "Tonte déjà relancée"))
                    return@launch
                }
                val checkpoint = s.missionCheckpoint
                if (checkpoint == null) {
                    host.event("gateway_update_resume_skipped", tr("No mowing to resume", "Aucune tonte à reprendre"))
                    return@launch
                }
                // Gateway back but link not reopened yet (reconnections exhausted during the write): restart the search.
                if (host.gatt == null && !host.closing && now - lastRetry >= 5000) {
                    lastRetry = now
                    host.retryGatewayLink()
                }
                val settled = s.ready && host.gatt != null && !host.closing && host.readyAt > gatewayUpdateAt &&
                    now - host.readyAt >= 8000 && host.lastTelemetry != 0L && host.positionPrevious != 0L &&
                    now - host.positionPrevious <= 2000 && !s.mapLoading
                if (!settled) continue
                attempts++
                if (orchestrator.startRoute(engine, checkpoint.cutting, checkpoint.heightMm, RouteIntent.FOLLOW, checkpoint)) {
                    host.event(
                        "gateway_update_resumed",
                        tr("Mowing resumed after the gateway update", "Tonte reprise après la mise à jour de la passerelle"),
                        mapOf("attempt" to attempts, "afterMs" to now - gatewayUpdateAt, "edge" to checkpoint.edge, "progress" to checkpoint.progress),
                    )
                    host.status(tr("Mowing resumed after the gateway update", "Tonte reprise après la mise à jour de la passerelle"))
                    return@launch
                }
                lastRefusal = host.state.value.robotRoute.status.removePrefix(tr("Start refused: ", "Départ refusé : "))
                if (attempts >= 3) break
                delay(8000)
            }
            host.event(
                "gateway_update_resume_failed",
                tr("Automatic resume impossible after the gateway update", "Reprise automatique impossible après la mise à jour de la passerelle"),
                mapOf("attempts" to attempts, "reason" to lastRefusal),
            )
            host.alerts.alert(
                AlertKind.RESUME_FAILED,
                Severity.WARNING,
                tr(
                    "Gateway update: automatic resume impossible ($lastRefusal). Resume manually.",
                    "Mise à jour de la passerelle : reprise automatique impossible ($lastRefusal). Reprendre à la main.",
                ),
            )
        }
    }

    /**
     * Mowing resume after losing the gateway during the recharge ([DockResume]): link back and stable, robot charging on
     * the base (Mammotion docking finished), then resume from the saved progress, like "Resume" (charge up to the high
     * threshold if needed, leave the base, link). Bounded by [DockResume.WINDOW_MS] and [DockResume.MAX_ATTEMPTS]
     * attempts; a refusal leaves the resume to the user and raises an alert.
     */
    internal fun planDockResume(engine: MowingSimulation, cause: String) {
        if (dockResumeJob?.isActive == true) return
        val since = SystemClock.elapsedRealtime()
        host.event(
            "dock_resume_planned",
            tr(
                "Gateway lost during the recharge: mowing resumes by itself once the robot is charging and the link is back",
                "Passerelle perdue pendant la recharge : tonte reprise seule, robot en charge et liaison revenue",
            ),
            mapOf("cause" to cause),
        )
        val waiting = tr(
            "Automatic resume as soon as the robot is charging on the base and the gateway is back",
            "Reprise automatique dès que le robot est en charge sur la base et la passerelle revenue",
        )
        host.update { it.copy(autoResumeStatus = waiting) }
        dockResumeJob = host.viewModelScope.launch {
            fun done(text: String) {
                host.update { it.copy(autoResumeStatus = "") }
                host.status(text)
            }
            val deadline = since + DockResume.WINDOW_MS
            var attempts = 0
            var lastRefusal = tr("gateway or robot not back in time", "passerelle ou robot non revenus à temps")
            var lastRetry = 0L
            delay(3000)
            while (SystemClock.elapsedRealtime() < deadline) {
                delay(2000)
                val now = SystemClock.elapsedRealtime()
                val s = host.state.value
                if (host.userDisconnected || host.userStopAt > since) {
                    host.event("dock_resume_cancelled", tr("Resume canceled: STOP or disconnection requested", "Reprise annulée : STOP ou déconnexion demandés"))
                    done(tr("Automatic resume canceled", "Reprise automatique annulée"))
                    return@launch
                }
                if (s.robotRoute.running) {
                    host.event("dock_resume_skipped", tr("Mowing already restarted", "Tonte déjà relancée"))
                    host.update { it.copy(autoResumeStatus = "") }
                    return@launch
                }
                val checkpoint = s.missionCheckpoint
                if (checkpoint == null) {
                    host.event("dock_resume_skipped", tr("No mowing to resume (abandoned)", "Aucune tonte à reprendre (abandonnée)"))
                    done(tr("Automatic resume canceled", "Reprise automatique annulée"))
                    return@launch
                }
                // Automatic reconnections exhausted: restart the gateway search.
                if (host.gatt == null && !host.closing && now - lastRetry >= 5000) {
                    lastRetry = now
                    host.retryGatewayLink()
                }
                val settled = s.ready && host.gatt != null && !host.closing && now - host.readyAt >= DockResume.SETTLE_MS &&
                    host.lastTelemetry != 0L && now - host.devicePrevious <= DockResume.FRESH_REPORT_MS &&
                    !s.mapLoading && checkpoint.robotId == s.selected?.address
                if (!settled) continue
                val t = s.telemetry
                if (!DockResume.docked(t.robotState, t.chargeState)) {
                    lastRefusal = tr(
                        "robot not charging on the base (state ${t.robotState ?: "?"}, charge ${t.chargeState ?: "?"})",
                        "robot pas en charge sur la base (état ${t.robotState ?: "?"}, charge ${t.chargeState ?: "?"})",
                    )
                    host.update { it.copy(autoResumeStatus = tr("$waiting · robot not charging yet", "$waiting · robot pas encore en charge")) }
                    continue
                }
                attempts++
                if (orchestrator.startRoute(engine, checkpoint.cutting, checkpoint.heightMm, RouteIntent.FOLLOW, checkpoint)) {
                    host.event(
                        "dock_resume_resumed",
                        tr("Mowing resumed on its own after the gateway was lost during recharging", "Tonte reprise seule après la perte de la passerelle pendant la recharge"),
                        mapOf("attempt" to attempts, "afterMs" to now - since, "edge" to checkpoint.edge, "progress" to checkpoint.progress),
                    )
                    done(tr("Mowing resumed after the gateway was lost during recharging", "Tonte reprise après la perte de la passerelle pendant la recharge"))
                    return@launch
                }
                lastRefusal = host.state.value.robotRoute.status.removePrefix(tr("Start refused: ", "Départ refusé : "))
                if (attempts >= DockResume.MAX_ATTEMPTS) break
                delay(8000)
            }
            host.event(
                "dock_resume_failed",
                tr(
                    "Automatic resume impossible after the gateway was lost during recharging",
                    "Reprise automatique impossible après la perte de la passerelle pendant la recharge",
                ),
                mapOf("attempts" to attempts, "reason" to lastRefusal),
            )
            done(tr("Automatic resume impossible: $lastRefusal", "Reprise automatique impossible : $lastRefusal"))
            host.alerts.alert(
                AlertKind.RESUME_FAILED,
                Severity.WARNING,
                tr(
                    "Gateway lost during recharging: automatic resume impossible ($lastRefusal). Resume manually.",
                    "Passerelle perdue pendant la recharge : reprise automatique impossible ($lastRefusal). Reprendre à la main.",
                ),
            )
        }
    }

    /** Automatic resume after a lift canceled: STOP by the user (app or robot button), pause, disconnection. */
    internal fun cancelLiftResume(reason: String) {
        if (liftResumeJob?.isActive != true) return
        liftResumeJob?.cancel(); liftResumeJob = null
        host.update { it.copy(autoResumeStatus = "") }
        host.event(
            "lift_resume_cancelled",
            tr("Automatic resume after the lift canceled: $reason", "Reprise automatique après le soulèvement annulée : $reason"),
        )
    }

    /**
     * Mowing stopped by the robot's lift or tilt sensor ([LiftResume], opt-in): once the robot is level, has not been
     * lifted again and has not moved for [LiftResume.SETTLE_MS], the lifted place is skipped like a blockage
     * ([SmartResume.deferBlocked]: segment deferred to the end of the mowing, given up if lifted again during that
     * retry) and the mowing resumes from there. At most [LiftResume.MAX_PER_MISSION] times per mowing; refused, or the
     * robot not settled within [LiftResume.WINDOW_MS], the resume is left to the user with an alert.
     */
    internal fun planLiftResume(reason: String, at: Point?) {
        if (!SmartFeatures.liftResume || liftResumeJob?.isActive == true) return
        val engine = checkpointEngine ?: return
        val mission = orchestrator.routeCheckpoint?.startedAt ?: host.state.value.missionCheckpoint?.startedAt ?: return
        if (mission != liftResumeMission) {
            liftResumeMission = mission
            liftResumeSpots.clear()
        }
        // Lifted while retrying a segment deferred at that place: that segment will be given up.
        val retry = at != null && host.state.value.missionCheckpoint?.activeBlocked?.let { it.distance(at) < SmartResume.SAME_SPOT_M } == true
        when (val decision = LiftResume.decide(liftResumeSpots, at, retry)) {
            is LiftResume.Decision.Refuse -> {
                host.event(
                    "lift_resume_refused",
                    tr("No automatic resume after the lift: ${decision.reason}", "Pas de reprise automatique après le soulèvement : ${decision.reason}"),
                    mapOf("x" to at?.x, "y" to at?.y, "resumes" to liftResumeSpots.size),
                )
                host.alerts.alert(
                    AlertKind.RESUME_FAILED,
                    Severity.WARNING,
                    tr(
                        "Lift: no automatic resume (${decision.reason}). Check the robot and the ground, then resume manually.",
                        "Soulèvement : pas de reprise automatique (${decision.reason}). Vérifiez le robot et le sol, puis reprenez à la main.",
                    ),
                )
                return
            }
            LiftResume.Decision.Resume -> Unit
        }
        val spot = requireNotNull(at)
        val since = SystemClock.elapsedRealtime()
        val waiting = tr(
            "Automatic resume once the robot is level and still for ${LiftResume.SETTLE_MS / 1000} s",
            "Reprise automatique dès que le robot est à plat et immobile ${LiftResume.SETTLE_MS / 1000} s",
        )
        host.event(
            "lift_resume_planned",
            tr("Lift: mowing resumes by itself once the robot is level and still", "Soulèvement : tonte reprise seule une fois le robot à plat et immobile"),
            mapOf("reason" to reason, "x" to spot.x, "y" to spot.y, "resumes" to liftResumeSpots.size),
        )
        host.update { it.copy(autoResumeStatus = waiting) }
        liftResumeJob = host.viewModelScope.launch { runLiftResume(engine, mission, spot, since) }
    }

    private suspend fun runLiftResume(engine: MowingSimulation, mission: Long, spot: Point, since: Long) {
        fun done(text: String) {
            host.update { it.copy(autoResumeStatus = "") }
            host.status(text)
        }
        var stillSince = 0L
        var stillAt: Point? = null
        var lastRefusal = tr("robot not level and still in time", "robot pas à plat et immobile à temps")
        while (SystemClock.elapsedRealtime() - since < LiftResume.WINDOW_MS) {
            delay(1000)
            val now = SystemClock.elapsedRealtime()
            val s = host.state.value
            if (host.userDisconnected || host.userStopAt > since) {
                host.event("lift_resume_cancelled", tr("Resume canceled: STOP or disconnection requested", "Reprise annulée : STOP ou déconnexion demandés"))
                done(tr("Automatic resume canceled", "Reprise automatique annulée"))
                return
            }
            if (s.robotRoute.running) {
                host.update { it.copy(autoResumeStatus = "") }
                return
            }
            val checkpoint = s.missionCheckpoint
            if (checkpoint == null || checkpoint.startedAt != mission) {
                host.event("lift_resume_cancelled", tr("No mowing to resume (abandoned)", "Aucune tonte à reprendre (abandonnée)"))
                done(tr("Automatic resume canceled", "Reprise automatique annulée"))
                return
            }
            val t = s.telemetry
            val fresh = s.ready && host.gatt != null && !host.closing && host.lastTelemetry != 0L && now - host.devicePrevious <= 3000
            val position = if (t.x != null && t.y != null) Point(t.x, t.y) else null
            if (!fresh || position == null || !LiftResume.level(t.selfCheck) || now - host.messages.lastLiftAt < LiftResume.SETTLE_MS) {
                stillSince = 0L; stillAt = null
                lastRefusal = if (!LiftResume.level(t.selfCheck)) {
                    tr("robot still reporting a lift", "robot signale encore un soulèvement")
                } else {
                    tr("robot link or position not available", "liaison ou position du robot indisponible")
                }
                continue
            }
            if (stillAt == null || stillAt.distance(position) > LiftResume.STILL_M) {
                stillAt = position; stillSince = now; continue
            }
            if (now - stillSince < LiftResume.SETTLE_MS) continue
            val refusal = resumeAfterLift(engine, checkpoint, spot, now - since, ::done) ?: return
            lastRefusal = refusal
            break
        }
        host.event(
            "lift_resume_failed",
            tr("Automatic resume impossible after the lift", "Reprise automatique impossible après le soulèvement"),
            mapOf("reason" to lastRefusal),
        )
        done(tr("Automatic resume impossible: $lastRefusal", "Reprise automatique impossible : $lastRefusal"))
        host.alerts.alert(
            AlertKind.RESUME_FAILED,
            Severity.WARNING,
            tr("Lift: automatic resume impossible ($lastRefusal). Resume manually.", "Soulèvement : reprise automatique impossible ($lastRefusal). Reprendre à la main."),
        )
    }

    /** Defers the lifted segment and restarts the mowing; returns null once finished/resumed, or a refusal reason. */
    private fun resumeAfterLift(
        engine: MowingSimulation,
        checkpoint: MissionCheckpoint,
        spot: Point,
        afterMs: Long,
        done: (String) -> Unit,
    ): String? {
        liftResumeSpots += spot
        // Lifted place skipped like a blockage: deferred to the end of the mowing, or given up on its retry.
        val deferral = runCatching { SmartResume.deferBlocked(engine.edges, checkpoint, spot) }.getOrNull()
            ?: return tr("nothing left to mow away from the lift", "plus rien à tondre loin du soulèvement")
        val next = deferral.checkpoint.copy(updatedAt = Clock.now())
        orchestrator.persistCheckpoint(next, force = true)
        host.event(
            "lift_segment_skipped",
            if (deferral.abandonedM > 0.0) {
                tr("Lifted again at the same place: %.1f m given up", "Soulevé de nouveau au même endroit : %.1f m abandonnés").format(deferral.abandonedM)
            } else {
                tr("Lift: %.1f m deferred to the end of the mowing", "Soulèvement : %.1f m reportés en fin de tonte").format(deferral.deferredM)
            },
            mapOf(
                "x" to spot.x, "y" to spot.y, "deferredM" to deferral.deferredM, "abandonedM" to deferral.abandonedM,
                "targetX" to deferral.target.x, "targetY" to deferral.target.y, "portions" to 1 + next.deferred.size,
            ),
        )
        if (SmartResume.mowingDone(engine.edges, next)) {
            host.event("lift_resume_done", tr("Nothing left to mow after the lifted place", "Plus rien à tondre après l'endroit soulevé"))
            done(tr("Mowing finished: the lifted place was given up", "Tonte terminée : l'endroit soulevé a été abandonné"))
            return null
        }
        if (orchestrator.startRoute(engine, next.cutting, next.heightMm, RouteIntent.FOLLOW, next)) {
            host.event(
                "lift_resume_resumed",
                tr("Mowing resumed on its own after a brief lift", "Tonte reprise seule après un bref soulèvement"),
                mapOf("afterMs" to afterMs, "edge" to next.edge, "progress" to next.progress, "resumes" to liftResumeSpots.size),
            )
            done(
                if (deferral.abandonedM > 0.0) {
                    tr("Mowing resumed: %.1f m given up where it was lifted again", "Tonte reprise : %.1f m abandonnés là où il a été soulevé de nouveau")
                        .format(deferral.abandonedM)
                } else {
                    tr("Mowing resumed: %.1f m around the lift deferred to the end", "Tonte reprise : %.1f m autour du soulèvement reportés en fin de tonte")
                        .format(deferral.deferredM)
                },
            )
            return null
        }
        return host.state.value.robotRoute.status.removePrefix(tr("Start refused: ", "Départ refusé : "))
    }

}

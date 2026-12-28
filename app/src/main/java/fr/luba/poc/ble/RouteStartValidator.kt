package fr.luba.poc.ble

import android.os.SystemClock
import fr.luba.poc.diagnostics.NavSafety
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.Point
import fr.luba.poc.mowing.WorkWindowSetting
import fr.luba.poc.planning.RoutePlanning
import fr.luba.poc.protocol.ModelSupport
import fr.luba.poc.protocol.Telemetry
import fr.luba.poc.simulation.MissionCheckpoint
import fr.luba.poc.simulation.MissionProgress
import fr.luba.poc.simulation.MissionResume
import fr.luba.poc.simulation.MowingSimulation
import fr.luba.poc.simulation.ReturnReserve
import fr.luba.poc.simulation.RobotRoute
import fr.luba.poc.simulation.RouteIntent
import fr.luba.poc.simulation.RouteRecharge
import fr.luba.poc.simulation.SmartResume
import fr.luba.poc.simulation.TrajectoryPlanner
import java.time.LocalTime

internal data class ValidatedRouteStart(
    val robotId: String,
    val engineFingerprint: String,
    val savedResume: MissionCheckpoint?,
    val skippedNow: Double,
    val recharge: RouteRecharge,
    val returnReserve: Int,
    val t: Telemetry,
    val initiallyDocked: Boolean,
    val physicalRoutes: TrajectoryPlanner,
)

/** Precondition validator for starting or resuming a route mission ([RouteOrchestrator]). */
internal class RouteStartValidator(private val host: RobotBle) {
    internal fun validate(
        engine: MowingSimulation,
        heightMm: Int,
        intent: RouteIntent,
        saved: MissionCheckpoint?,
        skipTo: MissionResume?,
    ): ValidatedRouteStart {
        val s = host.state.value
        RobotRoute.requireExecutable(engine.preview)
        check(!s.silenceTest.running) { tr("Finish the command cutoff test first", "Terminer l'essai de coupure des commandes") }
        // Read-only mode: no route (mowing, survey, move, return or base exit) on a model that is not validated.
        ModelSupport.refusal(s.selected?.name)?.let { error(it) }
        val robotId = requireNotNull(s.selected?.address) { tr("No robot selected", "Robot non sélectionné") }
        val engineFingerprint = if (intent == RouteIntent.FOLLOW) MissionProgress.fingerprint(engine.edges) else ""
        if (saved != null) validateSavedCheckpoint(engine, engineFingerprint, intent, saved, robotId, skipTo)
        val savedResume = saved?.let { MissionProgress.skipped(it, engine.edges, skipTo) }
        val skippedNow = if (saved != null && savedResume != null) savedResume.skippedMeters - saved.skippedMeters else 0.0
        if (savedResume != null) {
            check(!SmartResume.mowingDone(engine.edges, savedResume)) {
                tr("Mowing already finished: use return to base", "Tonte déjà terminée : utiliser le retour à la base")
            }
        }
        s.cutHeights.requireHeight(heightMm)
        // Working hours: neither mowing nor leaving the base outside them; return to base remains allowed.
        if (intent != RouteIntent.RETURN_TO_BASE) WorkWindowSetting.value.refusal(LocalTime.now())?.let { error(it) }
        val recharge = RouteRecharge(engine.config.returnPercent.toInt(), engine.config.resumePercent.toInt())
        val returnReserve = ReturnReserve.sanitize(Math.round(engine.config.returnReservePercent).toInt(), recharge.low)
        check(engine.config.baseEntryHeadingDegrees != null) { tr("Real base axis required for docking", "Axe réel de la base requis pour l'accostage") }
        val t = s.telemetry
        val initiallyDocked = t.chargeState in setOf(1, 2)
        if (intent == RouteIntent.LEAVE_BASE) {
            check(initiallyDocked) { tr("Charging contact required to leave the base", "Contact de charge requis pour sortir de la base") }
        }
        if (initiallyDocked) {
            check(t.x != null && t.y != null && Point(t.x, t.y).distance(engine.base) <= 0.25) {
                tr("Charging observed far from the configured base", "Charge observée loin de la base configurée")
            }
        }
        checkActiveGuards(engine, heightMm, t, initiallyDocked)
        // Physical geometry (obstacles at their real radius, no margin): possible clearance at the start.
        val physicalRoutes = RoutePlanning.physical(
            engine.map,
            s.planningObstacles,
            recordedBoundary = !engine.map.source.contains("DÉMONSTRATION", true),
            robot = s.robotProfile.envelope,
        )
        return ValidatedRouteStart(robotId, engineFingerprint, savedResume, skippedNow, recharge, returnReserve, t, initiallyDocked, physicalRoutes)
    }

    private fun validateSavedCheckpoint(
        engine: MowingSimulation,
        engineFingerprint: String,
        intent: RouteIntent,
        saved: MissionCheckpoint,
        robotId: String,
        skipTo: MissionResume?,
    ) {
        check(intent == RouteIntent.FOLLOW && saved.robotId == robotId) {
            tr("Resume reserved for the robot of the interrupted mowing", "Reprise réservée au robot de la tonte interrompue")
        }
        check(saved.mapKey == MissionProgress.mapKey(engine.map)) {
            tr(
                "Map changed since the interruption: resume impossible, start a new mowing",
                "Carte modifiée depuis l'interruption : reprise impossible, relancer une tonte",
            )
        }
        check(saved.planFingerprint == engineFingerprint && saved.edgeCount == engine.edges.size) {
            tr(
                "Re-prepared route differs (base, access or obstacles changed): resume impossible, start a new mowing",
                "Trajet re-préparé différent (base, accès ou obstacles modifiés) : reprise impossible, relancer une tonte",
            )
        }
        // "Resume further on": point chosen on the map, further along the remaining stripes, without overlap.
        if (skipTo != null) {
            check(saved.linear) {
                tr(
                    "Resume further on unavailable: the remainder was reordered (smart resume)",
                    "Reprendre plus loin indisponible : le reste a été réordonné (reprise intelligente)",
                )
            }
        }
    }

    private fun checkActiveGuards(engine: MowingSimulation, heightMm: Int, t: Telemetry, initiallyDocked: Boolean) {
        val s = host.state.value
        check(
            !s.taskStopPending && !s.robotRoute.running && !s.manualActive &&
                !s.navTest.running && !s.teach.running && host.preparationJob?.isActive != true &&
                host.blades.heightTarget == null && !host.blades.bladeMayBeOn && !host.blades.bladeOffPending &&
                !s.backOffPending && !s.unlockPending,
        ) { tr("Finish the current activity first", "Terminer l'activité en cours") }
        check(s.ready && host.gatt != null && !host.closing && host.log.healthy && host.queue.size <= 4) { tr("BLE not ready", "BLE non prêt") }
        check(engine.map == s.robotMap && engine.map.complete) {
            tr("The route must use the connected robot's map", "Le trajet doit utiliser la carte du robot connecté")
        }
        val dockedRobotState = if (initiallyDocked && t.robotState in setOf(11, 15, 39)) 11 else t.robotState
        val reserveGuard = if (initiallyDocked) -1 else RouteRecharge.RESERVE_PERCENT
        NavSafety.startFailure(
            s.selected?.name,
            SystemClock.elapsedRealtime() - host.devicePrevious,
            t.battery,
            dockedRobotState,
            host.guardSensors(t.sensorStatus),
            t.selfCheck,
            s.campaign.running,
            s.bladeTestActive,
            s.mapLoading,
            heightMm,
            reserveGuard,
            heights = s.cutHeights,
        )?.let { error(it) }
        NavSafety.automaticPositionFailure(SystemClock.elapsedRealtime() - host.positionPrevious, t.x, t.y)?.let { error(it) }
    }
}

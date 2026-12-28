package fr.luba.poc.ble

import android.os.SystemClock
import fr.luba.poc.diagnostics.NavConfig
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.AreaNames
import fr.luba.poc.map.MapCorrection
import fr.luba.poc.map.MapShape
import fr.luba.poc.map.Point
import fr.luba.poc.map.RobotMap
import fr.luba.poc.mapsync.MapSyncPlanner
import fr.luba.poc.mapsync.MapSyncPort
import fr.luba.poc.mapsync.SyncItem
import fr.luba.poc.mapsync.SyncKind
import fr.luba.poc.obstacles.LocalObstacle
import fr.luba.poc.proto.MctrlNavProto
import fr.luba.poc.protocol.ModelSupport
import fr.luba.poc.simulation.BaseStore
import fr.luba.poc.simulation.MapBase
import fr.luba.poc.simulation.PathFollower
import fr.luba.poc.simulation.PointPlanner
import fr.luba.poc.simulation.TrajectoryPlanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Robot side of the sync of the local corrections into the Mammotion map held by the robot ([fr.luba.poc.mapsync],
 * [RobotBle.mapSync]): the robot drives each outline on its own, blades stopped, while it records it. Checks, moves to
 * the outlines and recording commands, over the link of [host]. Page: Map sheet → Sync with the Mammotion app.
 */
internal class MapSyncLink(private val host: RobotBle) : MapSyncPort {
    private val state get() = host.state
    private val commands get() = host.commands
    private val closing get() = host.closing
    private fun send(payload: ByteArray, label: String) = host.send(payload, label)
    private fun event(kind: String, text: String, fields: Map<String, Any?> = emptyMap()) = host.event(kind, text, fields)

    override fun refusal(): String? {
        val ui = state.value
        return when {
            !ModelSupport.motionValidated(ui.selected?.name) -> tr("Writing to the robot map is reserved for a validated LUBA 2 (Luba-VS, Luba-VP)",
                "L'écriture dans la carte du robot est réservée à un LUBA 2 validé (Luba-VS, Luba-VP)")
            host.gatt == null || !ui.ready || closing -> tr("Connect the robot (Bluetooth or gateway) first", "Connectez d'abord le robot (Bluetooth ou passerelle)")
            !ui.mammotionMap.complete || ui.mammotionMap.source.contains("DÉMONSTRATION", true) -> tr("Read the robot map first", "Lisez d'abord la carte du robot")
            ui.mapLoading -> tr("Wait for the end of the map reading", "Attendez la fin de la lecture de la carte")
            ui.robotRoute.running || ui.navTest.running || host.navigation.navJob != null || ui.manualActive || ui.driven != null ||
                ui.borderFrontal.running || ui.teach.running || ui.campaign.running || ui.bladeTestActive ->
                tr("Stop the current activity of the robot first", "Arrêtez d'abord l'activité en cours du robot")
            (ui.telemetry.battery ?: 0) <= SYNC_BATTERY_FLOOR ->
                tr("Battery unknown or ≤ $SYNC_BATTERY_FLOOR %: charge the robot first", "Batterie inconnue ou ≤ $SYNC_BATTERY_FLOOR % : rechargez d'abord le robot")
            else -> null
        }
    }

    override fun robotPosition(): Point? = state.value.telemetry.let { t ->
        val x = t.x; val y = t.y
        if (x != null && y != null && x.isFinite() && y.isFinite()) Point(x, y) else null
    }

    private fun base(map: RobotMap): MapBase? = runCatching { BaseStore(host.getApplication(), map).resolve(map) }.getOrNull()

    private fun station(map: RobotMap): Point? = base(map)?.point ?: map.station?.point

    /** Station kept out of the outlines: its safety zone (the moves neither enter nor start there) plus a margin. */
    private fun stationClearance(map: RobotMap): Double = base(map)?.takeIf { it.entryHeadingDegrees != null }?.let {
        maxOf(MapSyncPlanner.STATION_CLEARANCE_M, TrajectoryPlanner.baseSafetyRadius(it.approachDistanceM) + MapSyncPlanner.STATION_MARGIN_M)
    } ?: MapSyncPlanner.STATION_CLEARANCE_M

    private fun accesses(map: RobotMap): List<List<Point>> = runCatching { BaseStore(host.getApplication(), map).accesses() }.getOrDefault(emptyList())

    private fun check(map: RobotMap, obstacles: List<LocalObstacle>, accesses: List<List<Point>>): (List<Point>) -> String? = { trace ->
        try { PointPlanner.tracePlan(map, trace, obstacles, accesses); null }
        catch (e: IllegalArgumentException) { e.message ?: e.javaClass.simpleName }
        catch (e: IllegalStateException) { e.message ?: e.javaClass.simpleName }
    }

    override suspend fun differences(): List<SyncItem> {
        val ui = state.value
        val station = station(ui.robotMap)
        val clearance = stationClearance(ui.robotMap)
        val accesses = accesses(ui.robotMap)
        return withContext(Dispatchers.Default) {
            MapSyncPlanner.differences(ui.mammotionMap, ui.correctedMap, ui.mapCorrections, station = station,
                check = check(ui.robotMap, ui.obstacles, accesses), stationClearanceM = clearance)
        }
    }

    override fun recreate(shape: MapShape): SyncItem? {
        val ui = state.value
        return MapSyncPlanner.recreate(shape, station = station(ui.robotMap), check = check(ui.robotMap, ui.obstacles, accesses(ui.robotMap)),
            stationClearanceM = stationClearance(ui.robotMap))
    }

    private fun config(drawState: Int?) = NavConfig(pointDestination = true, linearSpeed = PathFollower.linearFor(state.value.trajectorySpeedPercent)
        .let { if (drawState != null) minOf(it, MapSyncPlanner.TRACE_LINEAR) else it },
        angularSpeed = PathFollower.angularLimit(state.value.trajectorySpeedPercent), automatic = true, maxDurationMs = 600_000, maxRadiusM = 200.0,
        batteryFloor = SYNC_BATTERY_FLOOR - 5, drawState = drawState, keepHeading = true)

    /**
     * Starts a drive with [start] and waits for its end: null if it reached its end, otherwise its refusal or stop
     * reason (a refusal without its own drive status is read from the general status line).
     */
    /** The last [drive] really started (false: refused before any movement). */
    private var started = false

    private suspend fun drive(progress: ((Double) -> Unit)?, start: () -> Unit): String? {
        // A move only starts from READY (or the recording state for a recorded outline): after the previous drive the
        // robot leaves its manual mode within about a second.
        // Robot on its base: charging states accepted like a move to a point (it leaves the station in a straight line).
        val stateOk: (Int?) -> Boolean = { it == 11 || it in NavConfig.DRAW_STATES ||
            (state.value.telemetry.chargeState in setOf(1, 2) && it in setOf(15, 39)) }
        if (!waitState(6000, stateOk)) return tr("robot not ready (state ${state.value.telemetry.robotState})", "robot non prêt (état ${state.value.telemetry.robotState})")
        val navBefore = state.value.navTest.status
        val statusBefore = state.value.status
        start()
        started = state.value.navTest.running
        if (!started) return when {
            state.value.navTest.status != navBefore -> state.value.navTest.status
            state.value.status != statusBefore -> state.value.status
            else -> tr("drive refused", "déplacement refusé")
        }
        while (state.value.navTest.running || host.navigation.navJob != null) {
            val nav = state.value.navTest
            if (progress != null && nav.segmentCount > 0) progress(nav.segmentIndex.toDouble() / nav.segmentCount)
            delay(250)
        }
        val nav = state.value.navTest
        return if (nav.outcome == "PASS") null else nav.status
    }

    /** Waits until [ok] accepts the robot state; false after [timeoutMs] or if the link drops. */
    private suspend fun waitState(timeoutMs: Long, ok: (Int?) -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!ok(state.value.telemetry.robotState)) {
            if (!state.value.ready || closing || SystemClock.elapsedRealtime() >= deadline) return false
            delay(200)
        }
        return true
    }

    override suspend fun driveTo(targets: List<Point>): String? {
        var refusal: String? = null
        for (target in targets) {
            val reason = drive(null) { host.navigation.startMapNavigation(config(null), target) } ?: return null
            // Interrupted after it started: no other attempt. Refused before moving: next point.
            if (started) return reason
            event("map_sync_approach_refused", reason, mapOf("x" to target.x, "y" to target.y))
            refusal = reason
        }
        return refusal ?: tr("no point to drive to", "aucun point à rejoindre")
    }

    override suspend fun startRecording(kind: SyncKind): String? {
        // After a move the manual mode is left (blades OFF): wait for READY, insist once if it lingers.
        if (!waitState(3000) { it == 11 } && state.value.telemetry.robotState == 20 && state.value.ready && !closing)
            send(commands.manualBlades(false, host.navigation.navConfig.heightMm), "MAP_SYNC_EXIT_MANUAL")
        if (!waitState(4000) { it == 11 }) return tr("robot not ready (state ${state.value.telemetry.robotState}, 11 expected)",
            "robot non prêt (état ${state.value.telemetry.robotState}, 11 attendu)")
        send(commands.startMapRecording(kind.type), "MAP_SYNC_RECORD_START type=${kind.type}")
        event("map_sync_record_start", tr("Recording requested from the robot", "Enregistrement demandé au robot"), mapOf("type" to kind.type, "expectedState" to kind.drawState))
        if (!waitState(10_000) { it == kind.drawState }) return tr("robot state ${state.value.telemetry.robotState} after 10 s, ${kind.drawState} expected",
            "état du robot ${state.value.telemetry.robotState} après 10 s, ${kind.drawState} attendu")
        return null
    }

    override fun firstDrivable(paths: List<List<Point>>): Int? {
        val ui = state.value
        val routes = try { PointPlanner.traceRoutes(ui.robotMap, ui.obstacles, accesses(ui.robotMap)) }
            catch (e: IllegalArgumentException) { event("map_sync_join_refused", e.message ?: "routes"); return null }
        return paths.indexOfFirst { path -> runCatching { routes.requirePath(path) }.isSuccess }.takeIf { it >= 0 }
    }

    override suspend fun driveExact(path: List<Point>): String? {
        val ui = state.value
        val plan = try { PointPlanner.tracePlan(ui.robotMap, path, ui.obstacles, accesses(ui.robotMap)) }
            catch (e: IllegalArgumentException) { return e.message ?: e.javaClass.simpleName }
            catch (e: IllegalStateException) { return e.message ?: e.javaClass.simpleName }
        // Straight join ending on the outline (half a chassis + 15 cm from the element): faced in place first, an arc
        // under the 25° pivot threshold swung the chassis off the line towards the element (envelope refused).
        return drive(null) { host.navigation.startMapNavigation(config(null), preset = plan.copy(alignAtStart = true)) }
    }

    override suspend fun driveTrace(trace: List<Point>, kind: SyncKind, progress: (Double) -> Unit): String? {
        val here = robotPosition() ?: return tr("robot position unknown", "position du robot inconnue")
        val ui = state.value
        // Joined beforehand: the robot stands on the start (arrival tolerance); a short link is only added beyond it.
        val path = if (here.distance(trace.first()) > 0.3) listOf(here) + trace else trace
        val plan = try { PointPlanner.tracePlan(ui.robotMap, path, ui.obstacles, accesses(ui.robotMap)) }
            catch (e: IllegalArgumentException) { return e.message ?: e.javaClass.simpleName }
            catch (e: IllegalStateException) { return e.message ?: e.javaClass.simpleName }
        // Faced along the first edge in place first: the join leaves the robot at up to 25° from the outline, and the
        // arc that corrected it while recording took the chassis 15 cm towards the element (footprint or corridor
        // check, outline abandoned): 53 failures out of 300 draws of the bench before, 35 after ([MapSyncSweepTest]; 1 with
        // the heading kept from the join, [NavHeadingMemory]).
        // A pivot on the spot adds no recorded point.
        return drive(progress) { host.navigation.startMapNavigation(config(kind.drawState), preset = plan.copy(alignAtStart = true)) }
    }

    override suspend fun endRecording(kind: SyncKind): String? {
        send(commands.endMapRecording(kind.type), "MAP_SYNC_RECORD_END type=${kind.type}")
        event("map_sync_record_end", tr("End of recording requested from the robot", "Fin d'enregistrement demandée au robot"), mapOf("type" to kind.type))
        return if (waitState(20_000) { it != kind.drawState }) null
            else tr(
                "robot still recording after 20 s (state ${state.value.telemetry.robotState})",
                "robot toujours en enregistrement après 20 s (état ${state.value.telemetry.robotState})",
            )
    }

    override suspend fun saveRecording(): String? {
        if (!state.value.ready || closing) return tr("robot disconnected", "robot déconnecté")
        send(commands.saveMapTask(), "MAP_SYNC_SAVE")
        event("map_sync_save_sent", tr("Explicit save of the mapping requested", "Sauvegarde explicite de la cartographie demandée"))
        delay(2000)
        return null
    }

    override fun cancelRecording() {
        if (!state.value.ready || closing) return
        runCatching { send(commands.cancelMapRecording(), "MAP_SYNC_RECORD_CANCEL") }
        event("map_sync_record_cancel", tr("Recording abandoned in the robot", "Enregistrement abandonné dans le robot"))
    }

    override suspend fun deleteElement(kind: SyncKind, hash: Long): String? {
        if (!state.value.ready || closing) return tr("robot disconnected", "robot déconnecté")
        send(commands.deleteMapElement(kind.type, hash), "MAP_SYNC_DELETE type=${kind.type}")
        event("map_sync_delete", tr("Deletion of a map element requested", "Suppression d'un élément de carte demandée"), mapOf("type" to kind.type, "hash" to hash))
        delay(2000)
        return null
    }

    override suspend fun readMap(): RobotMap? {
        delay(1500)
        host.mapReader.refusal()?.let { event("map_sync_read_refused", it); return null }
        host.fetchMap()
        val deadline = SystemClock.elapsedRealtime() + RobotMapReader.MAX_READ_MS + 15_000
        delay(300)
        while (state.value.mapLoading && SystemClock.elapsedRealtime() < deadline) delay(300)
        val map = state.value.mammotionMap
        return map.takeIf { !state.value.mapLoading && it.complete && !it.source.contains("DÉMONSTRATION", true) }
    }

    override fun corrections(): List<MapCorrection> = state.value.mapCorrections

    override fun saveCorrections(corrections: List<MapCorrection>): Boolean = host.saveMapCorrections(corrections)

    override fun stopMotion(reason: String) {
        if (state.value.navTest.running || host.navigation.navJob != null) host.stopNavTest(reason, userInitiated = true)
        else if (state.value.ready && !closing) { host.purgeQueuedCommands(); send(commands.stop(), "MAP_SYNC_STOP") }
    }

    override fun log(kind: String, text: String, fields: Map<String, Any?>) = event(kind, text, fields)

    override fun syncRunning(active: Boolean) = host.update { it.copy(mapSyncRunning = active) }

    override fun recordedInPlaceOf(kind: SyncKind, hash: Long, previous: Long, outline: List<Point>) {
        if (kind != SyncKind.ZONE || !AreaNames.transfer(hash, listOf(previous), outline)) return
        event("area_name_transferred", tr("Area name kept for the re-synced area", "Nom de zone gardé pour la zone resynchronisée"),
            mapOf("hash" to hash, "replaced" to previous))
    }

    companion object {
        /** Last reply of the robot to a map writing command (logged, shown by the sync page). */
        fun reply(host: RobotBle, nav: MctrlNavProto.MctlNav) {
            if (!host.mapSync.state.value.running) return
            if (nav.hasToappGetCommondataAck() && !host.mapReader.reading) {
                val ack = nav.toappGetCommondataAck
                if (ack.action in setOf(0, 1, 6, 7)) host.event("map_sync_reply", tr("Robot reply to a map command", "Réponse du robot à une commande de carte"),
                    mapOf("action" to ack.action, "type" to ack.type, "result" to ack.result, "hash" to ack.hash, "robotState" to host.state.value.telemetry.robotState))
            }
            if (nav.hasToappBstate()) host.event("map_sync_border_state", tr("Recording state reported by the robot", "État d'enregistrement signalé par le robot"),
                mapOf("bdstate" to nav.toappBstate.bdstate, "robotState" to host.state.value.telemetry.robotState))
        }
    }
}

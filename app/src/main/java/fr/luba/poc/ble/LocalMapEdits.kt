package fr.luba.poc.ble

import android.os.SystemClock
import fr.luba.poc.Clock
import fr.luba.poc.difficulty.PresumedObstacles
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.*
import fr.luba.poc.obstacles.*

/**
 * Local map data edited by the user: corrections of the Mammotion map, recording of a zone, a passage or a no-go zone
 * by driving the robot, obstacles saved on the phone. Nothing here commands a movement: the recordings only change
 * the report period.
 *
 * Moved out of [RobotBle], which keeps the stores and one delegator per entry point: the forwarders below list what
 * these edits read from the host.
 */
internal class LocalMapEdits(private val host: RobotBle) {
    // Host members used here (forwarders keep the moved code unchanged).
    private fun update(block: (RobotUi) -> RobotUi) = host.update(block)
    private fun event(kind: String, text: String, fields: Map<String, Any?> = emptyMap()) = host.event(kind, text, fields)
    private fun status(text: String) = host.status(text)
    private fun send(payload: ByteArray, label: String) = host.send(payload, label)
    private fun reportsCommand(keep: Boolean, periodMs: Int) = host.reportsCommand(keep, periodMs)
    private fun reportPeriodMs() = host.reportPeriodMs()
    private val closing get() = host.closing
    private val correctionStore get() = host.correctionStore
    private val difficulties get() = host.difficulties
    private val obstacleStore get() = host.obstacleStore
    private val positionPrevious get() = host.positionPrevious
    private val state get() = host.state

    /**
     * Saves the complete list of local map corrections (addition, modification, deactivation, deletion) and
     * republishes the corrected map. Refused during a local route: the route's map does not change.
     */
    fun saveMapCorrections(corrections: List<MapCorrection>): Boolean {
        if (state.value.robotRoute.running) { status(tr("Corrections: stop the current route first", "Corrections : arrêter d'abord le trajet en cours")); return false }
        val before = state.value.mapCorrections
        return try {
            correctionStore.save(corrections)
            update { it.withMammotionMap(it.mammotionMap, corrections) }
            event("map_corrections_saved", tr("Local map corrections saved", "Corrections locales de la carte enregistrées"), mapOf("count" to corrections.size,
                "active" to corrections.count { it.enabled }, "previous" to before.size))
            true
        } catch (e: Exception) {
            status(tr("Corrections: could not be saved", "Corrections : enregistrement impossible"))
            event("map_corrections_error", e.message ?: e.javaClass.simpleName)
            false
        }
    }

    /** The next recorded point follows a pause: straight join. */
    private var drivenJoin = false

    /** Position of a new report added to the trace being recorded (called by RobotBle.recordTrails). */
    internal fun addDrivenPoint(x: Double, y: Double, rtkFix: Boolean) {
        // Applied to the trace current at update time: a pause or an erase requested meanwhile is kept.
        val at = Clock.now()
        val join = drivenJoin
        var added = false
        update { current -> current.driven?.let { trace ->
            val next = DrivenRecording.add(trace, x, y, rtkFix, at, joinAfterPause = join)
            added = next.points.size > trace.points.size
            current.copy(driven = next)
        } ?: current }
        if (added) drivenJoin = false
    }

    /**
     * Starts recording a zone, a passage or a no-go zone by driving the robot (RTK FIX positions of its centre, 200 ms
     * reports). Nothing is sent to the robot apart from the report period: the result is a local correction.
     */
    fun startDrivenRecording(kind: DrivenKind): Boolean {
        val ui = state.value
        val refusal = when {
            !ui.ready -> tr("Robot not connected", "Robot non connecté")
            !ui.mammotionMap.complete || ui.mammotionMap.source.contains("DÉMONSTRATION", true) -> tr("Read the robot map first", "Lisez d'abord la carte du robot")
            ui.robotRoute.running -> tr("Stop the current route first", "Arrêtez d'abord le trajet en cours")
            ui.driven != null -> tr("A recording is already in progress", "Un enregistrement est déjà en cours")
            else -> null
        }
        if (refusal != null) { status(tr("Recording refused: $refusal", "Enregistrement refusé : $refusal")); return false }
        drivenJoin = false
        update { it.copy(driven = DrivenTrace(kind, Clock.now())) }
        event("driven_record_start", tr("Recording by driving", "Enregistrement par pilotage"), mapOf("kind" to kind.name))
        if (state.value.ready && !closing) send(reportsCommand(false, periodMs = 200), "DRIVEN_REPORTS")
        return true
    }

    /** Pause (the robot is moved without recording) or resumption; the next point is joined in a straight line. */
    fun pauseDrivenRecording(paused: Boolean) {
        val trace = state.value.driven ?: return
        if (trace.paused == paused) return
        if (!paused) drivenJoin = trace.points.isNotEmpty()
        update { current -> current.driven?.let { current.copy(driven = it.copy(paused = paused)) } ?: current }
        event("driven_record_pause", if (paused) tr("Recording paused", "Enregistrement en pause") else tr("Recording resumed", "Enregistrement repris"),
            mapOf("points" to trace.points.size))
        if (state.value.ready && !closing) send(reportsCommand(false, periodMs = reportPeriodMs()), "DRIVEN_REPORTS")
    }

    /** Removes the last meter of the trace. */
    fun eraseDrivenRecording(meters: Double) {
        update { current -> current.driven?.let { current.copy(driven = DrivenRecording.eraseBack(it, meters)) } ?: current }
    }

    /** Result of the current recording on the map shown (corrected), without ending it. */
    fun drivenOutcome(): DrivenOutcome? = state.value.driven?.let { DrivenRecording.finish(it, state.value.robotMap) }

    /** Ends the recording without saving anything. */
    fun cancelDrivenRecording(reason: String) {
        val trace = state.value.driven ?: return
        update { it.copy(driven = null) }
        drivenJoin = false
        event("driven_record_cancel", reason, mapOf("kind" to trace.kind.name, "points" to trace.points.size))
        if (state.value.ready && !closing) send(reportsCommand(false, periodMs = reportPeriodMs()), "DRIVEN_REPORTS")
    }

    /** Saves the recorded shape as a local correction and ends the recording. */
    fun saveDrivenRecording(correction: MapCorrection): Boolean {
        val trace = state.value.driven ?: return false
        if (!saveMapCorrections(state.value.mapCorrections + correction)) return false
        update { it.copy(driven = null) }
        drivenJoin = false
        event("driven_record_saved", correction.label, mapOf("kind" to trace.kind.name, "points" to trace.points.size,
            "lengthM" to trace.lengthM, "correction" to correction.javaClass.simpleName))
        if (state.value.ready && !closing) send(reportsCommand(false, periodMs = reportPeriodMs()), "DRIVEN_REPORTS")
        return true
    }

    /** Local saving of an obstacle: private app file, no Mammotion no-go zone created. */
    fun saveObstacle(obstacle: LocalObstacle) {
        val kept = (state.value.obstacles.filter { it.id != obstacle.id } + obstacle).sortedBy { it.id }
        obstacleStore.save(kept)
        update { it.copy(obstacles = kept) }
        difficulties.publishDifficulties(state.value.difficulties.events, persist = false)
        event("obstacle_saved", tr("Local obstacle saved", "Obstacle local enregistré"), mapOf("id" to obstacle.id,
            "kind" to obstacle.kind.name, "x" to obstacle.x, "y" to obstacle.y,
            "radiusM" to obstacle.radiusM, "marginM" to obstacle.marginM, "incidents" to obstacle.incidents.size))
    }

    /**
     * Deletes a saved obstacle and dismisses the bumper contacts it hid ([fr.luba.poc.difficulty.PresumedObstacles.hiddenContacts]):
     * otherwise the same obstacle came back at once as a presumed obstacle, still avoided and impossible to delete.
     */
    fun deleteObstacle(id: String) {
        val removed = state.value.obstacles.firstOrNull { it.id == id }
        val kept = state.value.obstacles.filter { it.id != id }
        val events = state.value.difficulties.events
        val hidden = removed?.let { PresumedObstacles.hiddenContacts(events, it, kept, Clock.now()) }.orEmpty()
            .map { it.id }.toSet()
        obstacleStore.save(kept)
        update { it.copy(obstacles = kept) }
        if (hidden.isEmpty()) difficulties.publishDifficulties(events, persist = false)
        else difficulties.publishDifficulties(events.map { if (it.id in hidden) it.copy(dismissed = true) else it }, persist = true)
        event("obstacle_deleted", tr("Local obstacle deleted", "Obstacle local supprimé"), mapOf("id" to id, "contactsDismissed" to hidden.size))
    }

    /** Presumed obstacle dismissed (object removed, false contacts): all its contacts are dismissed at once. */
    fun dismissPresumedObstacle(id: String) {
        val events = state.value.difficulties.events
        val contacts = PresumedObstacles.contactsOf(events, id, Clock.now()).map { it.id }.toSet()
        if (contacts.isEmpty()) return
        difficulties.publishDifficulties(events.map { if (it.id in contacts) it.copy(dismissed = true) else it }, persist = true)
        event("presumed_obstacle_dismissed", tr("Presumed obstacle dismissed", "Obstacle présumé écarté"), mapOf("id" to id, "contacts" to contacts.size))
    }

    fun addObstacleIncident(id: String, incident: ObstacleIncident) {
        val target = state.value.obstacles.firstOrNull { it.id == id } ?: return
        saveObstacle(target.withIncident(incident))
        event("obstacle_incident", tr("Incident linked to an obstacle", "Incident associé à un obstacle"), mapOf("id" to id,
            "kind" to incident.kind, "note" to incident.note))
    }

    fun dismissTeachProposal() { update { it.copy(teach = it.teach.copy(proposal = null)) } }

    /**
     * Obstacle pointed at without contact (Service → Obstacle tests → Learn): proposal from the robot's fresh pose,
     * touching the bumper by default; type, size and distance are adjusted before saving. No robot command.
     */
    fun proposeObstacleAhead() {
        val t = state.value.telemetry
        val fresh = positionPrevious != 0L && SystemClock.elapsedRealtime() - positionPrevious in 0..2000
        val x = t.x; val y = t.y; val heading = t.heading
        if (!fresh || x == null || y == null || heading == null || !x.isFinite() || !y.isFinite() || !heading.isFinite()) {
            update {
                it.copy(
                    teach = it.teach.copy(
                        status = tr("Fresh position and heading required to place an obstacle", "Position et cap frais requis pour placer un obstacle"),
                    ),
                )
            }
            return
        }
        val proposal = TeachSafety.pointedProposal(TeachContact(x, y, heading, Clock.now()), ObstacleKind.OTHER.defaultRadiusM)
        update {
            it.copy(
                teach = it.teach.copy(
                    proposal = proposal,
                    status = tr("Obstacle placed in front of the robot: adjust it, then save", "Obstacle placé devant le robot : ajustez-le puis enregistrez"),
                ),
            )
        }
        event(
            "obstacle_pointed",
            tr("Obstacle pointed at without contact", "Obstacle désigné sans contact"),
            mapOf("x" to proposal.estimated.x, "y" to proposal.estimated.y, "heading" to heading),
        )
    }
}

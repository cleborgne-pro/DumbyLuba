package fr.luba.poc.gateway

import fr.luba.poc.Clock
import fr.luba.poc.autonomy.GatewayDetachment
import fr.luba.poc.autonomy.LegContact
import fr.luba.poc.autonomy.LegEnv
import fr.luba.poc.autonomy.LegHooks
import fr.luba.poc.autonomy.LegHost
import fr.luba.poc.autonomy.OrphanDock
import fr.luba.poc.autonomy.RobotObserver
import fr.luba.poc.autonomy.RobotView
import fr.luba.poc.ble.MotionSetpoints
import fr.luba.poc.ble.RobotLink
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.PhoneGravity
import fr.luba.poc.map.Point
import fr.luba.poc.obstacles.RobotProfile
import fr.luba.poc.protocol.Commands
import fr.luba.poc.protocol.CutHeightRange
import fr.luba.poc.protocol.ModelSupport
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.withLock
import kotlinx.coroutines.delay as suspendDelay

/**
 * Autonomous tracking bridge of [GatewayRobot]: observes telemetry for [fr.luba.poc.autonomy.GatewayAutonomy], tracks
 * gateway detachment over RSSI, submits coalesced setpoints, writes confirmed payloads, stops immediately on incidents,
 * and handles orphan docking when a return finishes without a pilot.
 */
internal class GatewayRobotAutonomy(private val host: GatewayRobot) {
    private val lock get() = host.lock
    private var batchCounter = 0
    @Volatile private var ownWritten: ((String, Long) -> Unit)? = null
    /** GATT code of the first tracking write refused by the robot, or null. */
    @Volatile private var ownWriteFailedCode: Int? = null
    @Volatile var observer: RobotObserver = newObserver()
        private set
    /** Gateway fallen off the robot, from its own Bluetooth signal to the robot (read during route trackings). Under lock. */
    private val detachment = GatewayDetachment()
    /** Last own RSSI read requested (`monotonicMs`). */
    private var ownRssiAt = 0L

    private fun newObserver() = RobotObserver(host::monotonicMs, host.clock, ::urgentStop)

    fun onOtherRobotChosen() { detachment.reset() }

    fun resetObserverForOpen(telemetryFailed: (String) -> Unit): GatewaySafety {
        ownWriteFailedCode = null
        val fresh = newObserver()
        observer = fresh
        return GatewaySafety().also {
            it.onMessage = fresh::accept
            it.onFailure = telemetryFailed
        }
    }

    fun onLinkLost() {
        if (observer.active) {
            detachment.linkLost(freshPosition())?.let { host.report(tr("Gateway lost: ${it.text}", "Passerelle perdue : ${it.text}")) }
        }
    }

    fun onOwnWriteCompleted(label: String, code: Int, last: Boolean) {
        if (code != RobotLink.GATT_SUCCESS) {
            if (ownWriteFailedCode == null) ownWriteFailedCode = code
        } else if (last) {
            ownWritten?.invoke(label, host.monotonicMs())
        }
    }

    fun maybeQueueOwnRssi(mono: Long) {
        if (host.ready && host.link != null && observer.active && mono - ownRssiAt >= GatewayDetachment.READ_PERIOD_MS &&
            (listOfNotNull(host.inFlight) + host.queue).none { it is GatewayRobot.Op.Rssi && it.owner == null }) {
            ownRssiAt = mono
            host.queue.addLast(GatewayRobot.Op.Rssi(null))
            host.pump()
        }
    }

    /** Safety stop at the end of autonomous tracking (or on its interruption). */
    private fun ownEmergencyStop(): String = try {
        val gen = lock.withLock { if (!host.ready) return "robot non connecté : aucun arrêt à écrire"; host.generation }
        host.emergencyWrite(gen)
    } finally { observer.active = false }

    /** Writes [payloads] at the end of the queue and waits for their GATT confirmation; failure reason, or null. */
    private fun writeConfirmed(payloads: List<ByteArray>): String? {
        val pending = lock.withLock {
            if (!host.ready || host.link == null) return "robot non connecté"
            if (host.safety.midMessage) return "message BluFi en cours d'écriture"
            val confirmations = mutableListOf<LinkedBlockingQueue<Int>>()
            val ops = payloads.flatMap { host.blufi.fragment(it, host.mtu) }.map { frame ->
                GatewayRobot.Op.Write(frame, null, LinkedBlockingQueue<Int>().also(confirmations::add))
            }
            host.queue.addAll(ops); host.pump()
            confirmations
        }
        for (done in pending) {
            val code = done.poll(host.ackTimeoutMs * 2, TimeUnit.MILLISECONDS)
            if (code != RobotLink.GATT_SUCCESS) return "écriture non confirmée (${code ?: "délai dépassé"})"
        }
        return null
    }

    /**
     * Docking without a pilot ([OrphanDock]): same sequence as the pilot's docking. Blades OFF and exit
     * from manual mode (the official return is ignored in state 20), zero speed, then the official Mammotion return; the
     * firmware then docks by itself. No motion setpoint is written by the gateway. The result is a wire text (French).
     */
    fun dockAlone(approach: Point): String {
        val mono = host::monotonicMs
        OrphanDock.refusal(observer.view, mono(), approach)?.let { return "accostage non demandé : $it" }
        // Navigation receiver of the kept robot's model (the official return is a navigation message).
        val commands = Commands.forRobot(lock.withLock { host.name })
        val height = (observer.view.telemetry.bladeHeightMm ?: 60).let(CutHeightRange.ANY::clamp)
        // Reports renewed: the position must stay fresh while leaving manual mode.
        writeConfirmed(listOf(commands.reports(true, periodMs = 200), commands.manualMow(0, 0, height)))?.let { return "accostage non demandé : lames OFF $it" }
        lock.withLock {
            val deadline = mono() + 4000
            while (observer.view.telemetry.robotState == 20) {
                val remaining = deadline - mono()
                if (remaining <= 0L) break
                try {
                    host.stateChanged.await(minOf(remaining, 200L), TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
        if (observer.view.telemetry.robotState == 20) return "accostage non demandé : mode manuel non quitté"
        OrphanDock.refusal(observer.view, mono(), approach)?.let { return "accostage non demandé : $it" }
        writeConfirmed(listOf(commands.stop(), commands.returnToDock()))?.let { return "accostage non confirmé : $it" }
        return "${OrphanDock.RESULT_PREFIX} (pilote absent), à %.0f cm du point d'approche".format(
            observer.view.telemetry.let { t -> Point(t.x ?: approach.x, t.y ?: approach.y).distance(approach) * 100 })
    }

    private fun currentBatch(): Int = (host.inFlight as? GatewayRobot.Op.Write)?.batch ?: 0

    /** Removes the tracking commands still pending, except the rest of the message being written. Under lock. */
    fun purgeOwnLocked() {
        val keep = currentBatch()
        host.queue.removeAll { it is GatewayRobot.Op.Write && it.owner == null && it.done == null && !(keep != 0 && it.batch == keep) }
    }

    /** Writes a tracking command: contiguous frames of one batch, the latest motion setpoint replaces the previous ones. */
    private fun submitOwn(payload: ByteArray, label: String) = lock.withLock {
        if (!host.ready || host.link == null) return@withLock
        val setpoint = MotionSetpoints.of(payload)
        setpoint?.let { observer.commanded(it.linear) }
        val keep = currentBatch()
        MotionSetpoints.coalesce(
            host.queue,
            setpoint,
            { (it as? GatewayRobot.Op.Write)?.setpoint },
            { (it as? GatewayRobot.Op.Write)?.batch == keep && keep != 0 },
        )
        val batch = ++batchCounter
        val frames = host.blufi.fragment(payload, host.mtu)
        frames.forEachIndexed { index, frame ->
            host.queue.addLast(GatewayRobot.Op.Write(frame, null, null, label, batch, index == frames.lastIndex, setpoint))
        }
        host.pump()
    }

    /**
     * Immediate stop requested by the robot observer (bumper contact, lift, error): called in the notification callback,
     * under lock. Contact to bypass: zero speed only; otherwise blades OFF if needed then zero speed.
     */
    private fun urgentStop(reason: String, contact: LegContact?) {
        lock.withLock {
            if (!host.ready || host.link == null) return
            purgeOwnLocked()
            val payloads = if (contact != null) listOf(Commands().stop()) else (host.safety.emergencyPayloads() ?: listOf(Commands().stop()))
            val keep = host.queue.count { it is GatewayRobot.Op.Write && it.batch != 0 && it.batch == currentBatch() }
            host.queue.addAll(keep, payloads.flatMap { host.blufi.fragment(it, host.mtu) }.map { GatewayRobot.Op.Write(it, null) })
            host.pump()
        }
        host.report(tr("Immediate stop of autonomous tracking: ${GatewayWireText.display(reason)}", "Arrêt immédiat du suivi autonome : $reason"))
    }

    /** Robot position less than 2 s old, or null. */
    private fun freshPosition(): Point? {
        val v = observer.view
        if (v.positionPrevious == 0L || host.monotonicMs() - v.positionPrevious !in 0..2000) return null
        val x = v.telemetry.x?.takeIf { it.isFinite() } ?: return null
        val y = v.telemetry.y?.takeIf { it.isFinite() } ?: return null
        return Point(x, y)
    }

    /** Own RSSI reading during a route tracking (under lock): a gateway fallen off the robot stops it at once. */
    fun ownRssi(rssi: Int, code: Int) {
        if (code != RobotLink.GATT_SUCCESS || !observer.active || detachment.verdict != null) return
        val verdict = detachment.reading(host.monotonicMs(), rssi, freshPosition()) ?: return
        // The robot would come back over the phone with its blades: stopped now, the route tracking ends on it at the next tick.
        urgentStop(verdict.text, null)
    }

    fun legHost(nativeDockAction: (Point) -> String): LegHost = LegHostImpl(nativeDockAction)

    private inner class LegHostImpl(private val nativeDockAction: (Point) -> String) : LegHost {
        override fun env(hooks: LegHooks): LegEnv {
            observer.clearFailure(); observer.active = true; ownWriteFailedCode = null
            lock.withLock { detachment.rearm() }
            return GatewayLegEnv(hooks)
        }
        override fun emergencyStop(): String = ownEmergencyStop()
        override fun nativeDock(approach: Point): String = nativeDockAction(approach)
        override fun refusal(): String? = lock.withLock {
            when {
                host.link == null || !host.ready -> "Robot non connecté en Bluetooth sur la passerelle"
                // Read-only mode (docs/features/supported-models.md): a known robot name that is not validated never
                // gets an autonomous leg. An unknown name is left to the pilot, which checks the robot it selected.
                host.name != null && !ModelSupport.motionValidated(host.name) -> "Modèle de robot en lecture seule : suivi autonome refusé"
                host.safety.midMessage -> "Message BluFi en cours d'écriture : réessayer"
                // Same preconditions as starting a route on the pilot: fresh robot state and position (≤ 2 s).
                observer.view.let { v -> v.devicePrevious == 0L || host.monotonicMs() - v.devicePrevious !in 0..2000 } ->
                    "État du robot absent ou périmé sur la passerelle"
                observer.view.let { v -> v.positionPrevious == 0L || host.monotonicMs() - v.positionPrevious !in 0..2000 } ->
                    "Position du robot absente ou périmée sur la passerelle"
                else -> null
            }
        }
        override fun robotProfile(): RobotProfile = RobotProfile.of(lock.withLock { host.name })
        override fun hostFailure(): String? = host.hostCheck()
        override fun cuttingFailure(): String? = host.cuttingCheck()
    }

    /** The robot as seen by autonomous tracking: observer telemetry, writes through the gateway GATT queue. */
    private inner class GatewayLegEnv(hooks: LegHooks) : LegEnv, LegHooks by hooks {
        override fun now() = host.monotonicMs()
        override fun wall() = host.clock()
        override fun view(): RobotView = observer.view
        override fun linkHealthy(): Boolean = linkProblem() == null
        override fun linkProblem(): String? {
            val problem = lock.withLock {
                val stalledMs = host.inFlight?.let { Clock.now() - host.inFlightSince }
                GatewayRobot.linkProblem(host.ready && host.link != null, ownWriteFailedCode, host.queue.size, stalledMs, host.ackTimeoutMs * 2)
            } ?: return null
            // Link lost because the gateway fell off: the reason says so (with where to find it).
            return detached() ?: problem
        }
        override fun hostFailure(): String? = detached() ?: observer.failure()

        private var announced = false
        /** Gateway fallen off the robot: stop reason, announced once to the pilot with the position (outside the robot lock). */
        private fun detached(): String? {
            val verdict = lock.withLock { detachment.verdict } ?: return null
            if (!announced) {
                announced = true
                runCatching { event(GatewayDetachment.EVENT, verdict.text, verdict.fields()) }
            }
            return verdict.text
        }
        override fun contact(): LegContact? = observer.contact()
        override fun armBypass(armed: Boolean) { observer.bypassArmed = armed }
        override fun send(payload: ByteArray, label: String) = submitOwn(payload, label)
        override fun purge() = lock.withLock { purgeOwnLocked() }
        override fun onWritten(listener: ((label: String, at: Long) -> Unit)?) { ownWritten = listener }
        override suspend fun delay(ms: Long) = suspendDelay(ms)
        override fun confirmedHeading(heading: Double?) { observer.confirmedHeading = heading }
        override fun tilt(): PhoneGravity? = host.tilt()
    }
}

package fr.luba.poc.gateway

import fr.luba.poc.Clock
import fr.luba.poc.autonomy.GatewayAutonomy
import fr.luba.poc.autonomy.PilotSink
import fr.luba.poc.ble.MotionSetpoints
import fr.luba.poc.ble.RobotLink
import fr.luba.poc.i18n.I18n
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.PhoneGravity
import fr.luba.poc.map.Point
import fr.luba.poc.protocol.Blufi
import fr.luba.poc.protocol.Commands
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.Condition
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Event handed to the pilot: safety stop written by the gateway while it was away (log `gateway_emergency_stop`). */
const val EMERGENCY_STOP_EVENT = "emergency_stop"
/** Event (EVENT frame): the safety reducer failed on a robot notification; blades treated as turning. */
const val TELEMETRY_FAILURE_EVENT = "telemetry_failure"

/** Pilot-side reading of the gateway stop report. */
object GatewayStopReport {
    /**
     * True if every stop frame was confirmed by GATT ("STOP écrit par la passerelle …" on the wire). Also accepts the
     * English event prefix and the English display ([GatewayWireText.display]) of the report.
     */
    fun confirmed(text: String) = text.removePrefix("Passerelle : ").removePrefix("Gateway: ")
        .let { it.startsWith(STOP_WRITTEN) || it.startsWith(STOP_WRITTEN_EN) }
    /** Wire text (French, compared by the pilot): unchanged. */
    const val STOP_WRITTEN = "STOP écrit par la passerelle"
    private const val STOP_WRITTEN_EN = "STOP written by the gateway"
}

/** Pilot phone plugged into the gateway robot link. Non-blocking callbacks. */
interface GatewayPilot : PilotSink {
    /** Autonomous tracking frame (progress, surveys, outcome) to pass to the pilot. */
    override fun frame(type: Int, payload: ByteArray) {}
    fun discovering()
    fun ready(mtu: Int)
    fun lost(code: Int, reason: String)
    fun failure(reason: String)
    /** [gattMs]: GATT write duration on the gateway side (Bluetooth leg only), 0 if unknown. */
    fun written(code: Int, gattMs: Int = 0)
    fun rssi(rssi: Int, code: Int)
    fun notification(bytes: ByteArray)
    fun event(kind: String, text: String)
}

 data class GatewayRobotState(val address: String? = null, val name: String? = null, val connecting: Boolean = false,
    val ready: Boolean = false, val mtu: Int = 23, val pilot: Boolean = false,
    /** Robot kept but no automatic attempt: gateway unused for [GatewayRobot.IDLE_RETRY_MS], a pilot is awaited. */
    val retryPaused: Boolean = false) {
    val label: String get() = when {
        address == null -> tr("No robot yet: choose it from the pilot phone (Service → Bluetooth connection)",
            "Pas encore de robot : le choisir depuis le téléphone de pilotage (Service → Connexion Bluetooth)")
        ready && pilot -> tr("${name ?: address} connected over Bluetooth · controlled from the other phone",
            "${name ?: address} connecté en Bluetooth · piloté depuis l'autre téléphone")
        ready -> tr("${name ?: address} connected over Bluetooth · waiting for the pilot phone",
            "${name ?: address} connecté en Bluetooth · en attente du téléphone de pilotage")
        connecting -> tr("Bluetooth connection to ${name ?: address}…", "Connexion Bluetooth à ${name ?: address}…")
        retryPaused -> tr("${name ?: address} not connected: gateway unused for 10 min, waiting for the pilot phone (the robot stays free for the device using it)",
            "${name ?: address} non connecté : passerelle inutilisée depuis 10 min, en attente du téléphone de pilotage (le robot reste libre pour l'appareil qui s'en sert)")
        else -> tr("${name ?: address} off or out of range: automatic retry", "${name ?: address} éteint ou hors de portée : nouvel essai automatique")
    }
}

/**
 * Robot Bluetooth link held by the gateway, independent of the control sessions.
 *
 * - Connection requested on the gateway (or by the pilot) then maintained, periodic sync when no pilot is plugged in.
 *   Automatic reconnection to the kept robot while the gateway is in use (pilot plugged in, autonomous tracking) and for
 *   [IDLE_RETRY_MS] after; beyond, the next pilot reconnects it. A LUBA accepts a single Bluetooth central: on
 *   2026-10-25 the robot was restarted under the ESP32 gateway in use, and this idle Redmi gateway, still retrying
 *   every 10 s, took it back first; neither the ESP32 nor the Fold over direct Bluetooth could see it any more.
 * - The gateway alone numbers the BluFi frames (sequence byte rewritten): its own frames (keepalive, safety stop) and
 *   those of successive pilots form a single sequence.
 * - One GATT operation at a time; the answer goes back to its sender.
 * - A pilot that arrives only receives notifications from the start of a message.
 *
 * Reasons and outcomes sent to the pilot (refusals, losses, stop reports, docking results) are wire texts and stay in
 * French; the pilot translates them at display ([GatewayWireText]). Texts for this phone's own screen use [tr].
 */
class GatewayRobot(
    private val links: GatewayLinkFactory,
    internal val report: (String) -> Unit,
    private val keepaliveMs: Long = 5000,
    internal val ackTimeoutMs: Long = 1500,
    private val retryMs: Long = 10_000,
    private val connectTimeoutMs: Long = 20_000,
    private val onState: (GatewayRobotState) -> Unit = {},
    /** Robot kept (address, name): to remember so as to reconnect after a restart, even when requested by the pilot. */
    private val onRemember: (address: String, name: String?) -> Unit = { _, _ -> },
    internal val clock: () -> Long = System::currentTimeMillis,
    /** Failure of the phone mounted on the robot that forces an autonomous tracking stop (critical overheating…). */
    internal val hostCheck: () -> String? = { null },
    /** Reason to forbid the blades (battery of the phone mounted on the robot too low); blades-OFF moves allowed. */
    internal val cuttingCheck: () -> String? = { null },
    /** Acceleration of the phone mounted on the robot (fresh reading), attached to signal surveys for slope and terrain. */
    internal val tilt: () -> PhoneGravity? = { null },
    private val orphanLimitMs: Long = GatewayAutonomy.ORPHAN_LIMIT_MS,
    /** Automatic retries to the kept robot stop once the gateway has been unused (no pilot, no tracking) this long. */
    private val idleRetryMs: Long = IDLE_RETRY_MS,
) {
    /** Last safety stop written by the gateway, handed to the next pilot. */
    private class StopRecord(val at: Long, val outcome: String)
    internal sealed class Op(val owner: GatewayPilot?, val done: LinkedBlockingQueue<Int>?) {
        /** [label], [batch] and [last]: autonomous tracking writes (one message = several frames of the same batch). */
        class Write(val frame: ByteArray, owner: GatewayPilot?, done: LinkedBlockingQueue<Int>? = null,
            val label: String? = null, val batch: Int = 0, val last: Boolean = true,
            val setpoint: MotionSetpoints.Setpoint? = null) : Op(owner, done)
        class Rssi(owner: GatewayPilot?) : Op(owner, null)
    }

    internal val lock = ReentrantLock()
    internal val stateChanged: Condition = lock.newCondition()
    private val timer: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "gateway-robot").apply { isDaemon = true } }
    private var address: String? = null
    internal var name: String? = null
    internal var link: RobotLink? = null
    internal var generation = 0
    internal var ready = false
    internal var mtu = 23
    private var connectingSince = 0L
    /** Last moment the gateway was in use (start, pilot plugged in or unplugged, tracking running), [System.currentTimeMillis]. */
    private var usedAt = Clock.now()
    private var retryPaused = false
    internal var blufi = Blufi()
    internal var safety = GatewaySafety()
    private val commands = Commands()
    internal val queue = ArrayDeque<Op>()
    internal var inFlight: Op? = null
    internal var inFlightSince = 0L
    private var sent: ByteArray? = null
    private var pilot: GatewayPilot? = null
    private var pilotSynced = false
    private var lastStop: StopRecord? = null
    @Volatile private var closed = false
    internal fun monotonicMs() = System.nanoTime() / 1_000_000
    private val autonomyBridge = GatewayRobotAutonomy(this)

    /** Telemetry failures of the safety reducer since the gateway started, every robot link included (health frame). */
    @Volatile var telemetryFailures = 0
        private set

    /** Reducer or listener failure ([GatewaySafety.onFailure], under lock): counted, reported once per link. */
    private fun telemetryFailed(wire: String) {
        telemetryFailures++
        if (safety.telemetryFailures > 1) return
        report(tr("Safety reducer: ${GatewayWireText.display(wire)}", "Réducteur de sécurité : $wire"))
        pilot?.event(TELEMETRY_FAILURE_EVENT, wire)
    }

    /** Autonomous tracking: route prepared by the pilot, run here, without depending on Wi-Fi during tracking. */
    val autonomy = GatewayAutonomy(autonomyBridge.legHost(::dockAlone), report, orphanLimitMs = orphanLimitMs, elapsed = ::monotonicMs)

    /** Kept with this signature for reflective coverage in [GatewayNavReceiverTest]. */
    private fun dockAlone(approach: Point): String = autonomyBridge.dockAlone(approach)

    init {
        timer.scheduleWithFixedDelay({ runCatching { tick() } }, 250, 250, TimeUnit.MILLISECONDS)
    }

    val state: GatewayRobotState get() = lock.withLock { snapshot() }
    private fun snapshot() = GatewayRobotState(address, name, link != null && !ready, ready, mtu, pilot != null, retryPaused && link == null && address != null)
    private fun publish() { val s = snapshot(); onState(s) }

    /** Keeps [address] and connects to it; the link is then maintained. */
    fun connect(address: String, name: String? = null) {
        lock.withLock {
            if (this.address != null && this.address != address) { closeLink("autre robot choisi"); this.name = null; autonomyBridge.onOtherRobotChosen() }
            val changed = this.address != address || (name != null && name != this.name)
            this.address = address; if (name != null) this.name = name
            if (changed) runCatching { onRemember(address, this.name) }
            usedAt = Clock.now(); retryPaused = false
            if (link == null) open()
            publish()
        }
    }

    /** Releases the robot (other phones, Mammotion app): no more automatic reconnection. Refusal (wire text) or null. */
    fun release(): String? = lock.withLock {
        if (pilot != null) return "Un téléphone de pilotage est branché : l'arrêter d'abord"
        closeLink("robot libéré"); address = null; name = null; publish(); null
    }

    /**
     * Connected robot (to answer a search while it no longer advertises). A connection only attempted (robot off or
     * out of range) does not count: the Bluetooth search then tells whether the robot is visible.
     */
    fun connected(): Triple<String, String, Int>? = lock.withLock {
        val a = address ?: return null
        if (link == null || !ready) null else Triple(name ?: "Luba", a, 0)
    }

    /**
     * Stops the gateway (button, notification, role change). Pilot plugged in: the safety stop is written first (blades
     * OFF if needed, zero speed, confirmed frames), then the pilot is told the gateway is stopping, before Bluetooth is
     * closed. Returns the stop outcome (wire text), or null without a pilot.
     */
    fun shutdown(): String? {
        autonomy.shutdown()
        val current = lock.withLock { pilot }
        val outcome = current?.let { p ->
            val result = runCatching { detach(p, emergency = true) }.getOrElse { "arrêt non transmis (${it.javaClass.simpleName})" }
            p.lost(GatewayLink.LOST_STOPPED, "passerelle arrêtée sur le téléphone posé sur le robot ; ${result ?: "aucun arrêt nécessaire"}")
            result
        }
        closed = true
        lock.withLock { closeLink("passerelle arrêtée") }
        timer.shutdownNow()
        return outcome
    }

    /** Plugs in the pilot; null if accepted, otherwise the refusal (wire text). */
    fun attach(newPilot: GatewayPilot, requested: String, requestedName: String? = null): String? {
        val refused = attachLocked(newPilot, requested, requestedName)
        // Outside the lock: autonomous tracking immediately hands its state to the pilot.
        if (refused == null) autonomy.pilotAttached(newPilot)
        return refused
    }

    private fun attachLocked(newPilot: GatewayPilot, requested: String, requestedName: String?): String? = lock.withLock {
        if (pilot != null) return "Passerelle occupée par un autre pilote"
        if (address != null && address != requested && link != null) return "La passerelle tient déjà un autre robot ($name)"
        pilot = newPilot; pilotSynced = false
        usedAt = Clock.now(); retryPaused = false
        if (address != requested || link == null || (requestedName != null && requestedName != name)) connect(requested, requestedName)
        // Safety stop written while the pilot was away: tell it (it reported it as "not guaranteed").
        lastStop?.let { stop ->
            lastStop = null
            if (clock() - stop.at in 0..STOP_REPORT_MS) newPilot.event(EMERGENCY_STOP_EVENT, "${stop.outcome} (${time(stop.at)})")
        }
        if (ready) newPilot.ready(mtu) else if (link != null) newPilot.discovering()
        publish()
        null
    }

    /**
     * Unplugs the pilot. [emergency]: pilot lost, stop written by the gateway (blades OFF if needed, zero speed), each
     * frame confirmed. Returns the stop outcome, or null.
     */
    fun detach(old: GatewayPilot, emergency: Boolean): String? = detachWithResult(old, emergency).outcome

    fun detachWithResult(old: GatewayPilot, emergency: Boolean): Detached {
        // Pilot lost during autonomous tracking (Wi-Fi down): tracking goes on, no safety stop is written.
        // Intentional departure: tracking is interrupted (the robot is stopped by the tracking itself).
        val owned = lock.withLock { pilot === old }
        val continues = owned && autonomy.pilotDetached(intentional = !emergency)
        val outcome = release(old, emergency && !continues)
        if (emergency && !continues && outcome != null) lock.withLock { lastStop = StopRecord(clock(), outcome) }
        return Detached(outcome, continues)
    }

    /** Pilot unplugged: [outcome] of the safety stop (see [detach]) and whether autonomous tracking went on without it (no stop written). */
    class Detached(val outcome: String?, val missionContinued: Boolean)

    private fun release(old: GatewayPilot, emergency: Boolean): String? {
        val gen = lock.withLock {
            if (pilot !== old) return null
            pilot = null
            usedAt = Clock.now() // automatic retries for [idleRetryMs] from the pilot's departure
            queue.removeAll { it.owner === old }
            publish()
            if (!emergency) return null
            if (!ready) return "robot non connecté : aucun arrêt à écrire"
            generation
        }
        return emergencyWrite(gen)
    }

    /** Safety stop written by the gateway: blades OFF if they may spin, then zero speed, each frame confirmed. Wire text. */
    internal fun emergencyWrite(gen: Int): String {
        val pending = lock.withLock {
            // Let the current write finish: it sets the sequence and the blade state.
            val deadline = monotonicMs() + ackTimeoutMs
            while (inFlight != null && generation == gen) {
                val remaining = deadline - monotonicMs()
                if (remaining <= 0L) break
                try {
                    stateChanged.await(minOf(remaining, 25L), TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
            if (generation != gen || !ready) return "liaison robot perdue : arrêt non transmis"
            if (inFlight != null) { closeLink("écriture bloquée"); return "écriture GATT bloquée : liaison fermée, arrêt non garanti" }
            val payloads = safety.emergencyPayloads()
            if (payloads == null) {
                closeLink("message fragmenté interrompu")
                return "message fragmenté en cours : arrêt non injectable, liaison fermée (arrêt non garanti)"
            }
            // Tracking writes still pending (setpoint, keepalive blades ON…): removed, they would go after the stop.
            autonomyBridge.purgeOwnLocked()
            val confirmations = mutableListOf<LinkedBlockingQueue<Int>>()
            val ops = payloads.flatMap { blufi.fragment(it, mtu) }.map { frame ->
                Op.Write(frame, null, LinkedBlockingQueue<Int>().also(confirmations::add))
            }
            queue.addAll(0, ops)
            pump()
            confirmations
        }
        for (done in pending) {
            val code = done.poll(ackTimeoutMs * 2, TimeUnit.MILLISECONDS)
            if (code != RobotLink.GATT_SUCCESS) return "STOP non confirmé (${code ?: "délai dépassé"})"
        }
        return "${GatewayStopReport.STOP_WRITTEN} (${pending.size} trame(s)), liaison Bluetooth conservée"
    }

    fun write(from: GatewayPilot, frame: ByteArray) {
        // A pilot writing during autonomous tracking takes control back: tracking stops (robot stopped) first.
        if (autonomy.running) autonomy.abort(0, "Écriture du pilote pendant le suivi autonome")
        lock.withLock {
            if (pilot !== from || !ready) { from.written(-1); return@withLock }
            queue.addLast(Op.Write(frame, from)); pump()
        }
    }

    fun readRssi(from: GatewayPilot) = lock.withLock {
        if (pilot !== from || !ready) { from.rssi(0, -1); return@withLock }
        queue.addLast(Op.Rssi(from)); pump()
    }

    // --- Internal (under lock) ---

    private fun open() {
        val target = address ?: return
        val gen = ++generation
        ready = false; mtu = 23; blufi = Blufi(); queue.clear(); inFlight = null
        safety = autonomyBridge.resetObserverForOpen(::telemetryFailed)
        connectingSince = Clock.now()
        report(tr("Bluetooth connection to the robot ${name ?: target}…", "Connexion Bluetooth au robot ${name ?: target}…"))
        val opened = runCatching { links.open(target, Listener(gen)) }.getOrNull()
        if (gen != generation) { opened?.let { runCatching { it.close() } }; return }
        if (opened == null) {
            report(tr("Bluetooth unavailable on the gateway", "Bluetooth indisponible sur la passerelle"))
            pilot?.failure("Bluetooth indisponible sur la passerelle"); return
        }
        link = opened
    }

    private fun closeLink(reason: String) {
        val old = link ?: return
        generation++; link = null; ready = false
        failPending()
        runCatching { old.close() }
        report(tr("Robot link closed: ${GatewayWireText.display(reason)}", "Liaison robot fermée : $reason"))
        publish()
    }

    /** Pending operations that can no longer get an answer. */
    private fun failPending() {
        (listOfNotNull(inFlight) + queue).forEach { op ->
            op.done?.offer(-1)
            when (op) { is Op.Write -> op.owner?.written(-1); is Op.Rssi -> op.owner?.rssi(0, -1) }
        }
        queue.clear(); inFlight = null
        stateChanged.signalAll()
    }

    internal fun pump() {
        if (inFlight != null || !ready) return
        val l = link ?: return
        val op = queue.removeFirstOrNull() ?: return
        inFlight = op; inFlightSince = Clock.now()
        val accepted = when (op) {
            is Op.Write -> {
                val frame = blufi.forWrite(op.frame); sent = frame
                // Refused by the stack, the frame never left: its sequence number goes to the next frame. A gap makes
                // the robot drop every later frame of the link, the safety STOP included.
                runCatching { l.write(frame) }.getOrDefault(false).also { if (!it) blufi.withdraw() }
            }
            is Op.Rssi -> runCatching { l.readRssi() }.getOrDefault(false)
        }
        if (!accepted) { inFlight = null; stateChanged.signalAll(); complete(op, -1); pump() }
    }

    private fun complete(op: Op, code: Int, rssi: Int = 0) {
        op.done?.offer(code)
        when (op) {
            is Op.Write -> {
                op.owner?.written(code, (Clock.now() - inFlightSince).toInt().coerceAtLeast(0))
                if (op.label != null) autonomyBridge.onOwnWriteCompleted(op.label, code, op.last)
            }
            is Op.Rssi -> if (op.owner != null) op.owner.rssi(rssi, code) else autonomyBridge.ownRssi(rssi, code)
        }
    }

    private fun tick() {
        // Outside the robot lock: the autonomy takes its own lock and calls the robot under it.
        val tracking = autonomy.running
        lock.withLock { tickLocked(tracking) }
    }

    private fun tickLocked(tracking: Boolean) {
        if (closed) return
        val now = Clock.now()
        if (inFlight != null && now - inFlightSince > ackTimeoutMs * 2) { drop("opération GATT sans réponse", now); return }
        if (link != null && !ready && now - connectingSince > connectTimeoutMs) { drop("connexion sans réponse", now); return }
        if (pilot != null || tracking) { usedAt = now; retryPaused = false }
        val retryAllowed = now - usedAt < idleRetryMs
        if (link == null && address != null && !retryAllowed && !retryPaused) {
            retryPaused = true
            val idleMins = idleRetryMs / 60_000
            report(
                tr(
                    "Automatic reconnection paused: gateway unused for $idleMins min (robot left to the device using it; resumes when the pilot phone connects)",
                    "Reconnexion automatique suspendue : passerelle inutilisée depuis $idleMins min (robot laissé à l'appareil qui s'en sert ; " +
                        "reprise à la connexion du téléphone de pilotage)",
                ),
            )
            publish()
        }
        if (link == null && address != null && retryAllowed && now - connectingSince > retryMs) open()
        // Route tracking: own Bluetooth signal read every second, to notice a gateway fallen off the robot.
        autonomyBridge.maybeQueueOwnRssi(monotonicMs())
        if (ready && pilot == null && queue.isEmpty() && inFlight == null && now - lastKeepalive >= keepaliveMs) {
            lastKeepalive = now
            blufi.fragment(commands.sync(), mtu).forEach { queue.addLast(Op.Write(it, null)) }
            pump()
        }
    }
    private var lastKeepalive = 0L

    /**
     * Link closed by the gateway (timeout): new attempt after [retryMs], not at the next tick; the pilot is told as for a
     * Bluetooth loss (code 8, connection timeout).
     */
    private fun drop(reason: String, now: Long) {
        val p = pilot
        closeLink(reason)
        connectingSince = now
        p?.lost(GATT_TIMEOUT, reason)
    }

    private inner class Listener(private val gen: Int) : RobotLink.Listener {
        private inline fun live(block: () -> Unit) = lock.withLock { if (gen == generation) block() }
        override fun onDiscovering(link: RobotLink) = live { pilot?.discovering() }
        override fun onReady(link: RobotLink, mtu: Int) = live {
            ready = true; this@GatewayRobot.mtu = mtu; lastKeepalive = Clock.now()
            report(tr("Robot ${name ?: address} connected over Bluetooth (MTU $mtu)", "Robot ${name ?: address} connecté en Bluetooth (MTU $mtu)"))
            pilot?.ready(mtu)
            publish(); pump()
        }
        override fun onLost(link: RobotLink, code: Int, reason: String) = live {
            // Link lost during a route while the signal was already falling and the robot moving away: gateway fallen off.
            autonomyBridge.onLinkLost()
            report(tr("Robot Bluetooth link lost ($code): new attempt in ${retryMs / 1000} s", "Liaison Bluetooth robot perdue ($code) : nouvel essai dans ${retryMs / 1000} s"))
            val p = pilot
            closeLink(reason)
            connectingSince = Clock.now()
            p?.lost(code, reason)
        }
        override fun onFailure(link: RobotLink, reason: String) = live {
            report(tr("Bluetooth failure: $reason", "Échec Bluetooth : $reason"))
            val p = pilot
            closeLink(reason)
            connectingSince = Clock.now()
            p?.failure(reason)
        }
        override fun onWritten(link: RobotLink, code: Int) = live {
            val op = inFlight as? Op.Write ?: return@live
            inFlight = null
            stateChanged.signalAll()
            if (code == RobotLink.GATT_SUCCESS) sent?.let(safety::written)
            complete(op, code); pump()
        }
        override fun onRssi(link: RobotLink, rssi: Int, code: Int) = live {
            val op = inFlight as? Op.Rssi ?: return@live
            inFlight = null; stateChanged.signalAll(); complete(op, code, rssi); pump()
        }
        override fun onNotification(link: RobotLink, bytes: ByteArray) = live {
            val boundary = !safety.incomingAssembling
            safety.notified(bytes)
            stateChanged.signalAll()
            val p = pilot ?: return@live
            if (!pilotSynced && boundary) pilotSynced = true
            if (pilotSynced) p.notification(bytes)
        }
        override fun onEvent(link: RobotLink, kind: String, text: String, fields: Map<String, Any?>) = live { pilot?.event(kind, text) }
    }

    companion object {
        /**
         * Reason why the robot link cannot be used for autonomous tracking, or null if healthy: robot disconnected, write
         * refused ([failedCode]), queue of more than 4 frames ([queued]), write in flight for [inFlightMs] ≥ [stallMs].
         * On 2026-10-16, the single logged "BLE interrupted or queue saturated" did not say which of the four.
         * Autonomous tracking stop reason sent to the pilot, in the gateway phone's language (the pilot matches "BLE
         * interrupted" / "BLE interrompu"); French texts from older gateways are translated at display by [GatewayWireText].
         */
        fun linkProblem(connected: Boolean, failedCode: Int?, queued: Int, inFlightMs: Long?, stallMs: Long): String? = when {
            !connected -> tr("BLE interrupted: robot Bluetooth link closed", "BLE interrompu : liaison Bluetooth du robot fermée")
            failedCode != null -> tr("BLE interrupted: write refused by the robot (code $failedCode)", "BLE interrompu : écriture refusée par le robot (code $failedCode)")
            inFlightMs != null && inFlightMs >= stallMs ->
                tr("BLE interrupted: write unconfirmed by the robot for %.1f s", "BLE interrompu : écriture sans confirmation du robot depuis %.1f s")
                    .format(if (I18n.french) Locale.FRANCE else Locale.US, inFlightMs / 1000.0)
            queued > 4 -> tr("BLE interrupted: write queue saturated ($queued frames pending)", "BLE interrompu : file d'écriture saturée ($queued trames en attente)")
            else -> null
        }
        /** Automatic retries to the kept robot go on this long after the gateway was last in use (same rule on the ESP32). */
        const val IDLE_RETRY_MS = 10 * 60 * 1000L
        /** Bluetooth code of a connection timeout (GATT_CONN_TIMEOUT), sent to the pilot when the gateway gives up. */
        private const val GATT_TIMEOUT = 8
        /** Safety stop handed to a pilot returning within this delay; beyond it, the information is stale. */
        private const val STOP_REPORT_MS = 30 * 60 * 1000L
        private fun time(at: Long): String = SimpleDateFormat("HH:mm:ss", I18n.locale).format(Date(at))
    }
}

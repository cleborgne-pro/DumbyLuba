package fr.luba.poc.gateway

import fr.luba.poc.Clock
import fr.luba.poc.autonomy.LegFrames
import fr.luba.poc.ble.RobotLink
import fr.luba.poc.gateway.GatewayProtocol.Frame
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.PhoneGravity
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Blocking BLE search: calls [onResult] for each LUBA seen during [durationMs]. */
fun interface GatewayScanner { fun scan(durationMs: Long, onResult: (name: String, address: String, rssi: Int) -> Unit) }

/** Opens the local BLE link (GATT) to the robot. */
fun interface GatewayLinkFactory { fun open(address: String, listener: RobotLink.Listener): RobotLink? }

/**
 * One control session on the gateway side (phone mounted on the robot), on a dedicated thread, plugged into the shared
 * robot link [robot]. The pilot alone decides the commands; the gateway only decides to stop when the pilot goes silent
 * or drops the connection without an intentional close.
 *
 * Refusals and failures sent to the pilot (DENIED, FAILURE) are wire texts: they stay in French and the pilot
 * translates them at display ([GatewayWireText]). [report] texts are for this phone's screen and use [tr].
 */
class GatewaySession(
    private val socket: Socket,
    private val code: String,
    private val limiter: AttemptLimiter,
    private val robot: GatewayRobot,
    private val scanner: GatewayScanner,
    private val report: (String) -> Unit,
    private val scanMs: Long = 6000,
    private val silenceMs: Long = GatewayProtocol.SILENCE_MS,
    /** Reads the health state of the gateway phone (null: not reported). Called on the writer thread. */
    private val health: (() -> GatewayHealth?)? = null,
    private val healthMs: Long = GatewayProtocol.HEALTH_MS,
    /** Tilt of the gateway phone and its age in ms (null: no sensor); sent with the health every [tiltMs]. */
    private val tilt: (() -> Pair<PhoneGravity, Int>?)? = null,
    private val tiltMs: Long = GatewayProtocol.TILT_MS,
    /** Gives the pilot place once the code is proved; null: the place is not shared (direct use). */
    private val admission: GatewayAdmission? = null,
    /** Address of the connected host: one place in the handshakes and one attempt count per address. */
    val peer: String = socket.inetAddress?.hostAddress ?: "?",
) {
    private val outbox = LinkedBlockingQueue<Frame>()
    @Volatile private var finished = false
    @Volatile private var attached = false
    @Volatile private var legPilot = false
    @Volatile var authenticated = false
        private set

    /** Safety stop outcome, for the gateway screen and tests. */
    @Volatile var emergencyOutcome: String? = null
        private set

    private fun send(type: Int, payload: ByteArray = ByteArray(0)) { if (!finished) outbox.offer(Frame(type, payload)) }
    private val scanning = AtomicBoolean(false)

    /** Closes the session after sending the pending frames (gateway stopped: the pilot was already told). */
    fun close() { outbox.offer(Frame(CLOSE_AFTER_FLUSH)) }

    private val pilot = object : GatewayPilot {
        // A pilot that did not announce autonomous tracking (older version) receives none of its frames: it would take them for a fault.
        override fun frame(type: Int, payload: ByteArray) { if (legPilot) send(type, payload) }
        override fun discovering() = send(GatewayProtocol.DISCOVERING)
        override fun ready(mtu: Int) = send(GatewayProtocol.READY, GatewayProtocol.ints(mtu))
        override fun lost(code: Int, reason: String) = send(GatewayProtocol.LOST, GatewayProtocol.ints(code) + reason.toByteArray(Charsets.UTF_8))
        override fun failure(reason: String) = send(GatewayProtocol.FAILURE, reason.toByteArray(Charsets.UTF_8))
        override fun written(code: Int, gattMs: Int) = send(GatewayProtocol.WRITTEN, GatewayProtocol.ints(code, gattMs))
        override fun rssi(rssi: Int, code: Int) = send(GatewayProtocol.RSSI_RESULT, GatewayProtocol.ints(rssi, code))
        override fun notification(bytes: ByteArray) = send(GatewayProtocol.NOTIFY, bytes)
        override fun event(kind: String, text: String) {
            val bytes = "$kind\n$text".toByteArray(Charsets.UTF_8)
            send(GatewayProtocol.EVENT, bytes.copyOf(minOf(bytes.size, GatewayProtocol.MAX_PAYLOAD)))
        }
    }

    /** Runs the session until it ends; throws no exception. */
    fun run() {
        var intentional = false
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = silenceMs.toInt()
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            val nonce = ByteArray(GatewayProtocol.NONCE_BYTES).also { SecureRandom().nextBytes(it) }
            GatewayProtocol.write(output, GatewayProtocol.CHALLENGE, byteArrayOf(GatewayProtocol.VERSION.toByte()) + nonce)
            val hello = GatewayProtocol.read(input)
            val now = Clock.now()
            if (limiter.blocked(now, peer)) { refuse(output, "Trop d'essais : attendre une minute"); return }
            val proof = hello.payload.drop(1).toByteArray()
            if (hello.type != GatewayProtocol.HELLO || hello.payload.isEmpty() || hello.payload[0].toInt() != GatewayProtocol.VERSION) {
                refuse(output, "Version de passerelle différente : mettre à jour les deux téléphones"); return
            }
            if (!GatewayProtocol.verify(code, nonce, proof)) { limiter.failed(now, peer); refuse(output, "Code de passerelle incorrect"); return }
            // Another pilot proved its code first: refused as busy, this pilot retries.
            if (admission?.claim(this) == false) { refuse(output, GatewayAdmission.BUSY); return }
            authenticated = true
            GatewayProtocol.write(output, GatewayProtocol.WELCOME, GatewayProtocol.welcome())
            report(tr("Pilot connected: $peer", "Pilote connecté : $peer"))
            Thread({ writeLoop(output) }, "gateway-writer").apply { isDaemon = true }.start()
            while (true) {
                val frame = try { GatewayProtocol.read(input) } catch (_: SocketTimeoutException) {
                    report(tr("Pilot silent for ${silenceMs / 1000.0} s", "Pilote muet depuis ${silenceMs / 1000.0} s")); break
                }
                when (frame.type) {
                    GatewayProtocol.PING -> GatewayProtocol.pingTime(frame)?.let { PilotClock.sample(it) }
                    GatewayProtocol.SCAN -> scan()
                    GatewayProtocol.OPEN -> {
                        val (address, name) = GatewayProtocol.parseOpen(frame)
                        val refused = if (attached) "Liaison robot déjà ouverte" else robot.attach(pilot, address, name)
                        if (refused != null) send(GatewayProtocol.FAILURE, refused.toByteArray(Charsets.UTF_8)) else attached = true
                    }
                    GatewayProtocol.WRITE -> robot.write(pilot, frame.payload)
                    GatewayProtocol.RSSI -> robot.readRssi(pilot)
                    GatewayProtocol.CLOSE -> { intentional = true; break }
                    LegFrames.LEG_HELLO -> legPilot = true
                    else -> {
                        // Autonomous tracking: only once the robot link was opened by this pilot, which announced it.
                        if (attached && legPilot && robot.autonomy.onFrame(frame.type, frame.payload)) Unit
                        else { send(GatewayProtocol.FAILURE, "Trame inconnue ${frame.type}".toByteArray(Charsets.UTF_8)); break }
                    }
                }
            }
        } catch (error: Exception) {
            if (authenticated) report(tr("Pilot disconnected: ${error.message ?: error.javaClass.simpleName}",
                "Pilote déconnecté : ${error.message ?: error.javaClass.simpleName}"))
        } finally {
            if (authenticated) PilotClock.reset()
            finished = true
            if (attached) {
                val detached = robot.detachWithResult(pilot, emergency = !intentional)
                val outcome = detached.outcome
                // Autonomous tracking in progress and Wi-Fi lost: the robot carries on alone, no safety stop was written.
                val autonomous = !intentional && detached.missionContinued
                if (intentional) report(tr("Pilot left (intentional close); Bluetooth link kept", "Pilote parti (fermeture volontaire) ; liaison Bluetooth conservée"))
                else if (autonomous) {
                    emergencyOutcome = tr("autonomous tracking continued without pilot", "suivi autonome poursuivi sans pilote")
                    report(tr("Pilot lost during autonomous tracking: the robot carries on alone", "Pilote perdu pendant un suivi autonome : le robot continue seul"))
                }
                // null: pilot already unplugged by the gateway stop, which wrote the safety stop.
                else if (outcome == null) emergencyOutcome = tr("stop already handled when the gateway stopped", "arrêt déjà traité à l'arrêt de la passerelle")
                else { emergencyOutcome = outcome; report(tr("Safety stop: ${GatewayWireText.display(outcome)}", "Arrêt de sécurité : $outcome")) }
            }
            outbox.clear(); outbox.offer(Frame(-1))
            runCatching { socket.close() }
        }
    }

    private fun writeLoop(out: DataOutputStream) {
        var lastSent = Clock.now()
        var lastHealth = 0L
        var lastTilt = 0L
        var cached: GatewayHealth? = null
        fun sendHealth(base: GatewayHealth, now: Long) {
            val measured = tilt?.let { runCatching { it() }.getOrNull() }
            GatewayProtocol.write(out, GatewayProtocol.HEALTH, base.copy(gravity = measured?.first, gravityAgeMs = measured?.second ?: 0).encode())
            lastSent = now; lastTilt = now
        }
        try {
            while (true) {
                val frame = outbox.poll(GatewayProtocol.PING_MS, TimeUnit.MILLISECONDS)
                if (frame?.type == -1) return
                if (frame?.type == CLOSE_AFTER_FLUSH) { runCatching { socket.close() }; return }
                val now = Clock.now()
                if (health != null && now - lastHealth >= healthMs) {
                    val read = health
                    lastHealth = now
                    cached = runCatching { read() }.getOrNull()
                    cached?.let { sendHealth(it, now) }
                } else if (tilt != null && now - lastTilt >= tiltMs) cached?.let { sendHealth(it, now) }
                if (frame != null) { GatewayProtocol.write(out, frame.type, frame.payload); lastSent = now }
                else if (now - lastSent >= GatewayProtocol.PING_MS) { GatewayProtocol.write(out, GatewayProtocol.PING); lastSent = now }
            }
        } catch (_: Exception) { runCatching { socket.close() } }
    }

    private fun refuse(output: DataOutputStream, reason: String) {
        report(tr("Connection refused ($peer): ${GatewayWireText.display(reason)}", "Connexion refusée ($peer) : $reason"))
        runCatching { GatewayProtocol.write(output, GatewayProtocol.DENIED, reason.toByteArray(Charsets.UTF_8)) }
    }

    private fun scan() {
        // Robot already held by the gateway: it no longer advertises, report it directly.
        robot.connected()?.let { (name, address, rssi) ->
            send(GatewayProtocol.SCAN_RESULT, GatewayProtocol.scanResult(name, address, rssi)); send(GatewayProtocol.SCAN_END); return
        }
        // One search at a time: the one in progress will send the end of search.
        if (!scanning.compareAndSet(false, true)) return
        Thread({
            // Search impossible (Bluetooth off on the gateway…): reason sent to the pilot (wire text), not an empty list.
            val failure = try {
                scanner.scan(scanMs) { name, address, rssi -> send(GatewayProtocol.SCAN_RESULT, GatewayProtocol.scanResult(name, address, rssi)) }
                null
            } catch (error: Exception) { error.message ?: error.javaClass.simpleName }
            failure?.let { report(tr("Bluetooth search: ${GatewayWireText.display(it)}", "Recherche Bluetooth : $it")) }
            scanning.set(false)
            if (failure != null) send(GatewayProtocol.FAILURE, failure.toByteArray(Charsets.UTF_8)) else send(GatewayProtocol.SCAN_END)
        }, "gateway-scan").apply { isDaemon = true }.start()
    }

    private companion object {
        /** Internal marker of the send queue: close the socket once the previous frames are sent. */
        const val CLOSE_AFTER_FLUSH = -2
    }
}

/**
 * A single control session at a time, given only to a pilot that proved the code ([claim]): reserved at the connection,
 * the place let any host of the network keep the pilot, and its STOP, out by connecting again and again without the
 * code. Before the challenge ([admit]): the same phone coming back (Wi-Fi down for a moment, automatic reconnection)
 * while its previous session ends — silence of [GatewayProtocol.SILENCE_MS] then safety stop — waits for it to free the
 * place, at most [waitMs], receiving PINGs; another phone is refused while a pilot holds the place; at most
 * [MAX_PENDING] handshakes run at a time, one per address.
 */
class GatewayAdmission(private val report: (String) -> Unit, private val waitMs: Long = WAIT_MS) {
    @Volatile var current: GatewaySession? = null
        private set
    /** Handshakes under way (challenge sent, code not proved yet). Under [waitLock]. */
    private val pending = mutableSetOf<GatewaySession>()
    private val waitLock = ReentrantLock()
    private val slotFreed = waitLock.newCondition()

    /** Registers the handshake of [session] if the place may be given to it. Null: admitted; otherwise the busy session. */
    private fun enterLocked(session: GatewaySession): GatewaySession? {
        current?.let { return it }
        pending.firstOrNull { it.peer == session.peer }?.let { return it }
        if (pending.size >= MAX_PENDING) return pending.first()
        pending += session
        return null
    }

    private fun enter(session: GatewaySession): GatewaySession? = waitLock.withLock { enterLocked(session) }

    /** Waits up to [sliceMs] real time for [session] to claim the place, waking immediately on [release]. */
    private fun waitForSlot(session: GatewaySession, sliceMs: Long): GatewaySession? {
        val monoDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(sliceMs)
        return waitLock.withLock {
            var busy = enterLocked(session)
            while (busy != null) {
                val remainingNs = monoDeadline - System.nanoTime()
                if (remainingNs <= 0L) break
                val ms = (remainingNs / 1_000_000L).coerceAtLeast(1L)
                try {
                    slotFreed.await(ms, TimeUnit.MILLISECONDS)
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw interrupted
                }
                busy = enterLocked(session)
            }
            busy
        }
    }

    /**
     * True if [session] may run its handshake (then [claim] after the proof, [release] at the end); otherwise the
     * refusal was sent and the socket closed.
     */
    fun admit(session: GatewaySession, client: Socket): Boolean {
        var busy = enter(session) ?: return true
        if (busy === current && busy.peer == session.peer) {
            report(tr("Reconnection of ${session.peer}: waiting for its previous session to end", "Reconnexion de ${session.peer} : attente de la fin de sa session précédente"))
            val deadline = Clock.now() + waitMs
            try {
                val out = DataOutputStream(client.getOutputStream())
                while (Clock.now() < deadline) {
                    GatewayProtocol.write(out, GatewayProtocol.PING)
                    val sliceMs = (deadline - Clock.now()).coerceIn(1L, GatewayProtocol.PING_MS)
                    busy = waitForSlot(session, sliceMs) ?: return true
                }
            } catch (_: Exception) { runCatching { client.close() }; return false }
        }
        report(tr("Connection of ${session.peer} refused: a pilot is already connected or connecting (${busy.peer})",
            "Connexion de ${session.peer} refusée : un pilote est déjà connecté ou en cours de connexion (${busy.peer})"))
        runCatching {
            GatewayProtocol.write(DataOutputStream(client.getOutputStream()), GatewayProtocol.DENIED, BUSY.toByteArray(Charsets.UTF_8))
        }
        runCatching { client.close() }
        return false
    }

    /** Code proved by [session]: the place is its own unless another pilot proved its code first. */
    fun claim(session: GatewaySession): Boolean = waitLock.withLock {
        pending -= session
        if (current == null) current = session
        current === session
    }

    fun release(session: GatewaySession) {
        waitLock.withLock {
            pending -= session
            if (current === session) current = null
            slotFreed.signalAll()
        }
    }

    companion object {
        /** Handshakes at a time: enough for the pilot beside hosts that connect without the code. */
        const val MAX_PENDING = 4
        /** Wire text, unchanged: the pilot retries when a refusal contains "occupée" ([GatewayLink]). */
        const val BUSY = "Passerelle occupée par un autre pilote"
        /** Silence of the previous session, then its safety stop (two confirmed frames at most). */
        const val WAIT_MS = GatewayProtocol.SILENCE_MS + 6000
    }
}

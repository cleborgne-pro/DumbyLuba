package fr.luba.poc.gateway

import fr.luba.poc.Clock
import fr.luba.poc.proto.LubaMsgProto.LubaMsg
import fr.luba.poc.protocol.Blufi
import fr.luba.poc.protocol.Commands
import fr.luba.poc.protocol.CutHeightRange
import fr.luba.poc.protocol.TelemetryReducer

/**
 * Safety stop decided by the gateway when the pilot phone goes silent.
 *
 * The gateway reads back the BluFi frames actually written (sequence, fragmented message in progress,
 * commanded blades, height) and the received telemetry (blade bits, height). When the pilot is lost, it
 * sends by itself, continuing the BluFi sequence: blades OFF if they may be turning, then zero speed.
 * If a fragmented message is unfinished, no frame can be injected without being concatenated to that
 * message: the link is then closed (stop not guaranteed, reported).
 *
 * A notification the telemetry reducer or the autonomous tracking's listener fails on is counted
 * ([telemetryFailures], reported through [onFailure]): the robot state read here may then be stale, so the blades are
 * treated as possibly turning until the link is opened again (blades OFF in the safety stop).
 * [reduce] is replaced by the tests only.
 */
class GatewaySafety(
    private val luba2: Boolean = true,
    private val reduce: TelemetryReducer.(LubaMsg, Long) -> Unit = { message, now -> accept(message, now, now) },
) {
    private val outgoing = Blufi()
    private val incoming = Blufi()
    private val reducer = TelemetryReducer()
    private var lastSeq: Int? = null
    private var commandedBlades = false
    private var commandedHeightMm: Int? = null
    var corrupted = false
        private set

    /** Frame successfully written to FF01. */
    fun written(frame: ByteArray) {
        if (frame.size >= 4) lastSeq = frame[2].toInt() and 255
        val payload = try { outgoing.receive(frame) } catch (_: Exception) { corrupted = true; null } ?: return
        val message = runCatching { LubaMsg.parseFrom(payload) }.getOrNull() ?: return
        if (message.hasDriver() && message.driver.hasMowCtrlByHand()) {
            val hand = message.driver.mowCtrlByHand
            commandedBlades = hand.cutKnifeCtrl == 1
            if (hand.cutKnifeHeight in CutHeightRange.ANY) commandedHeightMm = hand.cutKnifeHeight
        }
        if (message.hasDriver() && message.driver.hasTodevKnifeHeightSet()) {
            message.driver.todevKnifeHeightSet.knifeHeight.takeIf { it in CutHeightRange.ANY }?.let { commandedHeightMm = it }
        }
        if (message.hasSys() && message.sys.hasTodevKnifeCtrl()) commandedBlades = message.sys.todevKnifeCtrl.knifeStatus == 1
    }

    /** Decoded robot message, handed to the gateway's autonomous tracking (telemetry, errors, lift). */
    @Volatile var onMessage: ((LubaMsg) -> Unit)? = null

    /** Called with a wire text (French) on each reducer or listener failure. */
    @Volatile var onFailure: ((String) -> Unit)? = null

    /** Notifications the reducer or the autonomous tracking's listener failed on, since this link was opened. */
    @Volatile var telemetryFailures = 0
        private set

    /** FF02 notification relayed to the pilot. */
    fun notified(frame: ByteArray, now: Long = Clock.now()) {
        val payload = runCatching { incoming.receive(frame) }.getOrNull() ?: return
        if (payload.firstOrNull() == '{'.code.toByte()) return
        val message = runCatching { LubaMsg.parseFrom(payload) }.getOrNull() ?: return
        runCatching { reducer.reduce(message, now) }.onFailure(::failed)
        onMessage?.let { listener -> runCatching { listener(message) }.onFailure(::failed) }
    }

    private fun failed(error: Throwable) {
        telemetryFailures++
        onFailure?.invoke("$TELEMETRY_FAILURE_TEXT (${error.javaClass.simpleName})")
    }

    /** Blades possibly turning: ON command not followed by OFF, non-zero robot state, or a telemetry failure. */
    val bladesMayTurn: Boolean get() = commandedBlades || telemetryFailures > 0 ||
        (luba2 && reducer.value.sensorStatus?.let { ((it shr 9) and 7) != 0 } == true)

    /** Unfinished fragmented message: an injected frame would be concatenated to it. */
    val midMessage: Boolean get() = outgoing.assembling

    /** Fragmented notification being received: a new pilot must wait for the end of the message. */
    val incomingAssembling: Boolean get() = incoming.assembling

    /** Stop messages (blades OFF if needed, zero speed), or null if a fragmented message is unfinished. */
    fun emergencyPayloads(now: Long = Clock.now()): List<ByteArray>? {
        if (midMessage || corrupted) return null
        val commands = Commands()
        return buildList {
            if (bladesMayTurn) add(commands.manualBlades(false, commandedHeightMm ?: reducer.value.bladeHeightMm?.takeIf { it in CutHeightRange.ANY } ?: 60, now))
            add(commands.stop(now))
        }
    }

    /** Stop frames continuing the BluFi sequence, or null if injection is impossible. */
    fun emergencyFrames(mtu: Int, now: Long = Clock.now()): List<ByteArray>? {
        val payloads = emergencyPayloads(now) ?: return null
        val blufi = Blufi().apply { lastSeq?.let { continueAfter(it) } }
        return payloads.flatMap { blufi.encode(it, mtu) }
    }

    companion object {
        /** Wire text (French, translated at display by [GatewayWireText]) of a telemetry failure, followed by the error. */
        const val TELEMETRY_FAILURE_TEXT = "Échec de lecture de la télémétrie : lames considérées en rotation"
    }
}

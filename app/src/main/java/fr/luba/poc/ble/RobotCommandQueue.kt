package fr.luba.poc.ble

import android.bluetooth.BluetoothGatt
import android.os.SystemClock
import androidx.lifecycle.viewModelScope
import fr.luba.poc.gateway.KeepaliveLoss
import fr.luba.poc.i18n.I18n
import fr.luba.poc.i18n.tr
import fr.luba.poc.protocol.ExternalNavigationPolicy
import fr.luba.poc.protocol.ModelSupport
import fr.luba.poc.protocol.ModelTrial
import fr.luba.poc.protocol.ReadOnlyPolicy
import fr.luba.poc.ui.RobotModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Serialized GATT write and RSSI command queue for [RobotBle]: setpoint coalescing, periodic throttling,
 * read-only model guard, operation timeouts (including gateway outages) and atomic stop sequences.
 */
internal class RobotCommandQueue(private val host: RobotBle) {
    internal val queue = ArrayDeque<RobotBle.Operation>()
    internal var current: RobotBle.Operation? = null
    private var operationTimeout: Job? = null
    internal var stopPending = false
    internal var closeAfterStop = false
    private var batchCounter = 0L
    private var operationStarted = 0L
    /** Motion setpoint frames removed from the queue, replaced by a more recent setpoint. */
    private var setpointsReplaced = 0L
    private var periodicSkipped = 0L
    /** Commands dropped by the read-only mode of a model that is not validated. */
    private var readOnlyRefused = 0L

    internal fun onConnectReset() {
        stopPending = false
        closeAfterStop = false
    }

    internal fun queueRssi() {
        queue.addLast(RobotBle.Operation.Rssi)
        pump()
    }

    internal fun stopQueued(): Boolean = stopPending && StopSequence.queued(queue, current)

    /** Drops queued commands, except the rest of the message being written and the stop sequence ([StopSequence]). */
    internal fun purgeQueuedCommands() {
        val active = (current as? RobotBle.Operation.Write)?.batch
        queue.retainAll { StopSequence.keeps(it, active) }
    }

    /** Queues the prioritized stop sequence (blades OFF, native cancel/pause, map sync cancel, zero-speed STOP) and pumps. */
    internal fun enqueueStopSequence(
        bumperManualMode: Boolean,
        external: Boolean,
        nativeMission: Boolean,
        syncRecording: Boolean,
        stopHeightMm: Int,
    ) {
        if (stopQueued()) return // queued by a stop requested while cancelling active activities
        stopPending = true
        val commands = host.commands
        // The TX sequence is assigned in pump(), after the purge, without creating a gap.
        if (host.blades.shouldSendBladesOffOnStop(bumperManualMode, SystemClock.elapsedRealtime())) {
            queueStopMessage(commands.manualBlades(false, stopHeightMm), "BLADES_OFF")
        }
        // Docking of a route handed over to the Mammotion return (state 14): return cancelled before the STOP.
        if (external && host.state.value.telemetry.robotState == 14) {
            queueStopMessage(commands.cancelReturnToDock(), "ROUTE_NATIVE_DOCK_CANCEL")
        }
        if (nativeMission || (external && host.state.value.telemetry.robotState == 14)) {
            queueStopMessage(commands.taskControl(2), "MOW_EMERGENCY_PAUSE")
        }
        if (syncRecording) {
            queueStopMessage(commands.cancelMapRecording(), "MAP_SYNC_RECORD_CANCEL")
        }
        queueStopMessage(commands.stop(), "STOP linear=0 angular=0", final = true)
        pump()
    }

    /** One message of the stop sequence ([StopSequence]); [final]: its last frame is the zero-speed STOP. */
    private fun queueStopMessage(payload: ByteArray, label: String, final: Boolean = false) {
        val frames = host.blufi.fragment(payload, host.state.value.mtu)
        queue.addAll(StopSequence.message(frames, label, ++batchCounter, SystemClock.elapsedRealtime(), final))
    }

    internal fun clearOnRelease() {
        operationTimeout?.cancel()
        operationTimeout = null
        queue.clear()
        current = null
        stopPending = false
    }

    internal fun onWritten(code: Int) {
        val op = current as? RobotBle.Operation.Write ?: return
        val latency = SystemClock.elapsedRealtime() - operationStarted
        host.linkCounters.writeTimes.add(latency)
        host.event(
            "gatt_write_callback",
            tr("Write delay ${op.label}", "Délai écriture ${op.label}"),
            mapOf("statusCode" to code, "latencyMs" to latency, "label" to op.label, "batchId" to op.batch, "finalStop" to op.finalStop),
        )
        if (code != BluetoothGatt.GATT_SUCCESS) {
            writeFailed(
                tr("GATT write: $code", "Écriture GATT : $code"),
                tr("${op.label} not written (GATT $code)", "${op.label} non écrit (GATT $code)"),
            )
            return
        }
        endOperation()
        host.update { it.copy(commandsSent = it.commandsSent + 1) }
        val batchComplete = queue.none { it is RobotBle.Operation.Write && it.batch == op.batch }
        if (batchComplete) {
            host.linkCounters.logicalCommandsCompleted++
            val writtenAt = SystemClock.elapsedRealtime()
            host.taskHistory.onCommandWritten(op.label, op.setpoint, writtenAt)
            op.setpoint?.let {
                host.liftGuard.commanded(it.linear, writtenAt)
                host.motionWrittenAt = if (it.zero) 0L else writtenAt
            }
            host.routeBladeGate?.written(op.label, writtenAt)
            if (op.label.startsWith("DIAGNOSTIC_ZERO")) host.linkCounters.zeroCommandsCompleted++
            host.event(
                "command_completed",
                op.label,
                mapOf("batchId" to op.batch, "zeroCommandsCompleted" to host.linkCounters.zeroCommandsCompleted),
            )
        }
        if (op.label == "BLADES_OFF" && batchComplete) {
            host.blades.onBladesOffWritten(SystemClock.elapsedRealtime())
        }
        if (op.label == "NATIVE_TASK_ZERO") host.recovery.nativeCancelWrittenAt = SystemClock.elapsedRealtime()
        if (op.label == "UNLOCK_ERROR_QUERY") host.recovery.unlockWrittenAt = SystemClock.elapsedRealtime()
        host.event(
            "write_completed",
            tr(
                "GATT write confirmed ${op.label} (does not prove a mechanical stop)",
                "Écriture GATT confirmée ${op.label} (ne prouve pas l'arrêt mécanique)",
            ),
        )
        if (op.finalStop) {
            stopPending = false
            host.linkCounters.stopAckCount++
            host.event(
                "stop_confirmed_gatt",
                tr("Zero STOP confirmed by GATT, not mechanically", "STOP nul confirmé par GATT, pas mécaniquement"),
                mapOf("latencyMs" to SystemClock.elapsedRealtime() - host.stopRequestedAt, "ackCount" to host.linkCounters.stopAckCount),
            )
            host.campaign.persistCampaign()
            host.status(
                tr(
                    "${host.stopReason} — zero-speed STOP written; check the physical stop",
                    "${host.stopReason} — STOP vitesse nulle écrit ; arrêt physique à vérifier",
                ),
            )
            if (closeAfterStop) {
                host.release()
                return
            }
        }
        pump()
    }

    internal fun onRssi(rssi: Int, code: Int) {
        if (current != RobotBle.Operation.Rssi) return
        endOperation()
        host.event(
            "rssi_callback",
            "RSSI",
            mapOf("rssiDbm" to rssi, "statusCode" to code, "latencyMs" to SystemClock.elapsedRealtime() - operationStarted),
        )
        if (code == BluetoothGatt.GATT_SUCCESS) {
            host.update { it.copy(rssi = rssi) }
        }
        pump()
    }

    /** [periodic]: command re-sent at a fixed interval, not queued if the previous one is not yet written. */
    internal fun send(payload: ByteArray, label: String, nativeReturn: Boolean = false, periodic: Boolean = false) {
        check(ExternalNavigationPolicy.allows(payload, nativeReturn)) {
            tr("Firmware navigation forbidden: use the local BLE route", "Navigation firmware interdite : utiliser le trajet BLE local")
        }
        if (host.gatt == null) return
        // Read-only mode (docs/features/supported-models.md): a model that is not validated only receives read and
        // stop commands. Last barrier, whatever the screen or the activity that built the command.
        val robotName = host.state.value.selected?.name
        val commands = host.commands
        // Model trial armed by the owner: the payloads of the three unlocking tests too, within the trial ceilings.
        val trialAllows = ModelTrial.active(robotName, SystemClock.elapsedRealtime()) &&
            ReadOnlyPolicy.allowsTrial(payload, commands.navReceiver)
        if (!ModelSupport.motionValidated(robotName) && !ReadOnlyPolicy.allows(payload, commands.navReceiver) && !trialAllows) {
            readOnlyRefused++
            host.event(
                "read_only_refused",
                tr("Command refused: robot model in read-only mode", "Commande refusée : modèle de robot en lecture seule"),
                mapOf(
                    "label" to label,
                    "robotName" to robotName,
                    "model" to RobotModel.detect(robotName).name,
                    "totalRefused" to readOnlyRefused,
                    "payloadHex" to payload.hex(),
                ),
            )
            ModelSupport.refusal(robotName)?.let(host::status)
            return
        }
        // Autonomous tracking: the gateway alone writes to the robot (link keep-alive included). Every stop order is
        // preceded by stopping the tracking (cancelRobotRoute), which lifts this hold.
        if (host.remoteLegActive) return
        if (queue.size > 64) {
            host.fail(tr("GATT queue saturated", "File GATT saturée"))
            return
        }
        if (periodic && MotionSetpoints.periodicPending(queue, current, label) { (it as? RobotBle.Operation.Write)?.label }) {
            periodicSkipped++
            host.event(
                "periodic_skipped",
                tr(
                    "Periodic command still waiting to be written: not re-sent",
                    "Commande périodique encore en attente d'écriture : non réémise",
                ),
                mapOf("label" to label, "totalSkipped" to periodicSkipped, "queueDepth" to queue.size),
            )
            return
        }
        // The lift guard counts setpoints actually written (onWritten), not those replaced in the queue.
        val setpoint = MotionSetpoints.of(payload)
        if (StopSequence.refuses(stopPending, setpoint)) {
            host.event(
                "motion_refused_stop_pending",
                tr("Motion setpoint refused: a STOP is waiting to be written", "Consigne de mouvement refusée : un STOP attend d'être écrit"),
                mapOf("label" to label),
            )
            return
        }
        // Slow writes (gateway Wi-Fi): the new setpoint replaces the setpoints still pending.
        val activeBatch = (current as? RobotBle.Operation.Write)?.batch
        val batch = ++batchCounter
        val frames = host.blufi.fragment(payload, host.state.value.mtu)
            .map { RobotBle.Operation.Write(it, label, batch, setpoint = setpoint) }
        // A setpoint takes the place of the one it replaces: at the end of the queue it fell behind the keep-alive.
        val replaced = MotionSetpoints.enqueue(
            queue,
            frames,
            setpoint,
            { (it as? RobotBle.Operation.Write)?.setpoint },
            { (it as? RobotBle.Operation.Write)?.batch == activeBatch },
        )
        if (replaced > 0) {
            setpointsReplaced += replaced
            host.event(
                "setpoint_replaced",
                tr("Pending motion setpoint replaced by the most recent one", "Consigne de mouvement en attente remplacée par la plus récente"),
                mapOf("label" to label, "framesDropped" to replaced, "totalDropped" to setpointsReplaced),
            )
        }
        if (label.startsWith("DIAGNOSTIC_ZERO")) host.linkCounters.zeroCommandsQueued++
        host.event("command_enqueued", label, mapOf("label" to label, "batchId" to batch, "payloadHex" to payload.hex()))
        pump()
    }

    internal fun pump() {
        if (current != null) return
        val g = host.gatt ?: return
        val op = queue.removeFirstOrNull() ?: return
        current = op
        operationStarted = SystemClock.elapsedRealtime()
        try {
            val accepted = when (op) {
                is RobotBle.Operation.Write -> {
                    val frame = host.blufi.forWrite(op.bytes)
                    host.event(
                        "ble_tx",
                        op.label,
                        mapOf("frameHex" to frame.hex(), "batchId" to op.batch, "queueWaitMs" to operationStarted - op.queuedAt),
                    )
                    // Refused by the stack, the frame never left: its BluFi sequence goes to the next frame (no gap).
                    g.write(frame).also { if (!it) host.blufi.withdraw() }
                }
                RobotBle.Operation.Rssi -> g.readRssi()
            }
            check(accepted) { tr("GATT operation refused", "Opération GATT refusée") }
            val keepalive = host.state.value.viaGateway &&
                KeepaliveLoss.keepalive(op is RobotBle.Operation.Rssi, (op as? RobotBle.Operation.Write)?.label)
            operationTimeout = launchOperationTimeout(op, keepalive)
        } catch (error: Exception) {
            writeFailed(
                tr("GATT: ${error.javaClass.simpleName}", "GATT : ${error.javaClass.simpleName}"),
                tr("STOP not transmitted: ${error.javaClass.simpleName}", "STOP non transmis : ${error.javaClass.simpleName}"),
            )
        }
    }

    private fun launchOperationTimeout(op: RobotBle.Operation, keepalive: Boolean): Job = host.viewModelScope.launch {
        val viaGateway = host.state.value.viaGateway
        delay(KeepaliveLoss.timeoutMs(viaGateway, keepalive, host.needsScreen(), host.autonomousRunning()))
        // Link keep-alive (sync, report subscription, RSSI) sent into a held gateway Wi-Fi cut: its confirmation
        // can only come back after the reconnection, which is awaited. Every other write keeps the strict timeout.
        val started = operationStarted
        while (current === op && !host.closing &&
            KeepaliveLoss.waiting(keepalive, started, SystemClock.elapsedRealtime(), host.gatewayOutageSince, host.gatewayResumedAt)
        ) {
            delay(500)
        }
        if (current === op) {
            val label = (op as? RobotBle.Operation.Write)?.label ?: "RSSI"
            // Reconnected without confirmation: the frame stayed in the cut link. Dropped; this is not a robot failure.
            if (!host.closing && KeepaliveLoss.dropped(keepalive, started, host.gatewayResumedAt)) {
                host.event(
                    "gateway_keepalive_lost",
                    tr(
                        "Link keep-alive lost in a gateway Wi-Fi cut: dropped",
                        "Entretien de liaison perdu dans une coupure Wi-Fi de la passerelle : abandonné",
                    ),
                    mapOf("label" to label, "waitMs" to SystemClock.elapsedRealtime() - started),
                )
                host.gatt?.dropUnsent()
                endOperation()
                pump()
                return@launch
            }
            // Android may keep an operation busy: the STOP is still tried (refused at once if so), never claimed as sent.
            val waited = tr("%s without confirmation in %.1f s", "%s sans confirmation en %.1f s")
                .format(I18n.locale, label, (SystemClock.elapsedRealtime() - started) / 1000.0)
            writeFailed(
                tr("FAILED — GATT timeout ($waited), STOP possibly unavailable", "FAILED — timeout GATT ($waited), STOP potentiellement indisponible"),
                tr("STOP not confirmed — GATT timeout ($waited); physical stop required", "STOP non confirmé — timeout GATT ($waited) ; arrêt physique requis"),
            )
        }
    }

    /** Frees the operation slot (confirmed, failed or given up): the next queued frame can be written. */
    private fun endOperation() {
        operationTimeout?.cancel()
        operationTimeout = null
        current = null
    }

    /** Unconfirmed write or read: slot freed so that the STOP queued by [RobotBle.fail], or the rest of a closing stop sequence, is still tried. */
    private fun writeFailed(failure: String, stopFailure: String) {
        endOperation()
        if (!host.closing) {
            host.fail(failure)
        } else {
            host.status(stopFailure)
            if (queue.isEmpty()) host.release() else pump()
        }
    }
}

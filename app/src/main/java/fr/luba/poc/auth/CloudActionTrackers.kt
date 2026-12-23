package fr.luba.poc.auth

import androidx.lifecycle.viewModelScope
import fr.luba.poc.Clock
import fr.luba.poc.i18n.tr
import fr.luba.poc.protocol.Commands
import fr.luba.poc.protocol.ModelSupport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Cloud-tracked asynchronous robot actions: native return-to-base and OTA firmware updates. */
internal class CloudActionTrackers(private val host: CloudViewModel) {
    private var followJob: Job? = null
    @Volatile private var returnTracker: CloudReturnTracker? = null

    internal fun following(): Boolean = host.state.value.nativeReturn.active || host.state.value.firmwareUpdate.active
    internal fun cancelFollow() { followJob?.cancel() }
    private fun setReturn(ui: CloudReturnUi) { host.updateUi { it.copy(nativeReturn = ui) } }
    private fun setFirmware(ui: FirmwareUpdateUi) { host.updateUi { it.copy(firmwareUpdate = ui) } }
    private fun now(): Long = Clock.now()

    /**
     * Native return to base through the Mammotion account, without a BLE link, on the user's explicit choice in
     * "Charging station". The route and docking are the firmware's; tracking reads the robot state (14 = return)
     * until the charging contact. Robot in standby: wake-up requested from the cloud first.
     */
    fun nativeReturnToBase() {
        if (following()) return
        if (host.localOnly()) { setReturn(CloudReturnUi(CloudReturnPhase.FAILED, AccountMode.message, now())); return }
        val robot = host.state.value.selected ?: run {
            setReturn(CloudReturnUi(CloudReturnPhase.FAILED, tr("No LUBA selected in the account", "Aucun LUBA sélectionné dans le compte"), now()))
            return
        }
        // Read-only mode: a model that is not validated never receives a motion order, native return included.
        ModelSupport.refusal(robot.name)?.let { setReturn(CloudReturnUi(CloudReturnPhase.FAILED, it, now())); return }
        if (!host.api.connected()) {
            setReturn(CloudReturnUi(CloudReturnPhase.FAILED, tr("Sign in to your Mammotion account (Me tab)", "Connectez votre compte Mammotion (onglet Moi)"), now()))
            return
        }
        setReturn(CloudReturnUi(CloudReturnPhase.CONNECTING, tr("Connecting to the robot through the account…", "Connexion au robot par le compte…"), now()))
        followJob = host.viewModelScope.launch(Dispatchers.IO) {
            try {
                host.cancelWorkJob(); followReturn(robot)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val tracker = returnTracker
                val detail = if (tracker == null) {
                    tr("Native return refused: ${host.failure(e)}", "Retour natif refusé : ${host.failure(e)}")
                } else {
                    tr("Return tracking lost (${host.failure(e)}): the robot may continue, check it",
                        "Suivi du retour perdu (${host.failure(e)}) : le robot peut poursuivre, vérifier")
                }
                setReturn(CloudReturnUi(CloudReturnPhase.FAILED, detail, now()))
                host.event("native_return_error", tr("Native return through the account: ${host.failure(e)}", "Retour natif par le compte : ${host.failure(e)}"),
                    mapOf("requested" to (tracker != null), "via" to "cloud"))
            } finally {
                returnTracker = null
                host.updateUi { it.copy(connected = host.api.connected()) }
            }
        }
    }

    /** Cancels the native return (action 12): a stop command, always sent. */
    fun cancelNativeReturn() {
        val robot = host.state.value.selected ?: return
        host.viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val commands = host.commandsFor(robot)
                host.invokeCommand(robot, commands.cancelReturnToDock(), navReceiver = commands.navReceiver)
            }
            result.onSuccess {
                host.event("native_return_cancel", tr("Native return cancellation sent through the account", "Annulation du retour natif envoyée par le compte"),
                    mapOf("via" to "cloud"))
                returnTracker?.let { it.cancelRequested(now()); setReturn(it.value) }
                    ?: setReturn(CloudReturnUi(CloudReturnPhase.CANCELLED, tr("Return cancellation sent through the account", "Annulation du retour envoyée par le compte"), now()))
            }.onFailure { e ->
                if (e is CancellationException) throw e
                val msg = tr("Cancellation refused by the cloud (${host.failure(e)}): use the Mammotion app or the robot STOP button",
                    "Annulation refusée par le cloud (${host.failure(e)}) : utiliser l’app Mammotion ou le STOP du robot")
                setReturn(host.state.value.nativeReturn.copy(status = msg))
            }
        }
    }

    private suspend fun followReturn(robot: CloudRobot) {
        val commands = host.commandsFor(robot)
        suspend fun send(bytes: ByteArray, native: Boolean = false) { host.invokeCommand(robot, bytes, native, commands.navReceiver) }
        val absorber = host.createAbsorber(robot)
        var reconnects = 0
        while (true) {
            val link = try { host.connectMqtt(robot) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (returnTracker == null || ++reconnects > 5) throw e
                delay(3000); continue
            }
            try {
                send(commands.sync(syncType = 3)); send(commands.reports(false, account = true))
                var tracker = returnTracker
                if (tracker == null) {
                    tracker = initiateNativeReturn(robot, link, absorber, ::send) ?: return
                    returnTracker = tracker
                }
                // 2. Tracking until the charging contact; report subscription kept alive (expires after 10 s).
                trackNativeReturn(link, absorber, tracker, commands, ::send)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Connection lost during tracking: reconnect without resending the command.
                val tracking = returnTracker
                if (tracking == null || e is CloudActionException || e is CloudResponseException || ++reconnects > 5) throw e
                setReturn(tracking.value.copy(status = tr("Account connection lost · reconnecting…", "Connexion au compte perdue · reconnexion…")))
                delay(3000)
            } finally { link.close() }
        }
    }

    private suspend fun initiateNativeReturn(
        robot: CloudRobot,
        link: CloudViewModel.MqttLink,
        absorber: CloudViewModel.Absorber,
        send: suspend (ByteArray, Boolean) -> Unit,
    ): CloudReturnTracker? {
        val commands = host.commandsFor(robot)
        // 1. Recent robot state; silent for 15 s -> wake-up (standby), then 60 s at most.
        val since = now(); var woke = false; var waitFrom = since
        while ((absorber.details.value.statusAt ?: 0) < since) {
            val e = withTimeoutOrNull(5000) { link.events.receive() }
            if (e != null) { absorber.accept(e); continue }
            val t = now()
            if (!woke && t - waitFrom > 15000) {
                setReturn(CloudReturnUi(CloudReturnPhase.WAKING, tr("Robot silent: wake-up requested through the account…", "Robot muet : réveil demandé par le compte…"), t))
                host.event("cloud_wakeup", tr("Robot wake-up requested through the account before the native return",
                    "Réveil du robot demandé par le compte avant le retour natif"))
                if (!host.api.wakeUp(robot.name)) throw CloudActionException(tr("robot unreachable, wake-up refused by the cloud", "robot injoignable, réveil refusé par le cloud"))
                woke = true; waitFrom = t
            } else if (woke && t - waitFrom > 60000) {
                throw CloudActionException(tr("robot unreachable through the account (offline or in standby)", "robot injoignable par le compte (hors ligne ou en veille)"))
            }
            send(commands.sync(syncType = 3), false); send(commands.reports(true, account = true), false)
        }
        val d = absorber.details.value
        if (d.chargeState in CloudReturnTracker.CHARGING) {
            setReturn(CloudReturnUi(CloudReturnPhase.DOCKED, tr("Already on the base: charging observed", "Déjà sur la base : charge observée"), now()))
            return null
        }
        if (d.sysStatus == FirmwareUpdateTracker.UPGRADING) throw CloudActionException(tr("robot update in progress", "mise à jour du robot en cours"))
        val already = d.sysStatus == CloudReturnTracker.RETURNING_STATE
        if (!already) send(commands.returnToDock(), true)
        val tracker = CloudReturnTracker(now(), already)
        setReturn(tracker.value)
        host.event("native_return_request",
            tr("Return to base by the Mammotion firmware, requested through the account (user choice)",
                "Retour à la base par le firmware Mammotion, demandé par le compte (choix utilisateur)"),
            mapOf("robotState" to d.sysStatus, "battery" to d.battery, "alreadyReturning" to already, "via" to "cloud"))
        return tracker
    }

    private suspend fun trackNativeReturn(
        link: CloudViewModel.MqttLink,
        absorber: CloudViewModel.Absorber,
        tracker: CloudReturnTracker,
        commands: Commands,
        send: suspend (ByteArray, Boolean) -> Unit,
    ) {
        var lastStatusAt = absorber.details.value.statusAt ?: 0; var lastKeep = now()
        while (!tracker.done) {
            val e = withTimeoutOrNull(5000) { link.events.receive() }
            absorber.accept(e)
            val t = now(); val st = absorber.details.value
            st.statusAt?.takeIf { it > lastStatusAt }?.let { at -> lastStatusAt = at; tracker.accept(st.sysStatus, st.chargeState, lastStatusAt, t) }
            tracker.tick(t); setReturn(tracker.value)
            if (e == null || t - lastKeep >= 8000) {
                lastKeep = t; send(commands.sync(syncType = 3), false); send(commands.reports(true, account = true), false)
            }
        }
        host.event("native_return_end", tracker.value.status, mapOf("phase" to tracker.value.phase.name, "via" to "cloud"))
    }

    /**
     * Starts the firmware update offered by the account, on explicit request, then follows its progress:
     * `otaProgress` MQTT property, `toapp_upgrade_report` protobuf report, state 16/22/23 and HTTP re-read of
     * `devices/version/check` every 15 s.
     */
    fun startFirmwareUpdate() {
        if (following()) return
        if (host.localOnly()) {
            setFirmware(FirmwareUpdateUi(status = tr("Update not started: ${AccountMode.message}", "Mise à jour non lancée : ${AccountMode.message}")))
            return
        }
        val robot = host.state.value.selected ?: return
        val check = host.state.value.firmwareCheck
        // Updates turned off by the user, or a model that is not validated (updated from the Mammotion app only).
        FirmwareUpdatePolicy.offerRefusal(host.firmwareOffers(), robot.name)?.let {
            setFirmware(FirmwareUpdateUi(status = tr("Update not started: $it", "Mise à jour non lancée : $it"))); return
        }
        FirmwareUpdatePolicy.refusal(check, host.state.value.details)?.let {
            setFirmware(FirmwareUpdateUi(status = tr("Update not started: $it", "Mise à jour non lancée : $it"))); return
        }
        // FirmwareUpdatePolicy.refusal() has accepted the check, so it carries a latest version; checked again here.
        val target = check?.latest ?: return setFirmware(
            FirmwareUpdateUi(status = tr("Update not started: no version offered", "Mise à jour non lancée : aucune version proposée")),
        )
        val started = now()
        setFirmware(FirmwareUpdateUi(FirmwarePhase.REQUESTED, target, null, "", tr("Sending the update request…", "Envoi de la demande de mise à jour…"), started, started))
        followJob = host.viewModelScope.launch(Dispatchers.IO) {
            var sent = false
            try {
                host.cancelWorkJob(); host.api.startFirmwareUpdate(robot.id, target); sent = true
                host.event("firmware_update_request", tr("Firmware update started from the app", "Mise à jour firmware lancée depuis l'app"),
                    mapOf("from" to check.current, "to" to target))
                followFirmware(robot, FirmwareUpdateTracker(target, started))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = if (sent) {
                    tr("Tracking lost (${host.failure(e)}): the update continues on the robot", "Suivi perdu (${host.failure(e)}) : la mise à jour continue sur le robot")
                } else {
                    tr("Update refused by the cloud: ${host.failure(e)}", "Mise à jour refusée par le cloud : ${host.failure(e)}")
                }
                setFirmware(host.state.value.firmwareUpdate.copy(phase = if (sent) FirmwarePhase.LOST else FirmwarePhase.FAILED, status = msg, updatedAt = now()))
                host.event("firmware_update_error", tr("Firmware update: ${host.failure(e)}", "Mise à jour firmware : ${host.failure(e)}"), mapOf("sent" to sent))
            } finally { host.updateUi { it.copy(connected = host.api.connected()) } }
        }
    }

    /** Follows an update already in progress (started from the Mammotion app or before an app restart). */
    fun followFirmwareUpdate() {
        if (host.localOnly()) return
        val check = host.state.value.firmwareCheck
        if (following() || check?.upgrading != true) return
        val robot = host.state.value.selected ?: return
        val tracker = FirmwareUpdateTracker(check.latest, now(), alreadyRunning = true)
        setFirmware(tracker.value)
        followJob = host.viewModelScope.launch(Dispatchers.IO) {
            try {
                host.cancelWorkJob(); followFirmware(robot, tracker)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = tr("Tracking lost (${host.failure(e)}): the update continues on the robot",
                    "Suivi perdu (${host.failure(e)}) : la mise à jour continue sur le robot")
                setFirmware(host.state.value.firmwareUpdate.copy(phase = FirmwarePhase.LOST, status = msg, updatedAt = now()))
            }
        }
    }

    /** Only stops the tracking: the update continues on the robot. */
    fun stopFirmwareFollow() {
        if (!host.state.value.firmwareUpdate.active) return
        followJob?.cancel()
        setFirmware(host.state.value.firmwareUpdate.copy(phase = FirmwarePhase.IDLE,
            status = tr("Tracking stopped; the update continues on the robot", "Suivi arrêté ; la mise à jour continue sur le robot"), updatedAt = now()))
    }

    private fun pollFirmware(robot: CloudRobot, tracker: FirmwareUpdateTracker, t: Long) {
        runCatching { AccountJson.firmware(host.api.firmwareCheck(robot.id), robot.id) }.getOrNull()?.let {
            host.updateUi { current -> current.copy(firmwareCheck = it) }; tracker.acceptCheck(it, t)
        }
    }

    private suspend fun followFirmware(robot: CloudRobot, tracker: FirmwareUpdateTracker) {
        val commands = host.commandsFor(robot); val absorber = host.createAbsorber(robot)
        var lastCheck = 0L; var lastStatusAt = absorber.details.value.statusAt ?: 0; var lastProgress: Int? = null
        fun publish() {
            setFirmware(tracker.value)
            if (tracker.value.progress != lastProgress && (tracker.value.progress ?: 0) % 10 == 0) {
                lastProgress = tracker.value.progress
                host.event("firmware_update_progress", tr("Firmware update ${tracker.value.progress ?: 0} %", "Mise à jour firmware ${tracker.value.progress ?: 0} %"),
                    mapOf("stage" to tracker.value.stage))
            }
        }
        setFirmware(tracker.value)
        while (!tracker.done) {
            try {
                host.connectMqtt(robot, properties = true).use { link ->
                    // A single report subscription: robot state (16/22/23) and versions, without periodic keep-alive.
                    runCatching { host.invokeCommand(robot, commands.sync(syncType = 3)); host.invokeCommand(robot, commands.reports(false, account = true)) }
                        .onFailure { if (it is CancellationException) throw it }
                    while (!tracker.done) {
                        val e = withTimeoutOrNull(5000) { link.events.receive() }; val t = now()
                        when (e) {
                            is CloudViewModel.CloudEvent.Property -> {
                                OtaProgressJson.parse(e.json)?.let { tracker.accept(it, t) }
                                OtaProgressJson.deviceState(e.json)?.let { tracker.acceptState(it, t) }
                            }
                            is CloudViewModel.CloudEvent.Proto -> absorber.accept(e)?.let { m ->
                                if (m.hasNet() && m.net.hasToappUpgradeReport()) tracker.accept(OtaProgressJson.fromReport(m.net.toappUpgradeReport), t)
                                absorber.details.value.statusAt?.takeIf { it > lastStatusAt }?.let { at ->
                                    lastStatusAt = at; tracker.acceptState(absorber.details.value.sysStatus, t)
                                }
                            }
                            null -> {}
                        }
                        if (t - lastCheck >= 15000) { lastCheck = t; pollFirmware(robot, tracker, t) }
                        tracker.tick(t); publish()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // MQTT connection lost (the robot often restarts to install): HTTP re-read then reconnection.
                setFirmware(tracker.value.copy(stage = tr("Account connection lost · retrying", "Connexion au compte perdue · nouvel essai")))
                repeat(3) { delay(5000); val t = now(); pollFirmware(robot, tracker, t); tracker.tick(t) }
                publish()
            }
        }
        pollFirmware(robot, tracker, now()); setFirmware(tracker.value)
        host.event("firmware_update_end", tracker.value.status,
            mapOf("phase" to tracker.value.phase.name, "progress" to tracker.value.progress, "target" to tracker.value.target))
    }
}

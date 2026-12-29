package fr.luba.poc.ble

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.le.*
import androidx.lifecycle.viewModelScope
import fr.luba.poc.diagnostics.*
import fr.luba.poc.gateway.GatewayClient
import fr.luba.poc.gateway.GatewayConfig
import fr.luba.poc.gateway.GatewayHealthStore
import fr.luba.poc.gateway.GatewayRetry
import fr.luba.poc.gateway.GatewayRole
import fr.luba.poc.gateway.GatewayScanFailed
import fr.luba.poc.gateway.GatewayService
import fr.luba.poc.i18n.tr
import fr.luba.poc.protocol.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Search for the robot: direct Bluetooth scan, search by the gateway phone mounted on the robot, automatic connection
 * to the only robot received and automatic reconnection through the gateway.
 *
 * Moved out of [RobotBle], which keeps the link and a delegator for each entry point: the forwarders below list what
 * the search reads from the host.
 */
@SuppressLint("MissingPermission")
internal class RobotScanner(private val host: RobotBle) {
    // Host members used here (forwarders keep the moved code unchanged).
    private fun update(block: (RobotUi) -> RobotUi) = host.update(block)
    private fun event(kind: String, text: String, fields: Map<String, Any?> = emptyMap()) = host.event(kind, text, fields)
    private fun status(text: String) = host.status(text)
    private fun connect(device: SeenRobot) = host.connect(device)
    private fun getApplication(): Application = host.getApplication()
    // Fixed when RobotBle is built, before this class: a copy keeps the smart casts of the moved code.
    private val adapter = host.adapter
    private val closing get() = host.closing
    private val gatt get() = host.gatt
    private val handler get() = host.handler
    private val reconnectTimer get() = host.reconnectTimer
    private val robotChoice get() = host.robotChoice
    private val state get() = host.state
    private val userDisconnected get() = host.userDisconnected
    private val viewModelScope get() = host.viewModelScope

    private var scanTimeout: Job? = null
    // Automatic connection to the single robot found by a search started with autoConnect.
    private var autoConnectPending = false
    private var autoConnectCheck: Job? = null
    private val scanAddresses = mutableSetOf<String>()
    private val scannerCallback = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) { handler.post {
            if (!state.value.scanning) return@post
            try {
                val name = result.scanRecord?.deviceName ?: result.device.name
                if (scanAddresses.add(result.device.address)) {
                    event(
                        "scan_advertisement",
                        tr("BLE advertisement", "Annonce BLE"),
                        mapOf(
                            "name" to name,
                            "address" to result.device.address,
                            "rssiDbm" to result.rssi,
                            "serviceUuids" to result.scanRecord?.serviceUuids?.map { it.toString() },
                        ),
                    )
                }
                if (name == null) return@post
                // Every Mammotion mower is listed; only the validated models (Luba-VS, Luba-VP, Yuka-MN) leave read-only mode.
                if (!ModelSupport.isMower(name)) return@post
                val device = SeenRobot(name, result.device.address, result.rssi)
                event("scan_result", tr("BLE robot detected", "Robot BLE détecté"), mapOf("name" to name, "address" to device.address,
                    "rssiDbm" to result.rssi, "advertisedServiceUuids" to result.scanRecord?.serviceUuids?.map { it.toString() }))
                update { it.copy(devices = (it.devices.filterNot { old -> old.address == device.address } + device).sortedBy { d -> d.name }) }
            } catch (error: Exception) { stopScan(); status(tr("Scan: ${error.javaClass.simpleName}", "Scan : ${error.javaClass.simpleName}")) }
        } }
        override fun onScanFailed(code: Int) { handler.post { stopScan(); status(tr("Failed BLE scan: $code", "Échec scan BLE : $code")) } }
    }
    /** BLE search; with [autoConnect], connects to the robot if it is the only one detected, otherwise asks for a choice. */
    fun scan(autoConnect: Boolean = false) {
        if (gatt != null || state.value.campaign.running || state.value.bladeTestActive) return
        val gateway = GatewayConfig.read(getApplication())
        when (gateway.role) {
            // No valid gateway code yet: nothing to authenticate with, the robot is searched over direct Bluetooth.
            GatewayRole.CLIENT -> if (gateway.validPilotCode()) scanThroughGateway(gateway, autoConnect) else scanDirect(autoConnect)
            GatewayRole.GATEWAY -> {
                // Gateway phone: the link is held by the gateway service, not by this screen.
                val held = GatewayService.status.value.robot
                if (held.address != null) status(tr("Gateway: ${held.label}", "Passerelle : ${held.label}"))
                else scanDirect(autoConnect, gatewayPhone = true)
            }
            GatewayRole.OFF -> if (!autoConnect) scanDirect(false) else {
                // Direct Bluetooth: a gateway present on the Wi-Fi keeps priority over automatic connection,
                // otherwise this phone would take the robot's only Bluetooth link and the gateway would no longer see it.
                stopScan()
                update { it.copy(scanning = true, status = tr("Searching for the robot…", "Recherche du robot…")) }
                scanTimeout = viewModelScope.launch {
                    val found = withContext(Dispatchers.IO) {
                        runCatching { GatewayClient.discover(getApplication(), 2000) }.getOrNull()
                    }
                    scanTimeout = null
                    if (!state.value.scanning || gatt != null) return@launch
                    if (found != null) {
                        event(
                            "gateway_seen",
                            tr(
                                "Gateway advertised on the Wi-Fi: no direct automatic connection",
                                "Passerelle annoncée sur le Wi-Fi : pas de connexion automatique directe",
                            ),
                            mapOf("host" to found.first),
                        )
                    }
                    update { it.copy(gatewaySeen = found?.first) }
                    scanDirect(found == null, gatewaySeen = found != null)
                }
            }
        }
    }
    /** The pilot switches to direct Bluetooth when its gateway is unreachable; reset as soon as it responds. */
    internal var gatewayFallback = false
    private fun scanDirect(autoConnect: Boolean, gatewayPhone: Boolean = false, fallback: Boolean = false, gatewaySeen: Boolean = false) {
        val connectAuto = autoConnect
        try {
            if (adapter?.isEnabled != true) { stopScan(); status(tr("Turn on Android Bluetooth", "Activez le Bluetooth Android")); return }
            stopScan()
            scanAddresses.clear()
            val paired = adapter.bondedDevices.mapNotNull { device ->
                val name = device.name ?: return@mapNotNull null
                event("bonded_device", tr("Paired device", "Appareil appairé"), mapOf("name" to name, "address" to device.address, "type" to device.type))
                if (ModelSupport.isMower(name)) SeenRobot(name, device.address, null) else null
            }
            update { it.copy(scanning = true, devices = if (gatewayPhone) emptyList() else paired,
                status =
                    if (gatewayPhone) {
                        tr(
                            "Gateway: Bluetooth search for the robot (range check)…",
                            "Passerelle : recherche Bluetooth du robot (vérification de portée)…",
                        )
                    } else {
                        tr(
                            "BLE search; ${paired.size} paired LUBA available",
                            "Recherche BLE ; ${paired.size} LUBA appairé(s) disponible(s)",
                        )
                    },
            ) }
            adapter.bluetoothLeScanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scannerCallback)
            event("scan", tr("BLE detection for 15 seconds", "Détection BLE pendant 15 secondes"), mapOf("autoConnect" to connectAuto, "gatewayPhone" to gatewayPhone))
            autoConnectPending = connectAuto
            if (connectAuto) autoConnectCheck = viewModelScope.launch { delay(AUTO_CONNECT_SETTLE_MS); resolveAutoConnect(final = false) }
            scanTimeout = viewModelScope.launch {
                delay(15000)
                val auto = autoConnectPending
                stopScan()
                val found = state.value.devices.filter { it.rssi != null }
                status(when {
                    gatewayPhone && found.isEmpty() -> tr(
                        "Gateway: no LUBA visible. Robot off, out of range, or connected to another phone (Mammotion app, DumbyLuba over direct Bluetooth).",
                        "Passerelle : aucun LUBA visible. Robot éteint, hors de portée, ou connecté à un autre téléphone (app Mammotion, DumbyLuba en Bluetooth direct).",
                    )
                    gatewayPhone -> tr(
                        "Gateway: ${found.joinToString { r -> "${r.name} (${r.rssi} dBm)" }} visible. Tap the robot to have the gateway connect to it.",
                        "Passerelle : ${found.joinToString { r -> "${r.name} (${r.rssi} dBm)" }} visible(s). Toucher le robot pour que la passerelle s'y connecte.",
                    )
                    gatewaySeen ->
                        tr(
                            "Gateway detected on the Wi-Fi: no direct automatic connection (the robot stays free for it). ",
                            "Passerelle détectée sur le Wi-Fi : pas de connexion automatique directe (le robot reste libre pour elle). ",
                        ) + tr(
                            "Use this gateway, or tap the robot to connect directly.",
                            "Utilisez cette passerelle, ou touchez le robot pour vous connecter directement.",
                        )
                    fallback && state.value.devices.isEmpty() -> tr(
                        "Gateway unreachable and no LUBA within direct Bluetooth range.",
                        "Passerelle injoignable et aucun LUBA à portée Bluetooth directe.",
                    )
                    fallback -> tr(
                        "Gateway unreachable: direct Bluetooth, ${state.value.devices.size} LUBA available",
                        "Passerelle injoignable : Bluetooth direct, ${state.value.devices.size} LUBA disponible(s)",
                    )
                    state.value.devices.isEmpty() -> SetupCheck.notFoundHint(state.value.lastKnown?.robotName, viaGateway = false)
                    else -> tr("Detection finished: ${state.value.devices.size} LUBA available", "Détection terminée : ${state.value.devices.size} LUBA disponible(s)")
                })
                if (auto) resolveAutoConnect(final = true)
            }
        } catch (error: Exception) { stopScan(); status(tr("Scan: ${error.javaClass.simpleName}", "Scan : ${error.javaClass.simpleName}")) }
    }
    /** Search performed by the gateway phone mounted on the robot; same automatic resolution afterwards. */
    /** [directFallback]: gateway unreachable → direct Bluetooth search (search requested); false for automatic reconnection. */
    private fun scanThroughGateway(config: GatewayConfig, autoConnect: Boolean, directFallback: Boolean = true) {
        stopScan()
        update { it.copy(scanning = true, devices = emptyList(), status = tr("Searching for the robot through the Wi-Fi gateway…", "Recherche du robot par la passerelle Wi-Fi…")) }
        event("scan", tr("BLE detection through the gateway", "Détection BLE par la passerelle"), mapOf("autoConnect" to autoConnect, "gateway" to config.host))
        autoConnectPending = autoConnect
        scanTimeout = viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { GatewayClient.scan(getApplication(), config) }
            }
            if (!state.value.scanning) return@launch
            val auto = autoConnectPending
            (outcome.exceptionOrNull() as? GatewayScanFailed)?.let { refused ->
                // Gateway reached but its Bluetooth search is impossible (Bluetooth off…): neither "unreachable" nor a
                // fallback to direct Bluetooth, which would hide the cause to fix on the gateway phone.
                gatewayFailures = 0; gatewayFallback = false
                scanTimeout = null
                stopScan()
                event(
                    "gateway_scan_failed",
                    tr("Bluetooth search impossible on the gateway", "Recherche Bluetooth impossible sur la passerelle"),
                    mapOf("error" to refused.message),
                )
                status(tr("Gateway reached, but Bluetooth search impossible: ${refused.message}", "Passerelle jointe, mais recherche Bluetooth impossible : ${refused.message}"))
                return@launch
            }
            if (outcome.isFailure && !directFallback) {
                // Automatic reconnection: the robot stays free for the gateway, new attempt later.
                gatewayFailures++
                scanTimeout = null
                stopScan()
                val next = GatewayRetry.delayMs(gatewayFailures) / 1000
                if (gatewayFailures == 1) event("gateway_retry_failed", tr("Gateway unreachable: automatic reconnection", "Passerelle injoignable : reconnexion automatique"),
                    mapOf("error" to outcome.exceptionOrNull()?.message))
                status(
                    tr(
                        "Gateway unreachable (${outcome.exceptionOrNull()?.message ?: "?"}): new attempt in $next s",
                        "Passerelle injoignable (${outcome.exceptionOrNull()?.message ?: "?"}) : nouvelle tentative dans $next s",
                    ) +
                    GatewayHealthStore.weakWifiHint())
                return@launch
            }
            if (outcome.isSuccess) {
                if (gatewayFailures > 0) event("gateway_retry_reached", tr("Gateway reached again", "Passerelle de nouveau jointe"), mapOf("failures" to gatewayFailures))
                gatewayFailures = 0
            }
            gatewayFallback = outcome.isFailure
            if (outcome.isFailure) {
                // Redmi absent or off: fall back to direct Bluetooth so control is not blocked.
                event(
                    "gateway_fallback",
                    tr("Gateway unreachable: direct Bluetooth search", "Passerelle injoignable : recherche Bluetooth directe"),
                    mapOf("error" to outcome.exceptionOrNull()?.message),
                )
                scanTimeout = null
                scanDirect(auto, fallback = true)
                return@launch
            }
            outcome.onSuccess { found ->
                found.forEach { device ->
                    event(
                        "scan_result",
                        tr("Robot detected by the gateway", "Robot détecté par la passerelle"),
                        mapOf("name" to device.name, "address" to device.address, "rssiDbm" to device.rssi),
                    )
                }
                update { it.copy(devices = found.sortedBy { d -> d.name }) }
            }
            scanTimeout = null
            stopScan()
            status(
                outcome.fold(
                    {
                        if (it.isEmpty()) {
                            tr("Gateway reached. ", "Passerelle jointe. ") +
                                SetupCheck.notFoundHint(state.value.lastKnown?.robotName, viaGateway = true)
                        } else {
                            tr("Gateway: ${it.size} LUBA available", "Passerelle : ${it.size} LUBA disponible(s)")
                        }
                    },
                { tr("Gateway unreachable: ${it.message ?: it.javaClass.simpleName}", "Passerelle injoignable : ${it.message ?: it.javaClass.simpleName}") }))
            if (auto && outcome.isSuccess) resolveAutoConnect(final = true)
        }
    }
    /**
     * After a few seconds of listening (then at the end of the search): a single robot actually received → connection;
     * several → ask for a choice. Robots that are only paired, with no advertisement received, do not count.
     */
    private fun resolveAutoConnect(final: Boolean) {
        if (!autoConnectPending && !final) return
        val s = state.value
        if (gatt != null || s.connection != ConnectionState.Disconnected || s.campaign.running || s.bladeTestActive) { autoConnectPending = false; return }
        val seen = s.devices.filter { it.rssi != null }
        when {
            seen.size == 1 -> {
                autoConnectPending = false
                event(
                    "auto_connect",
                    tr("Automatic connection to the only robot detected", "Connexion automatique au seul robot détecté"),
                    mapOf("name" to seen[0].name, "address" to seen[0].address),
                )
                connect(seen[0])
            }
            seen.size > 1 -> {
                autoConnectPending = false
                event("auto_connect_choice", tr("Several robots detected: choice requested", "Plusieurs robots détectés : choix demandé"), mapOf("count" to seen.size))
                status(tr("Several robots detected: choose the one to connect", "Plusieurs robots détectés : choisissez celui à connecter"))
                robotChoice.tryEmit(Unit)
            }
            final -> autoConnectPending = false
        }
    }
    internal fun stopScan() {
        scanTimeout?.cancel(); scanTimeout = null
        autoConnectCheck?.cancel(); autoConnectCheck = null; autoConnectPending = false
        try { adapter?.bluetoothLeScanner?.stopScan(scannerCallback) } catch (_: Exception) { /* Bluetooth off or scan already stopped */ }
        update { it.copy(scanning = false) }
    }
    /**
     * Control through the gateway: as long as the robot is not linked (gateway still unreachable, robot not yet
     * taken by the Redmi), restarts the automatic search so every mode unlocks as soon as the gateway holds it.
     */
    fun retryGatewayLink() {
        val s = state.value
        if (userDisconnected || gatt != null || s.scanning || s.connection != ConnectionState.Disconnected || s.campaign.running || s.bladeTestActive) return
        if (reconnectTimer?.isActive == true || closing) return
        val config = GatewayConfig.read(getApplication())
        if (config.role != GatewayRole.CLIENT || !config.validPilotCode()) return
        scanThroughGateway(config, autoConnect = true, directFallback = false)
    }
    /** Consecutive failures of the automatic reconnection to the gateway (spacing of attempts). */
    internal var gatewayFailures = 0
}

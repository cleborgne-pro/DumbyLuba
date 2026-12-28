package fr.luba.poc.ble

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.*
import android.bluetooth.le.*
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fr.luba.poc.BuildConfig
import fr.luba.poc.EventHealth
import fr.luba.poc.EventLog
import fr.luba.poc.alerts.*
import fr.luba.poc.autonomy.AutonomySettings
import fr.luba.poc.autonomy.LegTransport
import fr.luba.poc.autonomy.OrphanDock
import fr.luba.poc.autonomy.RemoteLegs
import fr.luba.poc.camera.ObstaclePhotoTiming
import fr.luba.poc.camera.ObstaclePhotoUi
import fr.luba.poc.diagnostics.*
import fr.luba.poc.difficulty.DifficultyClassifier
import fr.luba.poc.gateway.GatewayConfig
import fr.luba.poc.gateway.GatewayHealthStore
import fr.luba.poc.gateway.GatewayLink
import fr.luba.poc.gateway.GatewayOta
import fr.luba.poc.gateway.GatewayProtocol
import fr.luba.poc.gateway.GatewayRetry
import fr.luba.poc.gateway.GatewayRole
import fr.luba.poc.gateway.GatewayService
import fr.luba.poc.gateway.PhoneWifi
import fr.luba.poc.history.TaskEventType
import fr.luba.poc.history.TaskTrack
import fr.luba.poc.history.TrackingLink
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.*
import fr.luba.poc.mapsync.MapSyncRunner
import fr.luba.poc.mapsync.SyncItem
import fr.luba.poc.mowing.*
import fr.luba.poc.obstacles.*
import fr.luba.poc.protocol.*
import fr.luba.poc.relay.RobotLinkService
import fr.luba.poc.simulation.*
import fr.luba.poc.ui.RobotModel
import java.time.LocalTime
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** GATT serialized on the main thread; reconnections only in planned test cases. */
@SuppressLint("MissingPermission")
class RobotBle(app: Application) : AndroidViewModel(app) {
    internal val handler = Handler(Looper.getMainLooper())
    /** Motion gains calibrated per robot (BLE address), reused at the start of the next mission. */
    internal val calibration = CalibrationStore(this)

    /** How routes are tracked right now, recorded in the task history to compare field runs. */
    internal fun trackingLink(): TrackingLink = when {
        autonomousLegsAvailable() -> TrackingLink.GATEWAY
        gatt is GatewayLink -> TrackingLink.RELAY
        else -> TrackingLink.BLUETOOTH
    }

    /** Routes are tracked by the gateway (Redmi) if it advertises it and the setting is not turned off. */
    internal fun autonomousLegsAvailable(): Boolean =
        (gatt as? GatewayLink)?.supportsLegs == true && AutonomySettings.enabled(getApplication()) &&
            ModelSupport.motionValidated(state.value.selected?.name) &&
            // The gateway does not know the bumper resting value learnt here (DumbyLuba#1): its guards would stop at once,
            // the app tracks the route itself.
            bumperRest.value == 0

    /** Slow straight exit from the base, shared by route missions and moves. */
    internal val dockExit = DockExitRunner(this)

    /** Route missions (mowing, surveys, station trips): preparation, tracking from the phone or by the gateway, recharge and resume, checkpoints and gateway update resume. */
    internal val routes = RouteOrchestrator(this)
    fun startRobotRoute(engine: MowingSimulation, cutting: Boolean, heightMm: Int, avoidance: MissionAvoidance? = null): Boolean =
        routes.startRobotRoute(engine, cutting, heightMm, avoidance)
    fun resumeRobotRoute(engine: MowingSimulation, skipTo: MissionResume? = null): Boolean = routes.resumeRobotRoute(engine, skipTo)
    fun discardMissionCheckpoint() = routes.discardMissionCheckpoint()
    fun baseAction(engine: MowingSimulation, leave: Boolean): Boolean = routes.baseAction(engine, leave)

    internal val obstacleStore = ObstacleStore(app)
    /** Signal surveys: samples of a dedicated survey route and of the continuous signal map, published and saved at intervals. */
    internal val signalSurveys = SignalSurveyRecorder(this)

    internal val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
    /** Local map corrections: phone overlay, never sent to the robot nor written to the Mammotion cache. */
    internal val correctionStore = MapCorrectionStore(app.filesDir).also { AreaNames.load(app.filesDir) }
    internal val persistence = RobotPersistence(this)
    private val mutable = MutableStateFlow(persistence.initialState(signalSurveys, correctionStore))
    val state = mutable.asStateFlow()
    /** Shell projection of [state] ([RobotShellUi]): emitted only when the connection or a running activity changes. */
    val shell: StateFlow<RobotShellUi> = state.map(RobotShellUi::from).stateIn(viewModelScope, SharingStarted.Eagerly, RobotShellUi.from(state.value))
    internal val notifications = LocalNotifications(app, viewModelScope)
    val localAlerts = notifications.state
    fun refreshNotifications() = notifications.refresh()
    fun markNotificationsSeen() = notifications.markSeen()
    fun clearNotificationHistory() = notifications.clearHistory()
    fun testNotification(severity: Severity) = alerts.alert(AlertKind.TEST, severity, tr("Local test requested — no robot command", "Test local demandé — aucune commande robot"))
    /** Local alerts: robot errors, work window, gateway battery and detachment, route and motion failures. */
    internal val alerts = RobotAlertCenter(this)

    init {
        signalSurveys.startWriter()
        persistence.startWriters()
        WorkWindowSetting.init(getApplication()); SmartFeatures.init(getApplication())
        viewModelScope.launch { while (true) { delay(1000); alerts.observeAlerts(); alerts.observeWorkWindow() } }
        // Control through the gateway: automatic search and reconnection, screen on or off (startup, update,
        // Wi-Fi or Redmi back, BLE reconnections exhausted). No mission or command is resumed, except a mowing
        // interrupted by an announced update of the ESP32 gateway, if the setting allows it ([planGatewayUpdateResume]).
        GatewayOta.load(getApplication())
        viewModelScope.launch {
            delay(1500)
            while (true) {
                retryGatewayLink()
                delay(GatewayRetry.delayMs(scanner.gatewayFailures))
            }
        }
    }
    /** Task history of a mission: record, black box, tracking trace and actual coverage, written off the main thread. */
    internal val taskHistory = TaskHistoryRecorder(this)
    fun showTaskDetail(id: String?) = taskHistory.showTaskDetail(id)
    fun showMowingReport(id: String?) = taskHistory.showMowingReport(id)
    fun setMowingExcluded(id: String, excluded: Boolean) = taskHistory.setMowingExcluded(id, excluded)

    /** Track of a history task (read from file); points still in memory included for the current task. */
    suspend fun loadTaskTrack(id: String): TaskTrack? = taskHistory.loadTaskTrack(id)
    internal val log = EventLog(app) { text -> handler.post { if (gatt != null) fail(text) else status(text) } }
    internal var gatt: RobotLink? = null
    /**
     * Link opening, replaceable by JVM tests (simulated robot in virtual time). Null in production:
     * gateway link ([fr.luba.poc.gateway.GatewayLink]) or this phone's Bluetooth ([GattLink]).
     */
    internal var linkFactory: ((SeenRobot, RobotLink.Listener) -> RobotLink?)? = null
    /** Tracking runs handed to the gateway (phone mounted on the robot): see [fr.luba.poc.autonomy.RemoteLegs]. */
    internal val legs = RemoteLegs(LegTransport { type, payload -> (gatt as? GatewayLink)?.legTransport?.send(type, payload) ?: false })
    /** A tracking run is handed to the gateway: this phone writes nothing more to the robot (the gateway holds it). */
    @Volatile internal var remoteLegActive = false
    internal var gatewayOutageSince = 0L
    /** Last gateway recovery after a ridden-out Wi-Fi outage (monotonic clock). */
    internal var gatewayResumedAt = 0L
    internal var blufi = Blufi()
    internal var commands = Commands()
    internal var reducer = TelemetryReducer()
    /** Resting value of the bumper slot learnt on this connection ([fr.luba.poc.protocol.BumperRest], DumbyLuba#1). */
    internal val bumperRest = BumperRest()
    internal val sensorProbe = SensorProbe()
    // Automatic reconnection after an unexpected link loss: link only, commands are never resumed.
    private var unexpectedLoss = false
    internal var wantLink = false
    internal var readyAt = 0L
    private var reconnectMark = 0L
    internal var reconnectAttempts = 0
    internal var reconnectTimer: Job? = null
    internal var watchdog = TelemetryWatchdog()
    private var started = 0L
    internal var lastTelemetry = 0L
    internal var periodic: Job? = null
    private var handshake: Job? = null
    /** Emitted when an automatic search finds several robots: the user must choose. */
    val robotChoice = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    internal var stationReader = StationReader()
    internal var closing = false
    internal val commandQueue = RobotCommandQueue(this)
    internal val queue get() = commandQueue.queue
    internal var current: Operation?
        get() = commandQueue.current
        set(value) { commandQueue.current = value }
    internal var stopPending: Boolean
        get() = commandQueue.stopPending
        set(value) { commandQueue.stopPending = value }
    internal var stopReason = ""

    internal sealed interface Operation {
        data class Write(val bytes: ByteArray, val label: String, val batch: Long, val finalStop: Boolean = false, val queuedAt: Long = SystemClock.elapsedRealtime(),
            val setpoint: MotionSetpoints.Setpoint? = null, val stopSequence: Boolean = false) : Operation
        data object Rssi : Operation
    }
    internal fun update(block: (RobotUi) -> RobotUi) { mutable.value = block(mutable.value) }
    internal var connectionId = 0L
    internal var stopRequestedAt = 0L
    /** Counters of the link read by the diagnostic campaign. */
    internal val linkCounters = LinkCounters()
    internal var connectRequestedAt = 0L
    /** Report and position cadence, battery, positioning changes and drift, read by the diagnostic campaign. */
    internal val telemetryStats = TelemetryStats()
    internal var positionPrevious = 0L
    internal var devicePrevious = 0L
    /** Moves without mowing: navigation tests, obstacle courses, move to a point (with resume) and map route tests. */
    internal val navigation = NavigationRunner(this)
    fun startNavTest(config: NavConfig) = navigation.startNavTest(config)
    fun previewObstacleCourse(obstacleId: String) = navigation.previewObstacleCourse(obstacleId)
    fun startObstacleCourse(obstacleId: String) = navigation.startObstacleCourse(obstacleId)
    fun startBladeMoveTest(radiusM: Double, heightMm: Int, maxDurationS: Int) = navigation.startBladeMoveTest(radiusM, heightMm, maxDurationS)
    fun acknowledgeNavInterruption() = navigation.acknowledgeNavInterruption()
    fun startPointNavigation(target: Point) = navigation.startPointNavigation(target)
    fun discardPointResume() = navigation.discardPointResume()
    fun stopNavTest(reason: String = tr("Release / manual stop", "Relâchement / arrêt manuel"), userInitiated: Boolean = false) = navigation.stopNavTest(reason, userInitiated)
    /** Last non-zero motion setpoint confirmed as written (0: none since the stop). */
    internal var motionWrittenAt = 0L
    /** Diagnostic campaign: planned link and command cases (stops, reconnections, watchdog), results and metrics. */
    internal val campaign = DiagnosticCampaign(this)
    fun startCampaign(options: CampaignConfig) = campaign.startCampaign(options)
    internal var campaignFailure: String? = null
    internal var activeCase = ""
    /** Blades: height changes, rotation and height tests, guarded blade stop (queued OFF, verification) and their results. */
    internal val blades = BladeController(this)
    fun setBladeHeight(mm: Int, timeoutMs: Long = 30_000) = blades.setBladeHeight(mm, timeoutMs)
    fun prepareBladeStop(heightMm: Int) = blades.prepareBladeStop(heightMm)
    fun startBladeTest(heightMm: Int, useKnifeControl: Boolean = false) = blades.startBladeTest(heightMm, useKnifeControl)
    fun stopOwnedBladeTest(reason: String) = blades.stopOwnedBladeTest(reason)
    fun stopBladeTest(reason: String = tr("Button released", "Relâchement bouton")) = blades.stopBladeTest(reason)
    fun cancelBladeHeight() = blades.cancelBladeHeight()
    fun startHeightSequence(targets: List<Int>) = blades.startHeightSequence(targets)
    fun stopHeightSequence(reason: String = tr("Sequence canceled", "Séquence annulée")) = blades.stopHeightSequence(reason)
    fun recordHeightObservation(moved: Boolean) = blades.recordHeightObservation(moved)
    /** Intent of the current route: only a mowing ([RouteIntent.FOLLOW]) stops at the end of the working hours. */
    internal var routeIntent: RouteIntent? = null
    /** Working hours closed during the mowing: stop at the next check, return to base, end of mission. */
    @Volatile internal var workWindowEnding = false
    internal var routeBladeGate: RouteBladeGate? = null
    /** Manual driving with the joystick: gestures, latches ignored on request, contact handling and stop. */
    internal val manualDrive = ManualDrive(this)
    fun beginManualGesture() = manualDrive.beginManualGesture()
    fun manualInput(linear: Int, angular: Int): Boolean = manualDrive.manualInput(linear, angular)
    fun stopManual(reason: String = tr("Joystick released", "Joystick relâché"), sendStop: Boolean = true) = manualDrive.stopManual(reason, sendStop)
    internal var preparationJob: Job? = null
    /** Recovery after a stop: local incident capture, collision latch unlock, back-off before resuming, Mammotion task stop and native return. */
    internal val recovery = RecoveryActions(this)
    fun unlockAfterStop() = recovery.unlockAfterStop()
    fun backOffBeforeResume(engine: MowingSimulation) = recovery.backOffBeforeResume(engine)
    fun stopBackOff() = recovery.stopBackOff()
    fun stopMammotionTask() = recovery.stopMammotionTask()
    /** Fused heading confirmed by movement (route or drive in progress), otherwise null. */
    internal var confirmedHeading: Double? = null
    /** Heading used to place an obstacle at contact: fused if confirmed, otherwise the published heading. */
    internal fun contactHeading(reported: Double?): Double? = confirmedHeading ?: reported
    /** Bypass armed while tracking the main edges; contact awaiting processing. */
    internal var routeBypassArmed = false
    internal var routeContact: RouteContact? = null
    internal var localIncidentPending = false
    /** Lift during a BLE drive: robot codes, safety bits, wheels without progress. */
    internal val liftGuard = LiftGuard()
    /** Safety tests: command silence (motor watchdog) and obstacle approach tests with their contact, back-off and latch handling. */
    internal val safetyTests = SafetyTestRunner(this)
    fun startSilenceTest(linearRaw: Int) = safetyTests.startSilenceTest(linearRaw)
    fun stopSilenceTest(reason: String = tr("Button released", "Bouton relâché")) = safetyTests.stopSilenceTest(reason)
    fun startObstacleTest(approach: Boolean, manualMode: Boolean = false) = safetyTests.startObstacleTest(approach, manualMode)
    fun recordBumperBeep() = safetyTests.recordBumperBeep()
    fun stopObstacleTest() = safetyTests.stopObstacleTest()
    /** Frontal border test: the robot drives up to a border at low speed, bumper mode on, and records where it stops. */
    internal val borderFrontal = BorderFrontalRunner(this)
    fun previewBorderFrontal(shapeId: Long) = borderFrontal.previewBorderFrontal(shapeId)
    fun startBorderFrontal(shapeId: Long) = borderFrontal.startBorderFrontal(shapeId)
    fun borderPassEndVerdict(ok: Boolean) = borderFrontal.borderPassEndVerdict(ok)
    fun continueBorderToEdge() = borderFrontal.continueBorderToEdge()
    fun borderEdgeSeen() = borderFrontal.borderEdgeSeen()
    fun stopBorderFrontal(reason: String = tr("User stop", "Arrêt utilisateur")) = borderFrontal.stopBorderFrontal(reason)
    /** Pivot slides learned during mowings ([SlideField]): loaded and saved by [DifficultyJournal], read by the routes. */
    @Volatile internal var slideField = SlideField()
    // Collaborators whose data the init block below loads: declared before it (Kotlin initialization order).
    /** Difficulties met by the robot (contacts, slides, blockages, presumed obstacles): recording, learning of the slide field and route costs. */
    internal val difficulties = DifficultyJournal(this)
    fun closeManualContact() = difficulties.closeManualContact()
    fun dismissDifficulty(id: String, dismissed: Boolean = true) = difficulties.dismissDifficulty(id, dismissed)
    fun clearDifficulties() = difficulties.clearDifficulties()
    fun setAvoidPresumedObstacles(enabled: Boolean) = difficulties.setAvoidPresumedObstacles(enabled)
    fun setAvoidDifficultAreas(enabled: Boolean) = difficulties.setAvoidDifficultAreas(enabled)
    /** Obstacle photo: robot held still in front of a presumed obstacle while the camera page takes a picture, stored with the incident. */
    internal val obstaclePhotos = ObstaclePhotoRunner(this)
    fun setObstaclePhotoEnabled(enabled: Boolean) = obstaclePhotos.setObstaclePhotoEnabled(enabled)
    fun setObstaclePhotoCamera(camera: Int) = obstaclePhotos.setObstaclePhotoCamera(camera)
    fun obstaclePhotoCaptured(id: Long, jpeg: ByteArray, camera: Int = ObstaclePhotoUi.CAMERA_FRONT,
                              timing: ObstaclePhotoTiming = ObstaclePhotoTiming()) = obstaclePhotos.obstaclePhotoCaptured(id, jpeg, camera, timing)
    fun obstaclePhotoFailed(id: Long, reason: String) = obstaclePhotos.obstaclePhotoFailed(id, reason)
    /** Phone Wi-Fi lost or restored: logged (on 2026-10-14 the outage only showed up in `dumpsys wifi`). */
    private val phoneWifiListener: (String) -> Unit = { text -> event("phone_wifi", text, mapOf("wifiEnabled" to PhoneWifi.enabled(),
        "wifiConnected" to PhoneWifi.connected)) }

    init {
        PhoneWifi.listen(phoneWifiListener)
        event("app_start", tr("Diagnostics started", "Démarrage diagnostics"), mapOf("androidApi" to Build.VERSION.SDK_INT,
            "androidRelease" to Build.VERSION.RELEASE, "model" to Build.MODEL,
            "appVersion" to BuildConfig.VERSION_NAME, "appVersionCode" to BuildConfig.VERSION_CODE, "timeoutSeconds" to state.value.timeoutSeconds))
        refreshHistory()
        update { it.copy(obstacles = obstacleStore.load()) }
        obstaclePhotos.load()
        difficulties.load()
    }

    /** Measured manoeuvre ([ManoeuvreStats]), local tracking or gateway progress: `route_curve_stats`. */
    internal fun logManoeuvre(summary: ManoeuvreStats.Summary, source: String) {
        val m = summary.manoeuvre
        event("route_curve_stats", tr("Manoeuvre %s driven in %.1f s, largest deviation %.0f cm", "Manœuvre %s suivie en %.1f s, écart max %.0f cm")
            .format(m.kind.name, summary.durationS, summary.maxDeviationM * 100), mapOf("kind" to m.kind.name, "first" to m.first, "last" to m.last,
            "degrees" to m.degrees, "lengthM" to m.lengthM, "durationS" to summary.durationS, "medianSpeedMps" to summary.medianSpeedMps,
            "maxDeviationM" to summary.maxDeviationM, "source" to source))
    }
    internal fun event(kind: String, text: String, fields: Map<String, Any?> = emptyMap()) {
        taskHistory.noteLogEvent(kind, text, fields)
        log.append(kind, text, fields + mapOf("connectionId" to connectionId,
            "campaignId" to state.value.campaign.id, "caseId" to activeCase, "queueDepth" to queue.size,
            "bladeTestId" to blades.bladeTestId, "heightTestId" to blades.heightTestId))
        update { it.copy(events = (it.events + "${LocalTime.now()} $text").takeLast(150)) }
    }
    /**
     * Event written on the robot log by a satellite service (foreground link service): a STOP or a disconnection that
     * fails there must leave a trace, like every other safety path ([event]). Audit of 2026-10-30.
     */
    fun journal(kind: String, text: String, fields: Map<String, Any?> = emptyMap()) = event(kind, text, fields)
    /** Sensor and perception capture (ultrasound, vision streams, ZMQ perception listener) and camera commands: no motion command. */
    internal val sensorProbes = SensorProbeSession(this)
    fun startSensorProbe() = sensorProbes.startSensorProbe()
    fun setSensorProbeDebug(on: Boolean) = sensorProbes.setSensorProbeDebug(on)
    fun setSensorProbeZmq(on: Boolean) = sensorProbes.setSensorProbeZmq(on)
    fun stopSensorProbe() = sensorProbes.stopSensorProbe()
    fun sendCameraCommand(payload: ByteArray, label: String): Boolean = sensorProbes.sendCameraCommand(payload, label)
    fun cameraVideo(on: Boolean): Boolean = sensorProbes.cameraVideo(on)
    fun cameraRefresh(): Boolean = sensorProbes.cameraRefresh()
    fun headlamp(on: Boolean): Boolean = sensorProbes.headlamp(on)
    fun headlampRead(): Boolean = sensorProbes.headlampRead()
    fun cameraEvent(text: String, fields: Map<String, Any?> = emptyMap()) = sensorProbes.cameraEvent(text, fields)
    fun resetSensorProbe() = sensorProbes.resetSensorProbe()
    /** Current telemetry subscription: vision streams added while the sensor probe is running. */
    internal fun reportsCommand(keep: Boolean, periodMs: Int = 1000) =
        commands.reports(keep, periodMs = periodMs, vision = sensorProbe.isRunning)
    /**
     * Report period: 200 ms during a tracked movement (route, learning, tests), 1 s otherwise. The LUBA 2 (firmware
     * 1.30.31.19) stays at 1 Hz whatever the request (measured on 2026-10-20, see [Commands.reports]).
     */
    internal fun reportPeriodMs(): Int = if (state.value.robotRoute.running || state.value.teach.running || state.value.navTest.running ||
        state.value.silenceTest.running || state.value.driven?.paused == false) 200 else 1000

    internal fun status(text: String) { update { it.copy(status = text) }; event("status", text) }
    fun setTimeout(seconds: Int) { if (gatt == null) update { it.copy(timeoutSeconds = seconds.coerceIn(5, 30)) } }
    fun export(uri: Uri, archive: Boolean = false, anonymize: Boolean = true) {
        if (state.value.campaign.running) return
        log.export(uri, archive, anonymize) { result -> handler.post { status(result) } }
    }
    fun refreshHistory() { log.history { value -> handler.post { update { it.copy(history = value) } } } }
    /** Aggregate health of this launch for the Service screen (stop/failure counts, last link loss, preparation time). */
    fun eventHealth(done: (EventHealth) -> Unit) = log.health { result -> handler.post { done(result) } }
    fun runLocalChecks() {
        if (state.value.campaign.running) return
        val results = LocalChecks.run()
        results.forEach { event("local_check", it.title, mapOf("outcome" to it.outcome, "detail" to it.detail)) }
        update { it.copy(localResults = results) }
    }

    fun recordSimulationPreparation(detail: String, fields: Map<String, Any?>) = event("simulation_preparation", detail, fields)
    fun recordSimulationTransit(engine: MowingSimulation, state: SimState) = taskHistory.recordSimulationTransit(engine, state)

    fun recordMapPreview(preview: Preview) = taskHistory.recordMapPreview(preview)
    /** BLE map reading: requests, retries and end of the reading. */
    internal val mapReader = RobotMapReader(this)
    fun autoFetchMap(): Boolean = mapReader.autoFetch()
    fun fetchMap() = mapReader.fetch()
    /** Search for the robot: direct Bluetooth, through the gateway, automatic connection and reconnection. */
    internal val scanner = RobotScanner(this)
    fun scan(autoConnect: Boolean = false) = scanner.scan(autoConnect)
    fun connect(device: SeenRobot) {
        if (gatt != null) return
        if (GatewayConfig.read(getApplication()).role == GatewayRole.GATEWAY) {
            // The gateway holds the link itself (kept alive, shared with the pilot phone).
            scanner.stopScan()
            GatewayService.connectRobot(getApplication(), device.address, device.name)
            event("gateway_robot", tr("Robot handed over to the gateway", "Robot confié à la passerelle"), mapOf("name" to device.name, "address" to device.address))
            status(tr(
                "Gateway: Bluetooth connection to ${device.name}; link kept alive and reconnected automatically (status in Service → Wi-Fi gateway)",
                "Passerelle : connexion Bluetooth à ${device.name} ; liaison maintenue et reconnectée automatiquement (état dans Service → Passerelle Wi-Fi)",
            ))
            return
        }
        wantLink = true; unexpectedLoss = false; userDisconnected = false
        alerts.onConnect(device.address)
        scanner.stopScan()
        messages.onConnectReset()
        update { it.copy(teach = it.teach.copy(contactValidated = false)) }
        connectionId++; connectRequestedAt = SystemClock.elapsedRealtime()
        positionPrevious = 0L; devicePrevious = 0L; telemetryStats.forgetDriftOrigin()
        blufi = Blufi(); commands = Commands.forRobot(device.name); reducer = TelemetryReducer()
        bumperRest.reset(); liftGuard.reset(); motionWrittenAt = 0L
        if (sensorProbe.isRunning) stopSensorProbe()
        legs.forgetUploads(); remoteLegActive = false; gatewayOutageSince = 0L; update { it.copy(gatewayOutage = false) }
        watchdog = TelemetryWatchdog()
        blades.onConnectReset()
        lastTelemetry = 0L; closing = false; commandQueue.onConnectReset()
        persistence.selectRobotId(device.address)
        val survey = signalSurveys.switchRobot(device.address)
        update { persistence.restoredForRobot(it, device, survey) }
        stationReader = StationReader(state.value.robotMap.station)
        event("connect", tr("Connecting ${device.name} ${device.address}", "Connexion ${device.name} ${device.address}"))
        try {
            val gateway = GatewayConfig.read(getApplication())
            val factory = linkFactory
            gatt = if (factory != null) factory(device, linkListener)
                else if (gateway.role == GatewayRole.CLIENT && !scanner.gatewayFallback) GatewayLink.open(gateway, device.address, device.name, linkListener)
                else GattLink.open(getApplication(), adapter, device.address, linkListener)
            if (gatt == null) { status(tr("Bluetooth unavailable", "Bluetooth indisponible")); release(); return }
            update { it.copy(viaGateway = gatt is GatewayLink) }
            val transport = gatt?.description ?: tr("unknown link", "liaison inconnue")
            event("link_opened", tr("Link $transport", "Liaison $transport"), mapOf("transport" to transport))
            handshake = viewModelScope.launch { delay(15000); fail(handshakeTimeoutReason()) }
        } catch (error: Exception) { fail(tr("Connection: ${error.javaClass.simpleName}", "Connexion : ${error.javaClass.simpleName}")) }
    }

    /**
     * Connection timeout. Through a gateway that is still reachable (health received), it is the robot that does not
     * answer over Bluetooth (off, out of range): say so, rather than suggesting the gateway is down.
     */
    private fun handshakeTimeoutReason(): String {
        val reach = GatewayHealthStore.reach.value
        return if (gatt is GatewayLink && reach?.reachable == true && reach.fresh())
            tr("Robot not answering over Bluetooth (off or out of range of the gateway); gateway reachable",
                "Robot sans réponse en Bluetooth (éteint ou hors de portée de la passerelle) ; passerelle joignable")
        else tr("Connection / GATT discovery timeout", "Timeout connexion / découverte GATT")
    }
    internal fun dispatch(source: RobotLink, block: () -> Unit) { handler.post {
        if (source !== gatt) return@post
        try { block() } catch (error: Exception) {
            event("exception", tr("BLE callback exception", "Exception callback BLE"),
                mapOf("type" to error.javaClass.name, "message" to error.message, "stack" to error.stackTraceToString()))
            fail(tr("BLE: ${error.message ?: error.javaClass.simpleName}", "BLE : ${error.message ?: error.javaClass.simpleName}"))
        }
    } }
    internal val messages = RobotMessageDispatcher(this)
    private val linkListener = object : RobotLink.Listener {
        override fun onEvent(link: RobotLink, kind: String, text: String, fields: Map<String, Any?>) = dispatch(link) {
            event(kind, text, fields + mapOf("sinceConnectMs" to SystemClock.elapsedRealtime() - connectRequestedAt, "closing" to closing))
            alerts.gatewayEvent(kind, text)
            if (kind == "gateway_" + GatewayProtocol.OTA_BEGIN_EVENT) routes.gatewayUpdateAnnounced(text)
            // Wi-Fi cut during autonomous tracking: the link is resumed, the robot carries on alone.
            if (kind == "gateway_outage") { gatewayOutageSince = SystemClock.elapsedRealtime(); update { it.copy(gatewayOutage = true) } }
            if (kind == "gateway_resumed") {
                gatewayOutageSince = 0L; gatewayResumedAt = SystemClock.elapsedRealtime()
                // Reception resumed at a message start: the BluFi assembler from before the cut is discarded.
                blufi = Blufi(); watchdog.recordValidReport(SystemClock.elapsedRealtime())
                update { it.copy(gatewayOutage = false) }
                legs.linkResumed()
            }
        }
        override fun onLegFrame(link: RobotLink, type: Int, payload: ByteArray) = dispatch(link) { legs.onFrame(type, payload) }
        override fun onFailure(link: RobotLink, reason: String) = dispatch(link) {
            // Gateway being updated (writing, restart): unreachable for a few tens of seconds, no alert.
            if (link is GatewayLink && !closing && GatewayLink.gatewayUnreachable(reason) &&
                !routes.gatewayUpdating()) alerts.alertGatewayLost(reason)
            fail(reason)
        }
        override fun onDiscovering(link: RobotLink) = dispatch(link) { update { it.copy(connection = ConnectionState.Discovering) } }
        override fun onLost(link: RobotLink, code: Int, reason: String) = dispatch(link) {
                if (!closing && routes.gatewayUpdateRestart(link, code)) {
                    // Announced restart (update): the gateway has written the safety stop; not a failure.
                    unexpectedLoss = true
                    event("gateway_update_restart", tr("Gateway updating: link closed by it after stopping the robot",
                        "Passerelle en mise à jour : liaison fermée par elle après l'arrêt du robot"),
                        mapOf("code" to code, "reason" to reason, "resume" to (routes.gatewayUpdateResume?.isActive == true)))
                    status(if (routes.gatewayUpdateResume?.isActive == true) tr("Gateway update: robot stopped, mowing resumes when it is back",
                        "Mise à jour de la passerelle : robot arrêté, reprise de la tonte à son retour")
                        else tr("Gateway update: robot stopped, reconnecting when it is back", "Mise à jour de la passerelle : robot arrêté, reconnexion à son retour"))
                } else if (!closing) {
                    unexpectedLoss = true
                    if (link is GatewayLink && GatewayLink.gatewayDisconnected(code)) alerts.alertGatewayLost(reason.replaceFirstChar { it.uppercase() })
                    alerts.onLinkLost()
                    // Loss of the gateway (Wi-Fi), not of the robot's Bluetooth: on 2026-10-14, "BLE lost" misled the analysis.
                    val lost = if (link is GatewayLink && GatewayLink.gatewayDisconnected(code)) tr("Gateway lost", "Perte passerelle") else tr("BLE lost", "Perte BLE")
                    taskHistory.taskEvent(TaskEventType.LINK_LOST, "$lost: $reason", mapOf("code" to code))
                    alerts.alertRouteFailure(tr("$lost: return / resume interrupted", "$lost : retour / reprise interrompu"))
                    if (state.value.robotRoute.running || state.value.navTest.running || state.value.manualActive) {
                        alerts.alert(AlertKind.UNEXPECTED_STOP, Severity.CRITICAL, tr("$lost: physical STOP not guaranteed", "$lost : STOP physique non garanti"))
                    }
                    campaignFailure = tr("$lost unexpectedly ($code)", "$lost inattendue ($code)")
                    campaignFailure?.let { event("failure", it, mapOf("code" to code, "stopTransmitted" to false)) }
                    update { it.copy(interruptions = it.interruptions + 1) }
                    status(tr("FAILED — $reason, STOP not guaranteed", "FAILED — $reason, STOP non garanti"))
                }
                release()
        }
        override fun onReady(link: RobotLink, mtu: Int) = dispatch(link) {
            update { it.copy(mtu = mtu) }
            if (closing) return@dispatch
            handshake?.cancel(); handshake = null
            started = SystemClock.elapsedRealtime()
            watchdog.start(started)
            update { it.copy(connection = ConnectionState.WaitingTelemetry, ready = true) }
            reconnectTimer?.cancel(); reconnectTimer = null
            readyAt = SystemClock.elapsedRealtime()
            RobotLinkService.start(getApplication())?.let { failure ->
                event("link_service_failed", tr("Background link service not started: ${failure.message}", "Service de liaison en arrière-plan non démarré : ${failure.message}"))
            }
            event("connected", tr("GATT ready, MTU ${state.value.mtu}", "GATT prêt, MTU ${state.value.mtu}"))
            send(commands.sync(), "sync(2)")
            send(reportsCommand(false), "RPT_START")
            send(commands.errorQuery(), "ERROR_BASELINE")
            // Internal model code: tells the H versions (high cut) apart, asked again until answered (3 times at most).
            send(commands.productModel(), "PRODUCT_MODEL")
            periodic = viewModelScope.launch {
                var productAsks = 1
                var nextProduct = started + 10_000
                var nextSync = started + 5000
                var nextKeep = started + 8000
                var nextRssi = started + 5000
                var nextSummary = started + 5000
                var previousTick = started
                try {
                while (!closing && gatt != null) {
                    delay(250)
                    val now = SystemClock.elapsedRealtime()
                    linkCounters.maxLoopDelayMs = maxOf(linkCounters.maxLoopDelayMs, now - previousTick)
                    previousTick = now
                    val since = now - if (lastTelemetry == 0L) started else lastTelemetry
                    update { it.copy(ageMs = if (lastTelemetry == 0L) null else since,
                        telemetry = it.telemetry.copy(positionRate = reducer.rate(now))) }
                    if (!state.value.gatewayOutage && watchdog.expired(now, state.value.timeoutSeconds * 1000L)) {
                        fail(tr("FAILED — valid telemetry timeout", "FAILED — timeout télémétrie valide")); break
                    }
                    // Gateway Wi-Fi cut held (autonomous tracking, recharging): keep-alive suspended, resumed on reconnection.
                    val outage = state.value.gatewayOutage
                    if (!outage && now >= nextProduct && productAsks < 3 && reducer.value.productType == null) {
                        send(commands.productModel(), "PRODUCT_MODEL"); productAsks++; nextProduct = now + 10_000
                    }
                    if (!outage && now >= nextSync) { send(commands.sync(), "sync(2)"); nextSync = now + if (state.value.mapLoading) 1500 else 5000 }
                    if (!outage && now >= nextKeep) {
                        send(reportsCommand(lastTelemetry != 0L, periodMs = reportPeriodMs()), if (lastTelemetry != 0L) "RPT_KEEP" else "RPT_START"); nextKeep = now + 8000
                    }
                    if (!outage && now >= nextRssi) {
                        // Gateway: Redmi ↔ robot RSSI (phone mounted on it, constant); Wi-Fi round trip avoided while moving.
                        val gatewayMotion = state.value.viaGateway && (autonomousRunning() || needsScreen())
                        if (!gatewayMotion) commandQueue.queueRssi()
                        nextRssi = now + if (state.value.viaGateway) 30_000 else 5000
                    }
                    if (now >= nextSummary) { campaign.diagnosticSnapshot(now); nextSummary = now + 5000 }
                }
                } catch (error: CancellationException) { throw error }
                catch (error: Exception) {
                    fail(tr("BLE monitoring: ${error.message ?: error.javaClass.simpleName}", "Surveillance BLE : ${error.message ?: error.javaClass.simpleName}"))
                }
            }
        }
        override fun onWritten(link: RobotLink, code: Int) = dispatch(link) { commandQueue.onWritten(code) }
        override fun onRssi(link: RobotLink, rssi: Int, code: Int) = dispatch(link) { commandQueue.onRssi(rssi, code) }
        override fun onNotification(link: RobotLink, bytes: ByteArray) = messages.receive(link, bytes)
    }
    /** [periodic]: command re-sent at a fixed interval, not queued if the previous one is not yet written. */
    internal fun send(payload: ByteArray, label: String, nativeReturn: Boolean = false, periodic: Boolean = false) =
        commandQueue.send(payload, label, nativeReturn, periodic)
    fun pause() = routes.pause()
    fun stop() {
        routes.cancelLiftResume(tr("Manual STOP", "STOP manuel"))
        wantLink = false; userStopAt = SystemClock.elapsedRealtime(); reconnectTimer?.cancel(); reconnectTimer = null
        alerts.intentionalAlertStop()
        campaign.abortCampaign(tr("Manual STOP", "STOP manuel"))
        if (closing) return
        requestStop(true, tr("Manual STOP", "STOP manuel"), intentional=true)
    }
    /** Disconnection requested by the user: automatic reconnection through the gateway waits for a new manual search. */
    internal var userDisconnected = false
    internal var userStopAt = 0L // Last global STOP of the user (elapsed time): automatic resumes planned before it never run.
    fun retryGatewayLink() = scanner.retryGatewayLink()
    /**
     * Arms the trial of the connected model that is not validated ([fr.luba.poc.protocol.ModelTrial]): the three
     * unlocking tests only, for [fr.luba.poc.protocol.ModelTrial.DURATION_MS]. Returns the refusal, null once armed.
     */
    fun armModelTrial(): String? {
        val name = state.value.selected?.name
        if (!state.value.ready) return tr("Connect the robot first", "Connecter d'abord le robot")
        return try {
            val sensors = state.value.telemetry.sensorStatus
            val armed = ModelTrial.arm(name, SystemClock.elapsedRealtime(), sensors)
            event("model_trial_armed", tr("Model trial armed: command cutoff, low-speed joystick and blade test only",
                "Essai du modèle armé : coupure des commandes, joystick lent et essai des lames seulement"),
                mapOf("robotName" to name, "model" to RobotModel.detect(name).name, "firmware" to state.value.telemetry.firmware,
                    "durationMs" to ModelTrial.DURATION_MS, "maxLinear" to ModelTrial.MAX_LINEAR,
                    "maxAngular" to ModelTrial.MAX_ANGULAR, "untilMs" to armed.untilMs,
                    "sensorStatus" to sensors, "bumperRest" to armed.bumperRest))
            null
        } catch (error: IllegalArgumentException) { error.message }
    }

    /**
     * `sensor_status` seen by the safety guards: bumper slot at its resting value cleared, learnt on this connection on a
     * validated model ([fr.luba.poc.protocol.BumperRest], DumbyLuba#1), or kept by the armed trial of another model
     * ([fr.luba.poc.protocol.ModelTrial.sensors]). The raw value stays in the telemetry, the log and Service → Sensors.
     */
    internal fun guardSensors(sensors: Int?): Int? =
        BumperRest.guard(state.value.selected?.name, sensors, bumperRest.value, SystemClock.elapsedRealtime())

    /** Ends the model trial (button, disconnection); a running test stops through its own guards. */
    fun endModelTrial(reason: String) {
        val ended = ModelTrial.end() ?: return
        stopManual(tr("Model trial ended", "Essai du modèle terminé"))
        stopSilenceTest(tr("Model trial ended", "Essai du modèle terminé"))
        if (state.value.bladeTestActive) stopOwnedBladeTest(tr("Model trial ended", "Essai du modèle terminé"))
        event("model_trial_ended", reason, mapOf("robotName" to ended.robotName, "durationMs" to SystemClock.elapsedRealtime() - ended.sinceMs))
    }

    fun disconnect() {
        endModelTrial(tr("Disconnection", "Déconnexion"))
        userDisconnected = true
        routes.gatewayUpdateResume?.cancel(); routes.gatewayUpdateResume = null; routes.cancelLiftResume(tr("Disconnection", "Déconnexion"))
        wantLink = false; reconnectTimer?.cancel(); reconnectTimer = null
        alerts.intentionalAlertStop()
        campaign.abortCampaign(tr("User disconnection", "Déconnexion utilisateur"))
        scanner.stopScan()
        if (gatt == null || closing) return
        requestStop(true, tr("Disconnection requested", "Déconnexion demandée"), intentional=true)
    }

    /** Activities that require the operator on screen (hold, joystick): stopped in the background. */
    internal fun needsScreen(): Boolean {
        val s = state.value
        return s.manualActive || s.teach.running || s.bladeTestActive || s.campaign.running || s.silenceTest.running || s.borderFrontal.running ||
            (s.navTest.running && !navigation.navConfig.automatic)
    }
    /** Supervised automatic missions: continued in the background as long as the link keeps them. */
    internal fun autonomousRunning(): Boolean {
        val s = state.value
        return s.robotRoute.running || (s.navTest.running && navigation.navConfig.automatic)
    }
    fun background(keepConnection: Boolean = false) {
        event("lifecycle", tr("Application in the background", "Application hors premier plan"))
        scanner.stopScan()
        val keep = (keepConnection || RobotLinkService.active.value) && gatt != null && !closing && state.value.ready
        if (keep) {
            // Link kept by the foreground service: only hold-to-run activities stop.
            if (needsScreen()) {
                alerts.intentionalAlertStop()
                campaign.abortCampaign(tr("Application in the background", "Application hors premier plan"))
                requestStop(false, tr("Application in the background: hold-to-run activity stopped",
                    "Application hors premier plan : activité à maintien arrêtée"), intentional = true)
            } else if (autonomousRunning()) {
                event("lifecycle", tr("Automatic mission continued in the background; link kept by the service",
                    "Mission automatique poursuivie en arrière-plan ; liaison maintenue par le service"))
            }
            return
        }
        alerts.intentionalAlertStop()
        campaign.abortCampaign(tr("Application in the background", "Application hors premier plan"))
        // A relay connection may still be negotiating GATT when the screen turns off.
        // No trial can run before ready; leave its handshake alive in relay mode.
        if (gatt != null && !closing && (!keepConnection || state.value.ready)) {
            requestStop(!keepConnection, tr("Application in the background", "Application hors premier plan"), intentional=true)
        }
    }
    internal fun fail(reason: String) {
        if (closing) return
        unexpectedLoss = true
        alerts.onLinkLost()
        if (campaign.expectedFault(reason)) {
            event("expected_fault", tr("Expected stop on local injection", "Arrêt attendu sur injection locale"),
                mapOf("reason" to reason, "timeoutSeconds" to state.value.timeoutSeconds))
        } else {
            campaignFailure = reason
            update { it.copy(interruptions = it.interruptions + 1) }
            event("failure", reason)
        }
        requestStop(true, reason)
    }
    internal fun requestStop(close: Boolean, reason: String, intentional: Boolean = false, willAutoResume: Boolean = false) {
        if (commandQueue.stopQueued()) {
            // A shutdown must still close a link whose non-closing STOP is already queued or in flight.
            if (close && !closing) {
                commandQueue.closeAfterStop = true
                closing = true
                periodic?.cancel(); periodic = null
                update { it.copy(ready = false, connection = ConnectionState.Closing) }
                val stoppingGatt = gatt
                viewModelScope.launch {
                    delay(2000)
                    if (gatt === stoppingGatt && gatt != null && closing) release()
                }
            }
            commandQueue.pump(); return // Slot freed by a failed write: the queued STOP is written now.
        }
        taskHistory.taskEvent(TaskEventType.STOP, reason, mapOf("intentional" to intentional))
        // Stop on a terrain difficulty (blockage, wheel slip, lift, deviation…): recorded on the map.
        if (!intentional) DifficultyClassifier.fromReason(reason)?.let { difficulties.recordDifficulty(it, reason) }
        val external = state.value.robotRoute.running
        val activeOther = state.value.navTest.running || state.value.manualActive
        val routePhase = if (external) state.value.robotRoute.phase else null
        val bumperManualMode = (state.value.teach.running && safetyTests.manualMode) || navigation.navBumperMode || state.value.telemetry.robotState == 20
        val stopHeightMm = blades.holdHeightMm()
        navigation.navBumperMode = false
        confirmedHeading = null
        routes.cancelRobotRoute(reason)
        alerts.onRequestStop(intentional, external, activeOther, routePhase, reason, willAutoResume)
        recovery.cancelMoves(reason)
        preparationJob?.cancel(); preparationJob = null
        stopManual(reason, sendStop = false)
        safetyTests.abortSilenceTest(reason)
        val wasReady = state.value.ready
        stopReason = reason
        blades.cancelForStop(reason)
        val nativeMission = !external && state.value.telemetry.robotState in setOf(13, 14)
        val syncRecording = mapSync.abort(reason, failure = !intentional) // its record cancel goes in the stop sequence
        navigation.abandonNav(reason, userInitiated = intentional)
        safetyTests.finishObstacle("ABORTED", reason, sendStop = false)
        borderFrontal.finishBorder("ABORTED", reason, sendStop = false)
        stopRequestedAt = SystemClock.elapsedRealtime()
        liftGuard.commanded(0, stopRequestedAt)
        event("stop_request", reason, mapOf("linear" to 0, "angular" to 0, "ready" to wasReady))
        if (close) { periodic?.cancel(); periodic = null }
        handshake?.cancel(); handshake = null
        // Finish the fragmented message already in flight; never append the STOP protobuf to it.
        purgeQueuedCommands()
        commandQueue.closeAfterStop = close
        if (close) { closing = true; update { it.copy(ready = false, connection = ConnectionState.Closing) } }
        status(tr("$reason — zero-speed STOP requested", "$reason — STOP vitesse nulle demandé"))
        if (gatt == null || !wasReady) {
            status(tr("STOP not sent: GATT unavailable", "STOP non transmis : GATT indisponible"))
            if (close) release()
            return
        }
        commandQueue.enqueueStopSequence(bumperManualMode, external, nativeMission, syncRecording, stopHeightMm)
        val stoppingGatt = gatt
        if (close) viewModelScope.launch {
            delay(2000)
            if (gatt === stoppingGatt && gatt != null && closing) {
                status(tr("STOP not confirmed before closing — check that the robot has physically stopped", "STOP non confirmé avant fermeture — vérifier arrêt physique"))
                release()
            }
        }
        else {
            // The STOP ends the stream renewal; no automatic resume.
            update { it.copy(connection = ConnectionState.Receiving) }
        }
    }
    internal fun release() {
        // Link lost while a mowing is recharging: resume on its own once the link is back ([DockResume]).
        val dockResume = unexpectedLoss && (state.value.viaGateway || routes.dockResumeAnyLink) &&
            DockResume.wanted(routes.rechargeCycle, state.value.robotRoute.running, routes.routeCheckpoint != null)
        val resumeEngine = routes.checkpointEngine
        safetyTests.abortSilenceTest(tr("Link closed", "Liaison fermée"))
        routes.cancelRobotRoute(tr("Link closed", "Liaison fermée"))
        if (dockResume && resumeEngine != null) routes.planDockResume(resumeEngine, tr("Link closed", "Liaison fermée"))
        preparationJob?.cancel(); preparationJob = null
        stopManual(tr("Link closed", "Liaison fermée"), sendStop = false)
        mapReader.cancel()
        periodic?.cancel(); handshake?.cancel()
        periodic = null; handshake = null
        commandQueue.clearOnRelease()
        val old = gatt; gatt = null
        try { old?.close() } catch (_: Exception) { /* previous link already closed */ }
        closing = false
        update { it.copy(connection = ConnectionState.Disconnected, ready = false, viaGateway = false, rssi = null, telemetry = it.telemetry.copy(positionRate = 0.0)) }
        blades.cancelOnRelease()
        navigation.abandonNav(tr("Link closed", "Liaison fermée"))
        safetyTests.finishObstacle("ABORTED", tr("Link closed", "Liaison fermée"), sendStop = false)
        borderFrontal.finishBorder("ABORTED", tr("Link closed", "Liaison fermée"), sendStop = false)
        event("disconnect", tr("GATT closed; no command resumed after a failure", "GATT fermé ; aucune commande reprise après panne"), mapOf("reason" to stopReason))
        val lost = unexpectedLoss; unexpectedLoss = false
        if (lost && wantLink && !state.value.campaign.running && !campaign.failureExpected && scheduleReconnect()) return
        wantLink = false
        RobotLinkService.stop(getApplication())?.let { failure ->
            event("link_service_failed", tr("Background link service not stopped: ${failure.message}", "Service de liaison en arrière-plan non arrêté : ${failure.message}"))
        }
    }
    /** Tries to restore the link alone (telemetry); no mission or command is resumed. */
    private fun scheduleReconnect(): Boolean {
        val device = state.value.selected ?: return false
        val now = SystemClock.elapsedRealtime()
        // Counter reset only if the previous link stayed ready for more than a minute.
        if (readyAt > reconnectMark && now - readyAt > 60_000) reconnectAttempts = 0
        reconnectMark = now
        if (reconnectAttempts >= MAX_RECONNECTS) {
            status(tr("Link lost: automatic reconnection abandoned after $MAX_RECONNECTS attempts",
                "Liaison perdue : reconnexion automatique abandonnée après $MAX_RECONNECTS essais"))
            return false
        }
        val attempt = ++reconnectAttempts
        val wait = 2000L * attempt
        status(tr("Link lost — automatic reconnection $attempt/$MAX_RECONNECTS in ${wait / 1000} s; no command resumed",
            "Liaison perdue — reconnexion automatique $attempt/$MAX_RECONNECTS dans ${wait / 1000} s ; aucune commande reprise"))
        reconnectTimer?.cancel()
        reconnectTimer = viewModelScope.launch {
            delay(wait)
            if (gatt == null && wantLink && !closing) {
                event("reconnect", tr("Automatic reconnection $attempt", "Reconnexion automatique $attempt"), mapOf("attempt" to attempt))
                connect(device)
            }
        }
        return true
    }

    /** Drops the queued commands, except the rest of the message being written and the stop sequence ([StopSequence]). */
    internal fun purgeQueuedCommands() = commandQueue.purgeQueuedCommands()

    internal class NavAbort(val motif: String) : Exception(motif)

    /** Route preview from the received position, without any motor command. */
    fun previewNavTest(radius: Double, tonte: Boolean = false) = navigation.previewNavTest(radius, tonte)

    fun setTrajectorySpeed(percent: Int) {
        require(percent in 10..100)
        update { it.copy(trajectorySpeedPercent = percent) }
        persistence.saveTrajectorySpeed(percent)
        event("trajectory_speed", tr("Speed changed without automatic resume", "Vitesse modifiée sans reprise automatique"),
            mapOf("percent" to percent, "linearRaw" to PathFollower.linearFor(percent), "angularLimitRaw" to PathFollower.angularLimit(percent)))
    }

    /** Local map data edited by the user: corrections, recordings by driving, saved obstacles ([LocalMapEdits]). */
    internal val mapEdits = LocalMapEdits(this)
    fun saveMapCorrections(corrections: List<MapCorrection>): Boolean = mapEdits.saveMapCorrections(corrections)
    fun startDrivenRecording(kind: DrivenKind): Boolean = mapEdits.startDrivenRecording(kind)
    fun pauseDrivenRecording(paused: Boolean) = mapEdits.pauseDrivenRecording(paused)
    fun eraseDrivenRecording(meters: Double = 1.0) = mapEdits.eraseDrivenRecording(meters)
    fun drivenOutcome(): DrivenOutcome? = mapEdits.drivenOutcome()
    fun cancelDrivenRecording(reason: String = tr("Recording cancelled", "Enregistrement annulé")) = mapEdits.cancelDrivenRecording(reason)
    fun saveDrivenRecording(correction: MapCorrection): Boolean = mapEdits.saveDrivenRecording(correction)
    fun saveObstacle(obstacle: LocalObstacle) = mapEdits.saveObstacle(obstacle)
    fun deleteObstacle(id: String) = mapEdits.deleteObstacle(id)
    fun dismissPresumedObstacle(id: String) = mapEdits.dismissPresumedObstacle(id)
    fun addObstacleIncident(id: String, incident: ObstacleIncident) = mapEdits.addObstacleIncident(id, incident)
    fun dismissTeachProposal() = mapEdits.dismissTeachProposal()
    fun proposeObstacleAhead() = mapEdits.proposeObstacleAhead()

    // ---------------------------------------------------------------- sync with the Mammotion map

    /** Sync of the local corrections into the Mammotion map held by the robot ([MapSyncLink]). */
    val mapSync: MapSyncRunner by lazy { MapSyncRunner(MapSyncLink(this), viewModelScope) }

    /** Current differences between the robot map and the corrected map, traces checked (computed off the main thread). */
    suspend fun mapSyncDifferences(): List<SyncItem> = MapSyncLink(this).differences()

    /** Reason why the sync cannot start now, null if it can. */
    fun mapSyncRefusal(): String? = MapSyncLink(this).refusal()

    override fun onCleared() {
        // Continuous map: latest measurements (under 30 s) written before the end; the background writer stops with the model.
        signalSurveys.saveOnClose()
        PhoneWifi.unlisten(phoneWifiListener)
        scanner.stopScan(); release(); log.close(); super.onCleared()
    }
    companion object {
        val SERVICE: UUID = UUID.fromString("0000ffff-0000-1000-8000-00805f9b34fb")
        val WRITE: UUID = UUID.fromString("0000ff01-0000-1000-8000-00805f9b34fb")
        val NOTIFY: UUID = UUID.fromString("0000ff02-0000-1000-8000-00805f9b34fb")
        val CCC: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        /** Maximum distance to the approach point for handing docking over to the Mammotion return. */
        const val NATIVE_HANDOFF_APPROACH_M = OrphanDock.APPROACH_M
        /** Outside working hours, the robot is brought back only if it is farther than this from the base (m). */
        const val WORK_WINDOW_OUTSIDE_M = 1.0
        /** After a stop requested during autonomous tracking, how long a dropped Wi-Fi link is still re-established to deliver the order. */
        const val ABORT_HOLD_MS = 60_000L
    }
}

package fr.luba.poc.auth
import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fr.luba.poc.Clock
import fr.luba.poc.EventLog
import fr.luba.poc.camera.CameraCredentials
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.*
import fr.luba.poc.proto.LubaMsgProto.LubaMsg
import fr.luba.poc.proto.LubaMsgProto.MsgDevice
import fr.luba.poc.protocol.Commands
import fr.luba.poc.protocol.RobotErrorCatalog
import fr.luba.poc.protocol.RobotErrorMonitor
import fr.luba.poc.protocol.RobotErrorResponse
import fr.luba.poc.protocol.Telemetry
import fr.luba.poc.protocol.TelemetryReducer
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** Cloud a robot is bound to: Mammotion's own IoT cloud, or the older Aliyun cloud of the robots sold before 2025 ([AliyunCloud]). */
enum class CloudKind { MAMMOTION, ALIYUN }
data class CloudRobot(val name:String,val id:String,val productKey:String,val cloud:CloudKind=CloudKind.MAMMOTION)
/** Camera (debug): Agora credentials of the selected robot; [session] changes with each new token. */
enum class CameraCommand(val label:String){VIDEO_ON("vi_switch=1"),VIDEO_OFF("vi_switch=0"),REFRESH("refresh_fpv"),HEARTBEAT("ble_sync(3)")}
data class CameraCloudUi(val busy: Boolean = false, val status: String = tr("Camera stopped", "Caméra arrêtée"), val credentials: CameraCredentials? = null,
    val robot: CloudRobot? = null, val session: Long = 0, val lastCommand: String = "",
    /** Current token requested with the right camera (uid 2): without it, the robot only publishes the front camera. */
    val bothFront: Boolean = false)
data class CloudUi(val accountSaved: Boolean = false, val accountEmail: String = "", val telemetry: Telemetry = Telemetry(), val selected: CloudRobot? = null,
    val lastKnown: LastKnownPosition? = null, val positionSaveError: Boolean = false, val connected: Boolean = false, val busy: Boolean = false,
    val status: String = tr("Account not connected", "Compte non connecté"), val robots: List<CloudRobot> = emptyList(), val map: RobotMap = RobotMap(),
    val events: List<String> = emptyList(),
    /** Details read through the account (read-only): state, maintenance, task, RTK, network, versions. */
    val details: RobotDetails = RobotDetails(), val workRecords: List<WorkRecord> = emptyList(), val firmwareCheck: FirmwareCheck? = null,
    val accountReadAt: Long? = null, val accountReadErrors: List<String> = emptyList(), val camera: CameraCloudUi = CameraCloudUi(),
    /** Native return to base requested through the account (without BLE) and firmware update started from the app. */
    val nativeReturn: CloudReturnUi = CloudReturnUi(), val firmwareUpdate: FirmwareUpdateUi = FirmwareUpdateUi(),
    /** Firmware updates offered (setting kept across sessions): off, the available version is shown without a start. */
    val firmwareOffers: Boolean = true)
/** Failure message meant for the user (displayed as is). */
class CloudActionException(message:String):Exception(message)
/**
 * [api], [accountStore], [aliyun] and [mqttConnector] (account MQTT connection, [MqttSubscriber] by default) are replaced only
 * by the JVM tests: cloud simulated on a local port and fabricated MQTT events.
 */
class CloudViewModel internal constructor(app: Application, internal val api: MammotionCloud, private val accountStore: AccountStore,
    /** Local mode ([AccountMode]): no request reaches the Mammotion cloud. */
    internal val localOnly: () -> Boolean = { AccountMode.localOnly },
    /** Older Aliyun cloud, reached when the device page lists no robot. */
    private val aliyun: AliyunCloud = AliyunCloud(api, app),
    private val mqttConnector: ((CloudRobot, Boolean) -> MqttLink)? = null) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, MammotionCloud(SessionStore(app)), AccountStore(app))
    private val restoredAccount = accountStore.read()
    init { api.savedAccount = accountStore::read }
    private val positionStore = LastKnownPositionStore(app.filesDir)
    private val cache = MapCache(app)
    private val preferences = app.getSharedPreferences("mammotion_map_selection", Context.MODE_PRIVATE)
    private val restoredSession = !localOnly() && api.connected()
    // Kept apart from the account preferences, cleared at sign-out: the choice holds for every session.
    private val firmwarePreferences = app.getSharedPreferences("firmware_offers", Context.MODE_PRIVATE)
    internal fun firmwareOffers() = firmwarePreferences.getBoolean(FIRMWARE_OFFER_KEY, true)
    private val mutable = MutableStateFlow(CloudUi(
        firmwareOffers = firmwareOffers(), accountSaved = restoredAccount != null, accountEmail = restoredAccount?.email.orEmpty(),
        lastKnown = if (localOnly()) null else preferences.getString("robot", null)?.let(positionStore::read), connected = restoredSession,
        map = if (restoredSession) preferences.getString("robot", null)?.let { cache.read(it) } ?: RobotMap() else RobotMap(),
        status = when {
            localOnly() -> AccountMode.message
            restoredSession -> tr("Secure session kept · refresh the robots", "Session sécurisée conservée · actualiser les robots")
            else -> tr("Account not connected", "Compte non connecté")
        },
    ))
    val state = mutable.asStateFlow()
    internal val handler = Handler(Looper.getMainLooper())
    internal val log = EventLog(app, "cloud") { message -> handler.post { mutable.value = mutable.value.copy(status = message) } }
    private var job: Job? = null
    private val cameraController = CloudCameraController(this)
    private val trackers = CloudActionTrackers(this)
    internal fun updateUi(block: (CloudUi) -> CloudUi) { mutable.value = block(mutable.value) }
    internal suspend fun cancelWorkJob() { job?.cancelAndJoin() }
    internal fun createAbsorber(robot: CloudRobot): Absorber = Absorber(robot)
    init {
        aliyun.onStep = { step -> event("aliyun_step", tr("Aliyun cloud request ${step.endpoint}", "Requête cloud Aliyun ${step.endpoint}"), step.fields) }
        // 429 of the Aliyun gateway: cloud commands banned, the action ends on the reason (work).
        aliyun.onRateLimited = { banMs -> event("aliyun_rate_limited", tr("Aliyun cloud: too many requests", "Cloud Aliyun : trop de requêtes"), mapOf("banMs" to banMs)) }
    }
    private fun status(s: String) {
        handler.post { if (log.healthy) log.append("cloud_status", s) }
        mutable.value = mutable.value.copy(status = s, events = (mutable.value.events + s).takeLast(100))
    }
    private fun work(action: suspend () -> Unit) {
        if (localOnly()) { status(AccountMode.message); return }
        if (mutable.value.busy) return
        // A tracking (return, update) already holds the account MQTT connection and relays the state.
        if (trackers.following()) return
        job = viewModelScope.launch {
            mutable.value = mutable.value.copy(busy = true)
            try { withContext(Dispatchers.IO) { action() } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status(tr("Cloud failure: ", "Échec cloud : ") + workErrorMessage(e)) }
            finally { mutable.value = mutable.value.copy(busy = false, connected = api.connected()) }
        }
    }
    private fun workErrorMessage(e: Exception): String = when (e) {
        is AliyunRateLimitedException -> e.message.orEmpty()
        is MqttRefusedException -> "MQTT code ${e.reasonCode}"
        is UnknownHostException, is ConnectException, is SocketTimeoutException, is NoRouteToHostException ->
            tr("network unavailable (${e.javaClass.simpleName})", "réseau indisponible (${e.javaClass.simpleName})")
        else -> e.message?.takeIf { it.startsWith("Mammotion") || it.startsWith("Aliyun") || it in WORK_LOCALIZED_MESSAGES }
            ?: e.javaClass.simpleName
    }
    fun requestCamera(bothFront: Boolean = false) = cameraController.requestCamera(bothFront)
    fun cameraStatus(text: String) = cameraController.cameraStatus(text)
    fun stopCamera() = cameraController.stopCamera()
    fun cloudCameraCommand(kind: CameraCommand) = cameraController.cloudCameraCommand(kind)
    fun cameraCommandSent(text: String) = cameraController.cameraCommandSent(text)
    fun savedAccount(): SavedAccount? = accountStore.read()
    fun login(email: String, password: String, rememberAccount: Boolean = true) = work {
        status(tr("Signing in to the account…", "Connexion au compte…"))
        api.login(email, password)
        if (rememberAccount) accountStore.save(SavedAccount(email, password)) else accountStore.clear()
        mutable.value = mutable.value.copy(accountSaved = rememberAccount, accountEmail = email.trim())
        status(
            if (rememberAccount) tr("Account saved encrypted; fetching the robots…", "Compte sauvegardé de façon chiffrée ; récupération des robots…")
            else tr("Account connected; fetching the robots…", "Compte connecté ; récupération des robots…"),
        )
        loadRobots()
    }
    fun refresh() = work { loadRobots() }
    /** Commands for [robot]: account number and navigation receiver of its model (name and product key). */
    internal fun commandsFor(robot: CloudRobot) = Commands.forRobot(robot.name, robot.productKey, api.userAccount())
    internal fun loadRobots() {
        // Device page logged (IoT domain, HTTP and API codes, total, records), refused or not: DumbyLuba#3.
        val page = try { api.devicePage() } catch (e: CloudResponseException) {
            event("cloud_device_page", tr("Account device page refused", "Page des appareils du compte refusée"), e.fields); throw e }
        event(
            "cloud_device_page",
            tr("Account device page: ${page.records.length()} device(s)", "Page des appareils du compte : ${page.records.length()} appareil(s)"),
            page.fields,
        )
        val a = page.records
        val robotsRaw = (0 until a.length()).map { a.getJSONObject(it) }
            .map { CloudRobot(it.getString("deviceName"), it.getString("iotId"), it.getString("productKey")) }
        val found = CloudRobotFilter.split(robotsRaw)
        // Devices left out, anonymous (product key and short name prefix) for the diagnostics export: DumbyLuba#3.
        found.skipped.forEach { event("cloud_device_skipped", tr("Account device not recognized as a mower", "Appareil du compte non reconnu comme tondeuse"), it.fields) }
        val (robots, status) = if (found.total > 0) found.robots to found.status else olderCloud(found)
        val selected = robots.firstOrNull { it.id == preferences.getString("robot", null) } ?: robots.firstOrNull()
        // Another robot selected: its state and firmware check are read again, never those of the previous robot.
        val same = selected?.id == mutable.value.selected?.id
        mutable.value = mutable.value.copy(robots = robots, selected = selected, telemetry = Telemetry(),
            details = if (same) mutable.value.details else RobotDetails(), firmwareCheck = if (same) mutable.value.firmwareCheck else null,
            connected = true, map = selected?.let { cache.read(it.id) } ?: RobotMap(), lastKnown = selected?.let { positionStore.read(it.id) })
        status(status)
    }
    /**
     * Empty device page: the account's owned devices (read-only `device/list`, logged anonymously) tell whether a
     * robot is bound to the older Aliyun cloud, then the robots of that cloud are read ([AliyunCloud], DumbyLuba#3).
     */
    private fun olderCloud(found:CloudRobotFilter.Result):Pair<List<CloudRobot>,String> {
        val missing=ownedMissing(found)
        val aliyunFound=try { CloudRobotFilter.split(aliyun.robots()) } catch(e:CancellationException) { throw e } catch(e:Exception) {
            event("aliyun_devices",tr("Aliyun cloud not reached: ${failure(e)}", "Cloud Aliyun non joint : ${failure(e)}"),
                (e as? CloudResponseException)?.fields ?: mapOf("error" to e.javaClass.simpleName))
            return emptyList<CloudRobot>() to (missing?.let { CloudOwnedDevices.status(found,it,failure(e)) } ?: found.status)
        }
        event("aliyun_devices",tr("Aliyun cloud: ${aliyunFound.robots.size} robot(s)", "Cloud Aliyun : ${aliyunFound.robots.size} robot(s)"),
            mapOf("devices" to aliyunFound.total,"robots" to aliyunFound.robots.size,"productKeyPrefixes" to aliyunFound.robots.map { it.productKey.take(2) }.distinct().sorted()))
        aliyunFound.skipped.forEach { event("cloud_device_skipped",tr("Account device not recognized as a mower", "Appareil du compte non reconnu comme tondeuse"),it.fields) }
        if(aliyunFound.robots.isNotEmpty()) return aliyunFound.robots to CloudOwnedDevices.aliyunStatus(aliyunFound.robots.size)
        return emptyList<CloudRobot>() to (missing?.let { CloudOwnedDevices.status(found,it,null) } ?: found.status)
    }
    /** Owned robots missing from the device page, logged anonymously; null when the owned devices could not be read (logged). */
    private fun ownedMissing(found:CloudRobotFilter.Result):List<CloudOwnedDevices.Owned>? {
        val owned=try { CloudOwnedDevices.parse(api.ownedDevices()) } catch(e:CancellationException) { throw e } catch(e:Exception) {
            event("cloud_device_list",tr("Owned devices not read: ${failure(e)}", "Appareils possédés non lus : ${failure(e)}"),
                (e as? CloudResponseException)?.fields ?: mapOf("endpoint" to MammotionCloud.DEVICE_LIST,"error" to e.javaClass.simpleName))
            return null
        }
        val missing=CloudOwnedDevices.missingRobots(owned,found.robots)
        event("cloud_device_list", tr("Owned devices: ${owned.size}, ${missing.size} robot(s) missing from the device page",
            "Appareils possédés : ${owned.size}, ${missing.size} robot(s) absent(s) de la page des appareils"), CloudOwnedDevices.fields(owned, missing))
        return missing
    }
    /**
     * Signs out. A tracking through the account (native return, firmware update) ends with it: left running, it kept
     * reading with the old session and showed itself active again, refusing every sign-in for its 10 to 30 min.
     */
    fun logout() {
        job?.cancel(); trackers.cancelFollow(); api.logout(); aliyun.clear(); preferences.edit { clear() }
        val saved = accountStore.read()
        mutable.value = CloudUi(firmwareOffers = firmwareOffers(), accountSaved = saved != null, accountEmail = saved?.email.orEmpty())
        status(tr("Session deleted", "Session supprimée"))
    }
    /**
     * Entering local mode: camera stopped and session deleted (the saved credentials are kept for a later return to
     * the account). Refused while a native return or a firmware update is followed: false.
     */
    fun enterLocalMode(): Boolean {
        if (trackers.following()) return false
        stopCamera(); logout(); status(AccountMode.message); return true
    }
    /** Leaving local mode: the account can be signed in again (Me → Mammotion account). */
    fun leaveLocalMode() { status(tr("Account not connected", "Compte non connecté")) }
    fun forgetAccount() { accountStore.clear(); logout(); status(tr("Saved account and session deleted", "Compte et session sauvegardés supprimés")) }
    fun refreshPosition() = work { if (mutable.value.robots.isEmpty()) loadRobots(); mutable.value.selected?.let { read(it, false) } }
    fun fetch(robot: CloudRobot) = work { read(robot, true) }
    /**
     * Full read-only account reading: mowing history and firmware (HTTP), then robot state, maintenance and
     * RTK base (MQTT protobuf reports).
     */
    fun refreshAccount() = work { readAccount(automatic = false) }
    /**
     * Reading on opening the account screen. On the Aliyun cloud, whose command budget is small ([AliyunRateLimit]),
     * not again within [ALIYUN_AUTOMATIC_READ_MS] of the last account reading: the robot panel reads it on request.
     */
    fun openAccount() = work { readAccount(automatic = true) }
    private suspend fun readAccount(automatic: Boolean) {
        if (mutable.value.robots.isEmpty()) loadRobots()
        val robot = mutable.value.selected ?: return
        val lastRead = mutable.value.accountReadAt
        if (automatic && robot.cloud == CloudKind.ALIYUN && lastRead != null && Clock.now() - lastRead < ALIYUN_AUTOMATIC_READ_MS) return
        val errors = mutableListOf<String>()
        status(tr("Reading the account · ${robot.name}", "Lecture du compte · ${robot.name}"))
        runCatching { AccountJson.workRecords(api.workReports(robot.name)) }
            .onSuccess { mutable.value = mutable.value.copy(workRecords = it) }
            .onFailure { if (it is CancellationException) throw it; errors += tr("History: ${failure(it)}", "Historique : ${failure(it)}") }
        runCatching { AccountJson.firmware(api.firmwareCheck(robot.id), robot.id) }
            .onSuccess { mutable.value = mutable.value.copy(firmwareCheck = it) }
            .onFailure { if (it is CancellationException) throw it; errors += tr("Firmware: ${failure(it)}", "Firmware : ${failure(it)}") }
        mutable.value = mutable.value.copy(accountReadErrors = errors, accountReadAt = Clock.now())
        read(robot, false)
    }
    internal fun failure(e: Throwable): String = when (e) {
        is CloudResponseException -> "code ${e.code}" + (if (e.endpoint.isEmpty()) "" else " (${e.endpoint})")
        is MqttRefusedException -> "MQTT code ${e.reasonCode}"
        is CloudActionException, is AliyunRateLimitedException -> e.message.orEmpty()
        else -> e.message?.takeIf {
            it.startsWith("Mammotion") || it.startsWith("Aliyun") || it.startsWith("MQTT") || it.startsWith("Broker")
        } ?: e.javaClass.simpleName
    }
    private suspend fun read(robot: CloudRobot, readMap: Boolean) {
        preferences.edit { putString("robot", robot.id) }
        val sameRobot = mutable.value.selected?.id == robot.id
        mutable.value = mutable.value.copy(selected = robot, telemetry = if (sameRobot) mutable.value.telemetry else Telemetry(),
            details = if (sameRobot) mutable.value.details else RobotDetails(),
            workRecords = if (sameRobot) mutable.value.workRecords else emptyList(),
            firmwareCheck = if (sameRobot) mutable.value.firmwareCheck else null,
            map = if (readMap) cache.read(robot.id) ?: RobotMap() else mutable.value.map,
            lastKnown = positionStore.read(robot.id), positionSaveError = false)
        val absorber = Absorber(robot)
        // Aliyun ban or budget used up: the reading ends on the reason before connecting.
        if (robot.cloud == CloudKind.ALIYUN) aliyun.requireCommandsAllowed()
        status(tr("Secure MQTT connection · ${robot.name}", "Connexion MQTT sécurisée · ${robot.name}"))
        var requestedAt = Long.MAX_VALUE
        val link = connectMqtt(robot)
        try {
            // The element timeouts count only the wait for the robot, not the wait for a command's turn (Aliyun pace).
            val clock = ReadingClock(); val commands = commandsFor(robot)
            val transfer = MapTransfer(3, cache.read(robot.id)?.station, requestTimeoutMs = 10_000, frameTimeoutMs = 8_000, maxAttempts = 3, clock = clock::now)
            var completedAt: Long? = null
            if (readMap) mutable.value = mutable.value.copy(map = RobotMap(source = tr("Cloud read of ${robot.name}…", "Lecture cloud de ${robot.name}…")))
            suspend fun send(bytes: ByteArray) = clock.excluding { invokeCommand(robot, bytes, navReceiver = commands.navReceiver) }
            send(commands.sync(syncType = 3)); send(commands.reports(false, account = true)); if (readMap) send(commands.mapHashes())
            requestedAt = Clock.now()
            fun notices() { transfer.notices().forEach { n -> handler.post { if (log.healthy) log.append(n.kind, n.detail, n.fields) } } }
            withTimeout(if (readMap) CLOUD_MAP_TIMEOUT_MS else 15000L) {
                val keepAliveMs = keepAliveMs(robot)
                var nextKeep = Clock.now() + (keepAliveMs ?: 0)
                while (true) {
                    // Map reading: 1 s steps so that an element that stops answering is asked again (MapTransfer.tick).
                    val event = withTimeoutOrNull(if (readMap) 1000L else 5000L) { link.events.receive() }
                    if (readMap && completedAt == null) {
                        transfer.tick(commands).forEach { send(it) }
                        notices()
                        if (transfer.finished && !transfer.snapshot().complete) {
                            val map = transfer.snapshot().copy(source = "Cloud ${robot.name} · ${transfer.snapshot().source}")
                            mutable.value = mutable.value.copy(map = map)
                            val missingMsg = tr(
                                "Cloud map incomplete: ${transfer.missing} element(s) not read (${map.source}), planning disabled",
                                "Carte cloud incomplète : ${transfer.missing} élément(s) non lu(s) (${map.source}), calcul désactivé",
                            )
                            status(transfer.failure?.let { tr("Cloud map not read: $it", "Carte cloud non lue : $it") } ?: missingMsg)
                            break
                        }
                    }
                    if (event == null) {
                        if (completedAt?.let { Clock.now() - it >= 10000 } == true) break
                        if (keepAliveMs != null && Clock.now() >= nextKeep) {
                            send(commands.sync(syncType = 3))
                            send(commands.reports(true, account = true))
                            nextKeep = Clock.now() + keepAliveMs
                        }
                        continue
                    }
                    val bytes = (event as? CloudEvent.Proto)?.bytes ?: continue
                    val message = LubaMsg.parseFrom(bytes)
                    absorber.accept(message)
                    logCloudMapRx(bytes.size, message)
                    if (!readMap) {
                        // Reading: recent position and device report (battery, charging contact).
                        if (positionSince(absorber.telemetry.value, requestedAt) && deviceSince(absorber.telemetry.value, requestedAt)) {
                            status(tr("API position and battery received · ${robot.name}", "Position et batterie API reçues · ${robot.name}"))
                            break
                        }
                        continue
                    }
                    val replies = transfer.accept(message, commands); replies.forEach { send(it) }; notices()
                    if (replies.isEmpty() && completedAt == null) continue
                    val map = transfer.snapshot().copy(source = "Cloud ${robot.name} · ${transfer.snapshot().source}")
                    mutable.value = mutable.value.copy(map = map)
                    status(tr("Map: ${transfer.read}/${transfer.announced ?: "?"} elements read", "Carte : ${transfer.read}/${transfer.announced ?: "?"} éléments lus"))
                    if (map.complete) {
                        cache.save(robot.id, map); preferences.edit { putString("robot", robot.id) }
                        status(if (map.station?.entryHeadingDegrees != null) tr("Cloud map and base received", "Carte et base cloud reçues")
                            else tr("Map received · base axis waiting for the robot to charge", "Carte reçue · axe de base en attente du robot en recharge"))
                        if (completedAt == null) completedAt = Clock.now()
                        if (map.station?.entryHeadingDegrees != null || completedAt?.let { Clock.now() - it >= 10000 } == true) break
                    }
                }
            }
        } catch (e: TimeoutCancellationException) { reportReadTimeout(robot, readMap, absorber, requestedAt) } finally { link.close() }
    }
    private fun logCloudMapRx(byteCount: Int, message: LubaMsg) {
        val navFields = if (message.hasNav()) message.nav.allFields.keys.map { it.name } else emptyList<String>()
        val mapNav = if (message.hasNav() && (message.nav.hasToappGethashAck() || message.nav.hasToappGetCommondataAck())) message.nav.toString() else null
        // Drawing frames: identifiers only, never the SVG content.
        val svg = if (message.hasNav() && message.nav.hasToappSvgMsg()) {
            message.nav.toappSvgMsg.let { mapOf("dataHash" to it.dataHash, "paternalHashA" to it.paternalHashA, "frame" to it.currentFrame,
                "totalFrames" to it.totalFrame, "subCmd" to it.subCmd, "type" to it.type, "result" to it.result) }
        } else null
        handler.post { log.append("cloud_map_rx", tr("Cloud protobuf received", "Protobuf cloud reçu"),
            mapOf("bytes" to byteCount, "msgType" to message.msgtypeValue, "navFields" to navFields, "mapNav" to mapNav, "svg" to svg)) }
    }
    private fun reportReadTimeout(robot: CloudRobot, readMap: Boolean, absorber: Absorber, requestedAt: Long) {
        val blocked = if (robot.cloud == CloudKind.ALIYUN) aliyun.blockedMs() else 0
        status(when {
            blocked > 0 -> tr("Aliyun cloud: too many requests, read again in ${AliyunRateLimit.duration(blocked)}",
                "Cloud Aliyun : trop de requêtes, relire dans ${AliyunRateLimit.duration(blocked)}")
            readMap -> tr("Cloud map incomplete: ${CLOUD_MAP_TIMEOUT_MS / 1000} s timeout, planning disabled",
                "Carte cloud incomplète : timeout ${CLOUD_MAP_TIMEOUT_MS / 1000} s, calcul désactivé")
            deviceSince(absorber.telemetry.value, requestedAt) -> tr("API battery received · position not received within 15 s, last position kept",
                "Batterie API reçue · position non reçue en 15 s, dernière position conservée")
            positionSince(absorber.telemetry.value, requestedAt) ->
                tr("API position received · battery not received within 15 s", "Position API reçue · batterie non reçue en 15 s")
            else -> tr("API position not received within 15 s · last position kept", "Position API non reçue en 15 s · dernière position conservée")
        })
    }
    /** Keep-alive of a reading, every 5 s; none on the Aliyun cloud, whose command budget it would use up within the hour
     * ([AliyunRateLimit]): the sync sent with each request is enough there, as PyMammotion over the cloud. */
    private fun keepAliveMs(robot: CloudRobot): Long? = if (robot.cloud == CloudKind.ALIYUN) null else 5_000L
    private fun positionSince(t: Telemetry, at: Long) = (t.lastPositionAt ?: 0) >= at && t.x?.isFinite() == true && t.y?.isFinite() == true
    private fun deviceSince(t: Telemetry, at: Long) = (t.lastDeviceAt ?: 0) >= at
    private companion object {
        const val FIRMWARE_OFFER_KEY = "offer"
        /** Bound of a cloud map reading (each element has its own retries, MapTransfer). */
        const val CLOUD_MAP_TIMEOUT_MS = 240_000L
        /** Automatic account reading on opening, Aliyun cloud: not again within 30 min. */
        const val ALIYUN_AUTOMATIC_READ_MS = 30 * 60_000L
        val WORK_LOCALIZED_MESSAGES = listOf(tr("No session", "Session absente"), tr("Sign in to your account", "Connectez votre compte"),
            tr("HTTPS Mammotion domain required", "Domaine Mammotion HTTPS requis"), tr("Mammotion TLS broker required", "Broker TLS Mammotion requis"),
            tr("MQTT disconnected", "MQTT déconnecté"), tr("Cloud queue full", "File cloud saturée"),
            tr("Sign in to your Mammotion account (Me tab)", "Connectez votre compte Mammotion (onglet Moi)"))
    }
    /** Account MQTT event: robot protobuf or posted property (JSON, e.g. `otaProgress`). */
    internal sealed interface CloudEvent { class Proto(val bytes: ByteArray) : CloudEvent; class Property(val json: String) : CloudEvent }
    internal class MqttLink(val events: Channel<CloudEvent>, private val disconnect: () -> Unit = {}) : AutoCloseable {
        override fun close() { events.close(); disconnect() }
    }
    /** Protobuf command to [robot] through its cloud, behind the same [CloudReadOnly] barrier. */
    internal suspend fun invokeCommand(robot: CloudRobot, bytes: ByteArray, nativeReturn: Boolean = false, navReceiver: MsgDevice = MsgDevice.DEV_NAVIGATION) {
        if (robot.cloud == CloudKind.ALIYUN) aliyun.invoke(bytes, robot.id, nativeReturn, navReceiver) else api.invoke(bytes, robot.name, robot.id, nativeReturn, navReceiver)
    }
    internal fun connectMqtt(robot: CloudRobot, properties: Boolean = false): MqttLink = mqttConnector?.invoke(robot, properties)
        ?: if (robot.cloud == CloudKind.ALIYUN) connectAliyun(robot, properties) else connectBroker(robot, properties)
    /** Aliyun broker of [robot]: a token refused at the bind drops the Aliyun session, signed in again at the next attempt. */
    private fun connectAliyun(robot:CloudRobot,properties:Boolean):MqttLink = try {
        AliyunBroker.connect(aliyun.session(),robot,properties) { code ->
            event("aliyun_bind",tr("Aliyun account bind: ${code ?: "no reply"}", "Liaison du compte Aliyun : ${code ?: "pas de réponse"}"),mapOf("code" to code)) }
    } catch(e:AliyunBindException) { if(e.code==AliyunBroker.BIND_TOKEN_REFUSED) aliyun.clear(); throw e }
    /** TLS MQTT connection to the Mammotion broker, subscribed to the robot events; [properties] also relays posted properties. */
    private fun connectBroker(robot:CloudRobot,properties:Boolean):MqttLink {
        val creds=api.mqtt(); val host=creds.getString("host"); val uri=URI(if(host.contains("://"))host else "mqtts://$host")
        require(uri.scheme in listOf("mqtts","ssl") && uri.host.endsWith(".mammotion.com")) { tr("Mammotion TLS broker required", "Broker TLS Mammotion requis") }
        val events=Channel<CloudEvent>(64)
        val client=MqttSubscriber(
            open={ MqttSubscriber.tls(uri.host,if(uri.port>0)uri.port else 8883) },
            clientId=creds.getString("clientId"), username=creds.getString("username"), password=creds.getString("jwt"), keepAliveSeconds=30,
            onMessage={ topic,payload -> receiveBrokerMessage(events,properties,topic,payload) },
            onLost={ events.close(IllegalStateException(tr("MQTT disconnected", "MQTT déconnecté"))) })
        val link=MqttLink(events) { client.close() }
        try { client.connect(); val pk=robot.productKey; val name=robot.name
            client.subscribe(listOf("/sys/$pk/$name/thing/event/+/post","/sys/proto/$pk/$name/thing/event/+/post"))
        } catch(e:Exception) { link.close(); throw e }
        return link
    }
    /** Robot protobuf event, or posted property when [properties]; other topics and unreadable payloads are ignored. */
    private fun receiveBrokerMessage(events:Channel<CloudEvent>,properties:Boolean,topic:String,payload:ByteArray) {
        if(properties && topic.endsWith("/thing/event/property/post")) { events.trySend(CloudEvent.Property(String(payload))); return }
        if(!topic.contains("device_protobuf_msg_event"))return
        val content=try {
            val p=JSONObject(String(payload)).getJSONObject("params")
            p.optJSONObject("value")?.optString("content").orEmpty().ifEmpty{p.optString("content")}
        } catch(_:org.json.JSONException) { return }
        if(content.isEmpty())return
        val bytes=try { Base64.decode(content,Base64.DEFAULT) } catch(_:IllegalArgumentException) { return }
        if(!events.trySend(CloudEvent.Proto(bytes)).isSuccess)events.close(IllegalStateException(tr("Cloud queue full", "File cloud saturée")))
    }
    /** Protobuf reports received through the account: robot errors, details, position and battery (same rules as the reading). */
    internal inner class Absorber(private val robot: CloudRobot) {
        val telemetry = TelemetryReducer()
        val details = RobotDetailsReducer(mutable.value.details)
        private val robotErrors = RobotErrorMonitor()
        fun accept(message: LubaMsg) {
            // Cloud reading without movement command: each code is decoded and logged, faults are displayed.
            robotErrors.accept(message).forEach { e ->
                val info = RobotErrorCatalog.describe(e.code)
                val fields = mapOf("code" to e.code, "source" to e.source, "robotErrorTime" to e.timestamp,
                    "category" to info.category.name, "response" to info.response.name)
                handler.post { log.append("robot_error", tr("Robot error ${info.summary}", "Erreur robot ${info.summary}"), fields) }
                if (info.response != RobotErrorResponse.LOG) status(tr("Robot: ${info.summary} — ${info.advice}", "Robot : ${info.summary} — ${info.advice}"))
            }
            if (details.accept(message, Clock.now())) mutable.value = mutable.value.copy(details = details.value)
            if (telemetry.accept(message, Clock.now(), SystemClock.elapsedRealtime())) {
                val known = (mutable.value.lastKnown ?: LastKnownPosition(robot.id, robot.name)).accept(telemetry.value)
                val saved = runCatching { positionStore.save(known) }.isSuccess
                mutable.value = mutable.value.copy(telemetry = telemetry.value, lastKnown = known, positionSaveError = !saved)
            }
        }
        fun accept(event: CloudEvent?): LubaMsg? = (event as? CloudEvent.Proto)?.let { runCatching { LubaMsg.parseFrom(it.bytes) }.getOrNull() }?.also(::accept)
    }

    internal fun event(kind: String, text: String, fields: Map<String, Any?> = emptyMap()) { handler.post { if (log.healthy) log.append(kind, text, fields) } }
    fun nativeReturnToBase() = trackers.nativeReturnToBase()
    fun cancelNativeReturn() = trackers.cancelNativeReturn()
    fun startFirmwareUpdate() = trackers.startFirmwareUpdate()
    /** Offers firmware updates or not, for every robot and session (DumbyLuba#3: a firmware that needs the RTK base updated too). */
    fun setFirmwareOffers(offer: Boolean) {
        firmwarePreferences.edit { putBoolean(FIRMWARE_OFFER_KEY, offer) }
        mutable.value = mutable.value.copy(firmwareOffers = offer)
        val msg = if (offer) tr("Firmware updates offered", "Mises à jour du firmware proposées")
        else tr("Firmware updates no longer offered", "Mises à jour du firmware plus proposées")
        event("firmware_offers", msg, mapOf("offer" to offer))
    }
    fun followFirmwareUpdate() = trackers.followFirmwareUpdate()
    fun stopFirmwareFollow() = trackers.stopFirmwareFollow()
    override fun onCleared() { job?.cancel(); trackers.cancelFollow(); cameraController.cancelOnClear(); handler.post { log.close() }; super.onCleared() }
}

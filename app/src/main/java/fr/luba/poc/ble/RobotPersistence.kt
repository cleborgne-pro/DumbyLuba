package fr.luba.poc.ble

import android.app.Application
import androidx.core.content.edit
import androidx.lifecycle.viewModelScope
import fr.luba.poc.diagnostics.MotorWatchdogResult
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.LastKnownPosition
import fr.luba.poc.map.LastKnownPositionStore
import fr.luba.poc.map.MapCache
import fr.luba.poc.map.MapCorrectionStore
import fr.luba.poc.map.Point
import fr.luba.poc.map.RobotMap
import fr.luba.poc.map.SignalSurvey
import fr.luba.poc.protocol.Telemetry
import fr.luba.poc.simulation.MissionCheckpoint
import fr.luba.poc.simulation.MissionCheckpointStore
import fr.luba.poc.simulation.MissionTrailStore
import fr.luba.poc.simulation.PointResume
import fr.luba.poc.simulation.PointResumeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Local disk stores, preferences and serialized IO writers owned by [RobotBle].
 *
 * Extracted from [RobotBle] (pure move): handles initial state restoration, per-robot switch snapshots,
 * checkpoint/trail/point-resume/position channels, Mammotion map caching, and preferences.
 */
internal class RobotPersistence(private val host: RobotBle) {
    internal data class TrailWrite(val robotId: String, val startedAt: Long, val trail: List<Point>?)

    private val app: Application get() = host.getApplication()
    private val positionStore = LastKnownPositionStore(app.filesDir)
    private val positionWrites = Channel<LastKnownPosition>(Channel.CONFLATED)
    private val positionPreferences = app.getSharedPreferences("last_position_robot", 0)
    private val mapCache = MapCache(app)
    private val checkpointStore = MissionCheckpointStore(app.filesDir)
    private val pointResumeStore = PointResumeStore(app.filesDir)
    /** Move-to-point writes serialized off the main thread; null = cleared. */
    private val pointResumeWrites = Channel<Pair<String, PointResume?>>(Channel.UNLIMITED)
    /** Progress writes serialized off the main thread; null = mission finished or abandoned. */
    private val checkpointWrites = Channel<Pair<String, MissionCheckpoint?>>(Channel.UNLIMITED)
    /** Actual mowing trail, kept from one resume to the next; null list = trail cleared. */
    private val trailStore = MissionTrailStore(app.filesDir)
    private val trailWrites = Channel<TrailWrite>(Channel.UNLIMITED)
    private val watchdogPreferences = app.getSharedPreferences("motor_watchdog", 0)
    /** Route travel speed (%), kept between launches (10–100, 30 by default). */
    private val speedPreferences = app.getSharedPreferences("trajectory_speed", 0)
    /** Internal model code per robot ([Telemetry.productType]): cutting heights known as soon as it reconnects. */
    private val productPreferences = app.getSharedPreferences("robot_product_type", 0)

    internal fun initialState(signalSurveys: SignalSurveyRecorder, correctionStore: MapCorrectionStore): RobotUi {
        val restoredId = positionPreferences.getString("id", null)
        return RobotUi(
            signalSurvey = restoredId?.let(signalSurveys::stored) ?: SignalSurvey(),
            lastKnown = restoredId?.let(positionStore::read),
            missionCheckpoint = restoredId?.let(checkpointStore::read),
            pointResume = restoredId?.let(pointResumeStore::read),
            motorWatchdog = watchdogResult(restoredId),
            productType = storedProductType(restoredId),
            trajectorySpeedPercent = speedPreferences.getInt("percent", 30).coerceIn(10, 100),
        ).withMammotionMap(restoredId?.let(mapCache::read) ?: RobotMap(), correctionStore.load())
    }

    internal fun startWriters() {
        host.viewModelScope.launch(Dispatchers.IO) {
            for ((id, checkpoint) in checkpointWrites) {
                val saved = runCatching {
                    if (checkpoint == null) checkpointStore.delete(id) else checkpointStore.save(checkpoint)
                }.isSuccess
                host.handler.post {
                    if (host.state.value.selected?.address == id || host.state.value.selected == null) {
                        host.update { it.copy(checkpointSaveError = !saved) }
                    }
                }
            }
        }
        host.viewModelScope.launch(Dispatchers.IO) {
            for ((id, resume) in pointResumeWrites) {
                runCatching {
                    if (resume == null) pointResumeStore.delete(id) else pointResumeStore.save(resume)
                }.onFailure { e ->
                    host.handler.post {
                        host.event(
                            "point_resume_save_failed",
                            tr("Move to a point not saved: ${e.message}", "Déplacement au point non sauvegardé : ${e.message}"),
                        )
                    }
                }
            }
        }
        host.viewModelScope.launch(Dispatchers.IO) {
            for (write in trailWrites) {
                runCatching {
                    if (write.trail == null) trailStore.delete(write.robotId)
                    else trailStore.save(write.robotId, write.startedAt, write.trail)
                }.onFailure { e ->
                    host.handler.post {
                        host.event(
                            "mission_trail_save_failed",
                            tr("Mowing trail not saved: ${e.message}", "Trace de la tonte non sauvegardée : ${e.message}"),
                        )
                    }
                }
            }
        }
        host.viewModelScope.launch(Dispatchers.IO) {
            for (known in positionWrites) {
                val saved = runCatching { positionStore.save(known) }.isSuccess
                host.handler.post {
                    if (host.state.value.lastKnown?.robotId == known.robotId) {
                        host.update { it.copy(positionSaveError = !saved) }
                    }
                }
            }
        }
    }

    internal fun selectRobotId(address: String) {
        positionPreferences.edit { putString("id", address) }
    }

    internal fun restoredForRobot(current: RobotUi, device: SeenRobot, survey: SignalSurvey): RobotUi =
        current.copy(
            signalSurvey = survey,
            surveySaveError = false,
            lastKnown = positionStore.read(device.address),
            positionSaveError = false,
            selected = device,
            mapReadFailure = null,
            productType = storedProductType(device.address),
            missionCheckpoint = current.missionCheckpoint?.takeIf { it.robotId == device.address }
                ?: checkpointStore.read(device.address),
            pointResume = current.pointResume?.takeIf { it.robotId == device.address }
                ?: pointResumeStore.read(device.address),
            motorWatchdog = watchdogResult(device.address),
            rssi = device.rssi,
            connection = ConnectionState.Connecting,
            telemetry = Telemetry(),
            bumperRest = 0,
            ageMs = null,
            ready = false,
            mtu = 23,
        ).withMammotionMap(mapCache.read(device.address) ?: RobotMap())

    internal fun savePosition(known: LastKnownPosition) {
        positionWrites.trySend(known)
    }

    internal fun saveCheckpoint(id: String, checkpoint: MissionCheckpoint?) {
        checkpointWrites.trySend(id to checkpoint)
    }

    internal fun savePointResume(id: String, resume: PointResume?) {
        pointResumeWrites.trySend(id to resume)
    }

    internal fun saveTrail(robotId: String, startedAt: Long, trail: List<Point>?) {
        trailWrites.trySend(TrailWrite(robotId, startedAt, trail))
    }

    internal fun readTrail(robotId: String, startedAt: Long): List<Point>? = trailStore.read(robotId, startedAt)

    internal fun watchdogResult(id: String?): MotorWatchdogResult? =
        id?.let { watchdogPreferences.getString(it, null) }
            ?.let(MotorWatchdogResult::fromJson)
            ?.takeIf { it.robotId == id }

    internal fun saveWatchdogResult(result: MotorWatchdogResult) {
        watchdogPreferences.edit { putString(result.robotId, result.toJson()) }
    }

    internal fun saveTrajectorySpeed(percent: Int) {
        speedPreferences.edit { putInt("percent", percent) }
    }

    /** Saves the Mammotion map of the selected robot off the main thread; a failure is logged. */
    internal fun cacheMammotionMap(map: RobotMap) {
        val id = host.state.value.selected?.address ?: return
        host.viewModelScope.launch(Dispatchers.IO) {
            runCatching { mapCache.save(id, map) }.onFailure {
                host.handler.post {
                    host.event(
                        "map_cache_error",
                        tr("Cache failure: ${it.javaClass.simpleName}", "Échec du cache : ${it.javaClass.simpleName}"),
                    )
                }
            }
        }
    }

    /** Robot model reported for the first time or changed: saved and logged with its cutting height range. */
    internal fun onProductTypeReported(code: String, productName: String?) {
        host.state.value.selected?.address?.let { id -> productPreferences.edit { putString(id, code) } }
        host.update { it.copy(productType = code) }
        val heights = host.state.value.cutHeights
        host.event(
            "robot_product_type",
            tr(
                "Robot model: $code (${productName ?: "?"}), cutting height ${heights.label}",
                "Modèle du robot : $code (${productName ?: "?"}), hauteur de coupe ${heights.label}",
            ),
            mapOf(
                "productType" to code,
                "productName" to productName,
                "cutMinMm" to heights.minMm,
                "cutMaxMm" to heights.maxMm,
            ),
        )
    }

    private fun storedProductType(id: String?): String? = id?.let { productPreferences.getString(it, null) }
}

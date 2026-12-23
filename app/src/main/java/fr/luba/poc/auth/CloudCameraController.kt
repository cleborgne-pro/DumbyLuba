package fr.luba.poc.auth

import androidx.lifecycle.viewModelScope
import fr.luba.poc.camera.CameraCredentials
import fr.luba.poc.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Cloud camera token retrieval and cloud video command dispatch (Agora credentials, heartbeat, vi_switch). */
internal class CloudCameraController(private val host: CloudViewModel) {
    private var cameraJob: Job? = null
    private var cameraAttempt = 0L
    /** Blocking camera network calls: outside [viewModelScope] so the screen is released at the timeout even if the socket lingers. */
    private val cameraIo = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private class CameraTimeout(message: String) : Exception(message)

    private fun updateCamera(update: (CameraCloudUi) -> CameraCloudUi) {
        host.updateUi { it.copy(camera = update(it.camera)) }
    }

    private fun cameraLog(text: String, fields: Map<String, Any?> = emptyMap()) {
        host.handler.post { if (host.log.healthy) host.log.append("camera", text, fields) }
    }

    /** Step of the video request, displayed and logged, limited to [timeoutMs]. */
    private suspend fun <T> cameraStep(attempt: Long, label: String, timeoutMs: Long, block: () -> T): T {
        if (attempt == cameraAttempt) updateCamera { it.copy(status = label) }
        cameraLog(tr("Camera: $label", "Caméra : $label"))
        val call = cameraIo.async { block() }
        return try {
            withTimeout(timeoutMs) { call.await() }
        } catch (e: TimeoutCancellationException) {
            call.cancel()
            throw CameraTimeout(
                tr(
                    "$label: no response within ${timeoutMs / 1000} s",
                    "$label : pas de réponse en ${timeoutMs / 1000} s",
                ),
            )
        }
    }

    /**
     * Camera stream token for the selected account robot. On recent firmware, the token request triggers
     * publishing; an empty response is requested once more (like PyMammotion). Each step is displayed and
     * time-limited: the request never stays stuck without a message.
     */
    fun requestCamera(bothFront: Boolean = false) {
        if (host.localOnly()) {
            updateCamera {
                it.copy(
                    busy = false,
                    credentials = null,
                    status = tr(
                        "Video stream unavailable: ${AccountMode.message}",
                        "Flux vidéo indisponible : ${AccountMode.message}",
                    ),
                )
            }
            return
        }
        if (host.state.value.camera.busy) return
        val attempt = ++cameraAttempt
        cameraJob = host.viewModelScope.launch {
            updateCamera {
                it.copy(
                    busy = true,
                    credentials = null,
                    status = tr("Requesting the video stream from the cloud…", "Demande du flux vidéo au cloud…"),
                )
            }
            try {
                check(host.api.connected()) {
                    tr("Sign in to your Mammotion account (Me tab)", "Connectez votre compte Mammotion (onglet Moi)")
                }
                if (host.state.value.robots.isEmpty()) {
                    cameraStep(
                        attempt,
                        tr("1/2 · account robot list", "1/2 · liste des robots du compte"),
                        CAMERA_LIST_TIMEOUT_MS,
                    ) { host.loadRobots() }
                }
                val robot = host.state.value.selected ?: error(tr("No LUBA in the account", "Aucun LUBA dans le compte"))
                updateCamera { it.copy(robot = robot) }
                val label = tr(
                    "2/2 · video token (the cloud contacts ${robot.name})",
                    "2/2 · jeton vidéo (le cloud contacte ${robot.name})",
                )
                val credentials = fetchCredentialsWithRetry(attempt, robot, label, bothFront)
                updateCamera {
                    it.copy(
                        credentials = credentials,
                        session = it.session + 1,
                        bothFront = bothFront,
                        status = tr("Token received · loading the video player…", "Jeton reçu · chargement du lecteur vidéo…"),
                    )
                }
                cameraLog(
                    tr("Camera: token received", "Caméra : jeton reçu"),
                    mapOf("summary" to credentials.summary, "bothFront" to bothFront),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = CameraCredentials.failureReason(e, (e as? CloudResponseException)?.code)
                updateCamera {
                    it.copy(
                        credentials = null,
                        status = tr("Video stream failed: $reason", "Échec du flux vidéo : $reason"),
                    )
                }
                cameraLog(
                    tr("Camera: token failed", "Caméra : échec du jeton"),
                    mapOf("reason" to reason, "error" to e.javaClass.simpleName),
                )
            } finally {
                if (attempt == cameraAttempt) updateCamera { it.copy(busy = false) }
            }
        }
    }

    private suspend fun fetchCredentialsWithRetry(
        attempt: Long,
        robot: CloudRobot,
        label: String,
        bothFront: Boolean,
    ): CameraCredentials = try {
        CameraCredentials.parse(
            cameraStep(attempt, label, CAMERA_TOKEN_TIMEOUT_MS) { host.api.streamToken(robot.id, bothFront) },
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: IllegalStateException) {
        // Response without credentials only: no retry after a timeout, a network error or a cloud code.
        if (e is CloudResponseException) throw e
        delay(1000)
        CameraCredentials.parse(
            cameraStep(attempt, tr("$label · 2nd attempt", "$label · 2e essai"), CAMERA_TOKEN_TIMEOUT_MS) {
                host.api.streamToken(robot.id, bothFront)
            },
        )
    }

    fun cameraStatus(text: String) {
        updateCamera { it.copy(status = text) }
    }

    fun stopCamera() {
        cameraAttempt++
        cameraJob?.cancel()
        updateCamera {
            it.copy(busy = false, credentials = null, status = tr("Camera stopped", "Caméra arrêtée"))
        }
    }

    /**
     * Video command (vi_switch, refresh_fpv) or `ble_sync(3)` heartbeat through the cloud, when no robot link is
     * ready: the [CloudReadOnly] barrier only accepts these messages.
     */
    fun cloudCameraCommand(kind: CameraCommand) {
        if (host.localOnly()) return
        val robot = host.state.value.camera.robot ?: host.state.value.selected ?: return
        host.viewModelScope.launch(Dispatchers.IO) {
            val result = try {
                val commands = host.commandsFor(robot)
                val bytes = when (kind) {
                    CameraCommand.VIDEO_ON -> commands.video(true)
                    CameraCommand.VIDEO_OFF -> commands.video(false)
                    CameraCommand.REFRESH -> commands.refreshFpv()
                    CameraCommand.HEARTBEAT -> commands.sync(syncType = 3)
                }
                host.invokeCommand(robot, bytes)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }
            updateCamera {
                it.copy(
                    lastCommand = tr("${kind.label} via the cloud: ", "${kind.label} par le cloud : ") +
                        (result?.let(host::failure) ?: tr("sent", "envoyé")),
                )
            }
            result?.takeIf { kind != CameraCommand.REFRESH }?.let { error ->
                cameraLog(
                    tr("Camera: ${kind.label} refused by the cloud", "Caméra : ${kind.label} refusé par le cloud"),
                    mapOf("reason" to host.failure(error)),
                )
            }
        }
    }

    fun cameraCommandSent(text: String) {
        updateCamera { it.copy(lastCommand = text) }
    }

    internal fun cancelOnClear() {
        cameraIo.cancel()
    }

    private companion object {
        const val CAMERA_LIST_TIMEOUT_MS = 25_000L
        /** The cloud waits for the robot's answer (50504 if it does not answer): a bit more than the HTTP read timeout. */
        const val CAMERA_TOKEN_TIMEOUT_MS = 30_000L
    }
}

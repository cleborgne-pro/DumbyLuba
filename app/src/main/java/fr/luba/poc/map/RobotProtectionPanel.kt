package fr.luba.poc.map

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import fr.luba.poc.ble.RobotUi
import fr.luba.poc.i18n.tr
import fr.luba.poc.protocol.BumperRest
import fr.luba.poc.protocol.CollisionLatch
import fr.luba.poc.protocol.OffMapLatch
import fr.luba.poc.protocol.SelfCheck
import fr.luba.poc.protocol.StopUnlock
import fr.luba.poc.simulation.MissionCheckpoint
import fr.luba.poc.simulation.PointPlanner
import fr.luba.poc.ui.components.InfoNote
import fr.luba.poc.ui.components.NoteTone
import fr.luba.poc.ui.components.PrimaryPillButton
import fr.luba.poc.ui.components.SecondaryPillButton
import fr.luba.poc.ui.components.TextAction
import fr.luba.poc.ui.theme.Dimens
import fr.luba.poc.ui.theme.MammotionColors

/** Robot protections read from its self-check: STOP lock, collision, forbidden time range, beyond the mapped zones. */
internal class RobotProtection(state: RobotUi, demo: Boolean, cloud: Boolean) {
    val selfCheck = state.telemetry.selfCheck
    val stopLock = StopUnlock.locked(selfCheck)
    // Self-check 25 beyond the mapped zones or at a no-go zone, bumper clear: not a lock for the joystick (2026-10-20 and
    // 2026-10-25, [OffMapLatch]); a note replaces the "Robot stuck" panel.
    val offMapLatch = state.ready && !demo && !cloud && !state.robotRoute.running &&
        OffMapLatch.ignored(selfCheck,
            BumperRest.guard(state.selected?.name, state.telemetry.sensorStatus, state.bumperRest, SystemClock.elapsedRealtime()),
            OffMapLatch.atEdge(state.robotMap, state.telemetry.x?.let { x -> state.telemetry.y?.let { y -> Point(x, y) } }))
    /** At a no-go zone only: the move to a point keeps its stop on 25 there, only the joystick ignores it. */
    val exclusionLatch = offMapLatch &&
        !PointPlanner.beyondMapped(state.robotMap, state.telemetry.x?.let { x -> state.telemetry.y?.let { y -> Point(x, y) } })
    val robotBlocked = state.ready && !demo && !cloud && ((StopUnlock.blocked(selfCheck) && !offMapLatch) || state.unlockPending)
    /** Forbidden time range of the Mammotion app (self-check 23): nothing to unlock. */
    val forbiddenTime = SelfCheck.forbiddenTime(selfCheck)
    /** Positioning condition (41 weak satellite signal…): nothing to unlock, joystick allowed. */
    val positioning = SelfCheck.positioning(selfCheck)
    /** Condition explained by a note, without the "Robot stuck" panel and its unlock. */
    val noteOnly = forbiddenTime || positioning
}

/**
 * Robot STOP button pressed (self-check 11) or another protection (25 on 2026-10-14): no movement possible before
 * unlocking; the attempt stays without movement. Robot stuck and mowing interrupted: a single panel (2026-10-15, 17:53:
 * two stacked technical panels covered the whole map). The resume shows once the robot is unlocked.
 */
@Composable
internal fun RobotProtectionPanel(
    protection: RobotProtection, state: RobotUi, blockedCheckpoint: MissionCheckpoint?, pointMode: Boolean,
    onDiscard: () -> Unit, onUnlockRobot: () -> Unit,
) {
    val colors = MammotionColors
    val selfCheck = protection.selfCheck
    val stopLock = protection.stopLock
    val robotBlocked = protection.robotBlocked
    var offMapHidden by remember(selfCheck) { mutableStateOf(false) }
    // Forbidden time range: a message is enough (can be hidden until the next state change).
    var forbiddenHidden by remember(selfCheck) { mutableStateOf(false) }
    var positioningHidden by remember(selfCheck) { mutableStateOf(false) }
    if (robotBlocked && protection.forbiddenTime && !state.unlockPending) {
        if (!forbiddenHidden) MapFloatingNote(tr("Outside the working hours set in the Mammotion app: the robot refuses to work " +
            "until the end of this range. Nothing to unlock. To stop being blocked, disable this range in the Mammotion " +
            "app and use the DumbyLuba one (Task settings): clean stop, return to base " +
            "and resume at the interrupted point.",
            "Hors de la plage horaire réglée dans l'app Mammotion : le robot refuse de travailler " +
            "jusqu'à la fin de cette plage. Rien à déverrouiller. Pour ne plus être bloqué, désactiver cette plage dans l'app " +
            "Mammotion et utiliser celle de DumbyLuba (Paramètres de la tâche) : arrêt propre, retour à la base " +
            "et reprise au point interrompu."), NoteTone.WARNING) { forbiddenHidden = true }
    }
    else if (robotBlocked && protection.positioning && !state.unlockPending) {
        if (!positioningHidden) MapFloatingNote(tr("Positioning lost: ${SelfCheck.name(selfCheck)} (self-check $selfCheck). " +
            "Nothing to unlock: the robot refuses to work until its positioning comes back. Wait a few minutes, or drive it " +
            "under open sky with the joystick (blades stopped)." +
            (blockedCheckpoint?.let { " ${it.task.title} at ${(it.progress * 100).toInt()} %: resume possible once the signal is back." } ?: ""),
            "Positionnement perdu : ${SelfCheck.name(selfCheck)} (self-check $selfCheck). " +
            "Rien à déverrouiller : le robot refuse de travailler tant que son positionnement n'est pas revenu. Attendre quelques " +
            "minutes, ou l'amener à découvert au joystick (lames arrêtées)." +
            (blockedCheckpoint?.let { " ${it.task.title} à ${(it.progress * 100).toInt()} % : reprise possible dès le retour du signal." } ?: "")),
            NoteTone.WARNING) { positioningHidden = true }
    }
    else if (protection.offMapLatch && !robotBlocked && !offMapHidden && !state.navTest.running && !state.manualActive)
        MapFloatingNote(if (protection.exclusionLatch) tr("Against a no-go zone (self-check 25): drive the robot out with the joystick, blades stopped.",
                "Contre une zone interdite (self-check 25) : sortir le robot au joystick, lames arrêtées.")
            else tr("Beyond the mapped zones (self-check 25): ignored, joystick and move to a point stay available, blades stopped.",
                "Hors des zones cartographiées (self-check 25) : ignoré, joystick et déplacement au point restent possibles, lames arrêtées."),
            NoteTone.INFO) { offMapHidden = true }
    else if (robotBlocked) {
        val collision = CollisionLatch.latched(selfCheck)
        val stationMoved = selfCheck == SelfCheck.STATION_MOVED
        var details by remember { mutableStateOf(false) }
        MapPanel(
            when {
                stopLock -> tr("Robot locked after STOP", "Robot verrouillé après STOP")
                collision -> tr("Robot stuck against an obstacle", "Robot bloqué contre un obstacle")
                stationMoved -> tr("Charging station moved", "Base de charge déplacée")
                else -> tr("Robot protection active", "Protection du robot active")
            },
            subtitle = blockedCheckpoint?.let {
                tr("${it.task.title} at ${(it.progress * 100).toInt()} % · resume possible once the robot is cleared",
                    "${it.task.title} à ${(it.progress * 100).toInt()} % · reprise possible une fois le robot dégagé")
            },
        ) {
            Text(state.unlockStatus.ifBlank { when {
                stopLock -> tr("The robot's STOP button was used: it refuses any movement.", "Le bouton STOP du robot a été utilisé : il refuse tout déplacement.")
                collision -> tr(
                    "It touched an object and refuses any movement while it stays against it. \"Clear\" backs it off by 30 cm, blades stopped.",
                    "Il a touché un objet et refuse tout déplacement tant qu'il reste contre lui. « Dégager » le fait reculer de 30 cm, lames arrêtées.",
                )
                stationMoved -> tr(
                    "The robot found its charging station somewhere other than where its map records it (self-check 29). Set the station position again in the Mammotion app.",
                    "Le robot a trouvé sa base de charge ailleurs que là où sa carte l'enregistre (self-check 29). Redéfinissez la position de la base dans l'app Mammotion.",
                )
                else -> tr("It refuses any movement while its protection stays active.", "Il refuse tout déplacement tant que sa protection reste active.")
            } }, style = MaterialTheme.typography.bodyMedium, color = colors.TextSecondary)
            if (details) InfoNote(
                (if (collision) tr(
                    "30 cm straight back-off, blades stopped, then wait for the lock to be released (self-check $selfCheck).",
                    "Recul de 30 cm en ligne droite, lames arrêtées, puis attente de la levée du verrou (self-check $selfCheck).",
                ) else tr(
                    "Unlock without movement: stop, cancel any Mammotion task, read the errors again (self-check $selfCheck).",
                    "Déverrouillage sans mouvement : arrêt, annulation de la tâche Mammotion éventuelle, relecture des erreurs (self-check $selfCheck).",
                )) + tr(" If the robot refuses: ${StopUnlock.physical(selfCheck)}.", " Si le robot le refuse : ${StopUnlock.physical(selfCheck)}.") +
                    (blockedCheckpoint?.interruption?.let {
                        tr("\nStop: ${InterruptionSummary.of(it).detail ?: it}", "\nArrêt : ${InterruptionSummary.of(it).detail ?: it}")
                    } ?: ""),
            )
            TextAction(if (details) tr("Hide the details", "Masquer les détails") else tr("Details", "Détails"), { details = !details })
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.Sm)) {
                if (blockedCheckpoint != null) SecondaryPillButton(tr("Discard", "Abandonner"), onDiscard, Modifier.weight(1f),
                    enabled = !state.unlockPending)
                PrimaryPillButton(
                    if (state.unlockPending) tr("Unlocking…", "Déverrouillage…")
                    else if (collision) tr("Clear", "Dégager") else tr("Unlock", "Déverrouiller"),
                    onUnlockRobot,
                    Modifier.weight(1f), enabled = !state.unlockPending && !state.navTest.running && !state.robotRoute.running && !state.manualActive)
            }
        }
    }
    else if (state.unlockStatus.startsWith(tr("Robot unlocked", "Robot déverrouillé")) && !pointMode)
        MapFloatingNote(state.unlockStatus, NoteTone.SUCCESS)
}

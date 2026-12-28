package fr.luba.poc.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import fr.luba.poc.Clock
import fr.luba.poc.auth.AccountMode
import fr.luba.poc.ble.RobotBle
import fr.luba.poc.ble.RobotUi
import fr.luba.poc.camera.ObstaclePhoto
import fr.luba.poc.camera.ObstaclePhotoCameraChoice
import fr.luba.poc.camera.ObstaclePhotoUi
import fr.luba.poc.camera.near
import fr.luba.poc.difficulty.PresumedObstacles
import fr.luba.poc.i18n.I18n
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.Point
import fr.luba.poc.obstacles.LocalObstacle
import fr.luba.poc.obstacles.ObstacleIncident
import fr.luba.poc.obstacles.ObstacleKind
import fr.luba.poc.obstacles.RobotEnvelope
import fr.luba.poc.ui.components.*
import fr.luba.poc.ui.theme.Dimens
import fr.luba.poc.ui.theme.MammotionColors
import java.text.SimpleDateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Incident types stored in French (persisted values), shown in the current language. */
private fun incidentKindLabel(kind: String): String = when (kind) {
    "Contact bumper" -> tr("Bumper contact", "Contact bumper")
    "Frottement" -> tr("Rubbing", "Frottement")
    "Collision" -> "Collision"
    "Quasi-incident" -> tr("Near miss", "Quasi-incident")
    "Observation" -> "Observation"
    else -> kind
}

/**
 * Service → Obstacles: what the garden contains (saved and encountered obstacles, difficulties, photos) and the
 * simulation of a contact. No robot command here: the tests are in Service → Obstacle tests.
 */
@Composable
internal fun ObstacleListPage(robot: RobotBle, state: RobotUi, back: () -> Unit, openSimulation: () -> Unit) {
    PushedPage(ServicePage.OBSTACLES.title, back) {
        ObstacleListBench(robot, state, openSimulation)
    }
}

@Composable
private fun ObstacleListBench(robot: RobotBle, state: RobotUi, openSimulation: () -> Unit) {
    var editing by remember { mutableStateOf<LocalObstacle?>(null) }
    var deleting by remember { mutableStateOf<LocalObstacle?>(null) }
    var incidentFor by remember { mutableStateOf<LocalObstacle?>(null) }
    SettingsGroup(title = tr("Map", "Carte")) {
        ObstacleMap(state, state.obstacles)
        val clearance = Format.num(state.robotProfile.envelope.turnClearanceM, 2)
        InfoNote(
            tr(
                "Avoided by all local routes at radius + margin + robot turning ($clearance m).",
                "Évité par tous les trajets locaux à rayon + marge + rotation du robot ($clearance m).",
            ),
        )
    }
    SettingsGroup(title = tr("Saved obstacles (${state.obstacles.size})", "Obstacles enregistrés (${state.obstacles.size})")) {
        if (state.obstacles.isEmpty()) InfoNote(
            tr(
                "No saved obstacle: learn one in Service → Obstacle tests, or save an encountered obstacle below.",
                "Aucun obstacle enregistré : apprenez-en un dans Service → Essais d'obstacle, ou enregistrez un obstacle rencontré ci-dessous.",
            ),
        )
        state.obstacles.forEachIndexed { index, obstacle ->
            if (index > 0) LubaDivider()
            ObstacleRow(state, obstacle, { editing = obstacle }, { incidentFor = obstacle }, { deleting = obstacle })
        }
    }
    DifficultiesGroup(robot, state)
    ObstaclePhotosGroup(robot, state)
    SettingsGroup(title = "Simulation") {
        NavRow(
            ServicePage.OBSTACLE_SIM.title,
            icon = Icons.Rounded.Science,
            subtitle = tr("Contact and back-off on the map, without the robot", "Contact et recul sur la carte, sans robot"),
            onClick = openSimulation,
        )
    }
    InfoNote(
        tr(
            "Obstacles saved on this phone only: never sent to the robot nor converted into Mammotion no-go zones.",
            "Obstacles enregistrés sur ce téléphone uniquement : jamais envoyés au robot ni convertis en zones interdites Mammotion.",
        ),
    )
    deleting?.let { obstacle -> DeleteObstacleDialog(robot, state, obstacle) { deleting = null } }
    editing?.let { obstacle ->
        ObstacleEditor(obstacle, state.robotProfile.envelope, onDismiss = { editing = null }) { robot.saveObstacle(it); editing = null }
    }
    incidentFor?.let { obstacle -> IncidentDialog(robot, state, obstacle) { incidentFor = null } }
}

@Composable
private fun ObstacleRow(state: RobotUi, obstacle: LocalObstacle, edit: () -> Unit, incident: () -> Unit, delete: () -> Unit) {
    val colors = MammotionColors
    val t = state.telemetry
    Column(Modifier.padding(top = Dimens.Xs), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                obstacle.label.ifBlank { obstacle.kind.label }.replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            if (t.x != null && t.y != null) {
                val dist = Format.num(Point(obstacle.x, obstacle.y).distance(Point(t.x, t.y)), 1)
                Text(
                    tr("$dist m away", "à $dist m"),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.TextSecondary,
                )
            }
        }
        val coords = "${Format.num(obstacle.x, 2)} / ${Format.num(obstacle.y, 2)} m"
        val radiusText = Format.num(obstacle.radiusM, 2)
        val marginText = Format.num(obstacle.marginM, 2)
        Text(
            tr(
                "$coords · radius $radiusText m · margin $marginText m",
                "$coords · rayon $radiusText m · marge $marginText m",
            ),
            style = MaterialTheme.typography.bodySmall,
            color = colors.TextSecondary,
        )
        val lastIncident = obstacle.incidents.lastOrNull()?.let {
            tr(" · last: ${incidentKindLabel(it.kind)}", " · dernier : ${incidentKindLabel(it.kind)}")
        }.orEmpty()
        Text(
            Format.plural(obstacle.incidents.size, "incident", "incidents") + lastIncident,
            style = MaterialTheme.typography.bodySmall,
            color = colors.TextSecondary,
        )
        if (obstacle.incidents.size >= 3) {
            StatusNote(
                tr("Recurring incidents: adjust the position or the margin.", "Incidents récurrents : ajustez la position ou la marge."),
                tone = NoteTone.WARNING,
            )
        }
        // Row actions, offset so the button text lines up with the record text.
        Row(Modifier.fillMaxWidth().offset(x = (-12).dp)) {
            TextAction(tr("Edit", "Modifier"), edit, enabled = !state.obstacleBusy())
            TextAction("Incident", incident, enabled = !state.obstacleBusy())
            Spacer(Modifier.weight(1f))
            TextAction(tr("Delete", "Supprimer"), delete, Modifier.offset(x = 24.dp), enabled = !state.obstacleBusy(), danger = true)
        }
    }
}

@Composable
private fun DeleteObstacleDialog(robot: RobotBle, state: RobotUi, obstacle: LocalObstacle, dismiss: () -> Unit) {
    LubaDialog(onDismissRequest = dismiss, title = tr("Delete this obstacle?", "Supprimer cet obstacle ?"), content = {
        Text(
            tr(
                "${obstacle.kind.label} and its history will be deleted from this phone. It will no longer be avoided by future routes.",
                "${obstacle.kind.label} et son historique seront supprimés de ce téléphone. Il ne sera plus évité par les prochains trajets.",
            ),
        )
        val contacts = PresumedObstacles.hiddenContacts(
            state.difficulties.events,
            obstacle,
            state.obstacles.filter { it.id != obstacle.id },
            Clock.now(),
        ).size
        if (contacts > 0) Text(
            tr(
                "The $contacts bumper contacts recorded at this place will be dismissed too, so that it does not come back as a presumed obstacle.",
                "Les $contacts contacts pare-chocs consignés à cet endroit seront écartés aussi, pour qu'il ne revienne pas en obstacle présumé.",
            ),
        )
    }, footer = {
        DangerPillButton(tr("Delete", "Supprimer"), { robot.deleteObstacle(obstacle.id); dismiss() }, Modifier.fillMaxWidth(), enabled = !state.obstacleBusy())
    })
}

@Composable
private fun IncidentDialog(robot: RobotBle, state: RobotUi, obstacle: LocalObstacle, dismiss: () -> Unit) {
    val t = state.telemetry
    var kind by remember(obstacle) { mutableStateOf("Contact bumper") }
    var note by remember(obstacle) { mutableStateOf("") }
    LubaDialog(onDismissRequest = dismiss, title = "Incident · ${obstacle.kind.label}", content = {
        ChipChoice(listOf("Contact bumper", "Frottement", "Collision", "Quasi-incident", "Observation").map { it to incidentKindLabel(it) }, kind, { kind = it })
        LubaTextField(note, { note = it.take(500) }, tr("Note (optional)", "Note (facultative)"), singleLine = false)
        KeyValueRow(
            tr("Robot position", "Position du robot"),
            if (t.x != null && t.y != null) "${Format.num(t.x, 2)} / ${Format.num(t.y, 2)} m" else tr("unavailable", "indisponible"),
        )
    }, footer = {
        PrimaryPillButton(tr("Save the incident", "Enregistrer l'incident"), {
            robot.addObstacleIncident(obstacle.id, ObstacleIncident(atMs = Clock.now(), kind = kind, note = note.trim(), x = t.x, y = t.y))
            dismiss()
        }, Modifier.fillMaxWidth())
    })
}

@Composable
private fun ObstacleEditor(
    obstacle: LocalObstacle,
    robot: RobotEnvelope,
    onDismiss: () -> Unit,
    onSave: (LocalObstacle) -> Unit,
) {
    var dx by remember(obstacle) { mutableFloatStateOf(0f) }
    var dy by remember(obstacle) { mutableFloatStateOf(0f) }
    var radius by remember(obstacle) { mutableFloatStateOf(obstacle.radiusM.toFloat()) }
    var margin by remember(obstacle) { mutableFloatStateOf(obstacle.marginM.toFloat()) }
    var kind by remember(obstacle) { mutableStateOf(obstacle.kind) }
    LubaDialog(onDismissRequest = onDismiss, title = tr("Edit the obstacle", "Modifier l'obstacle"), content = {
        ChipChoice(ObstacleKind.entries.map { it to it.label }, kind, { kind = it })
        SliderRow(tr("East offset (+x)", "Décalage Est (+x)"), dx, { dx = it }, -5f..5f, valueLabel = "${Format.num(dx.toDouble(), 2)} m", steps = 99)
        SliderRow(tr("North offset (+y)", "Décalage Nord (+y)"), dy, { dy = it }, -5f..5f, valueLabel = "${Format.num(dy.toDouble(), 2)} m", steps = 99)
        KeyValueRow(tr("New position", "Nouvelle position"), "${Format.num(obstacle.x + dx, 2)} / ${Format.num(obstacle.y + dy, 2)} m")
        SliderRow(tr("Obstacle radius", "Rayon de l'obstacle"), radius, { radius = it }, 0.05f..2f, valueLabel = "${Format.num(radius.toDouble(), 2)} m", steps = 38)
        SliderRow(tr("Safety margin", "Marge de sécurité"), margin, { margin = it }, 0f..2f, valueLabel = "${Format.num(margin.toDouble(), 2)} m", steps = 39)
        val avoided = Format.num(radius.toDouble() + margin.toDouble() + robot.turnClearanceM, 2)
        KeyValueRow(tr("Avoided area", "Zone évitée"), tr("$avoided m around", "$avoided m autour"))
    }, footer = {
        PrimaryPillButton(tr("Save", "Enregistrer"), {
            onSave(obstacle.edited(x = obstacle.x + dx, y = obstacle.y + dy, radiusM = radius.toDouble(), marginM = margin.toDouble(),
                kind = kind, atMs = Clock.now()))
        }, Modifier.fillMaxWidth())
    })
}

/** Photos taken after a bumper contact (back-off then photo, Mammotion camera stream). */
@Composable
private fun ObstaclePhotosGroup(robot: RobotBle, state: RobotUi) {
    val photo = state.obstaclePhoto
    var shown by remember { mutableStateOf<ObstaclePhoto?>(null) }
    SettingsGroup(title = tr("Photos after contact (${photo.photos.size})", "Photos après contact (${photo.photos.size})")) {
        // Local mode: no photo (the video only goes through the Mammotion cloud), the robot does not wait.
        val localOnly = AccountMode.observe()
        ToggleRow(
            tr("Photograph the obstacle after the back-off", "Photographier l'obstacle après le recul"),
            photo.enabled && !localOnly,
            robot::setObstaclePhotoEnabled,
            enabled = !localOnly,
            subtitle = if (localOnly) AccountMode.message else tr(
                "After a contact, the robot backs off then waits stationary, blades stopped, up to " +
                    "${ObstaclePhotoUi.HOLD_MS / 1000} s for the photo from its camera. Requires a signed-in Mammotion account and the screen on.",
                "Après un contact, le robot recule puis attend immobile, lames arrêtées, jusqu'à " +
                    "${ObstaclePhotoUi.HOLD_MS / 1000} s la photo de sa caméra. Compte Mammotion connecté et écran allumé nécessaires.",
            ),
        )
        ObstaclePhotoCameraChoice(robot, state)
        if (photo.status.isNotBlank()) KeyValueRow(tr("Last photo", "Dernière photo"), photo.status)
        if (photo.photos.isEmpty()) InfoNote(tr("No photo yet.", "Aucune photo pour l'instant."))
        photo.photos.take(12).forEach { p ->
            val near = state.obstacles.firstOrNull { o -> listOf(p).near(o.x, o.y, o.radiusM + o.marginM).isNotEmpty() }
            Row(
                Modifier.fillMaxWidth().clickable { shown = p }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.Sm),
            ) {
                PhotoImage(p, Modifier.width(96.dp).aspectRatio(4f / 3f), maxSide = 320)
                Column(Modifier.weight(1f)) {
                    Text(SimpleDateFormat("dd/MM HH:mm:ss", I18n.locale).format(Date(p.takenAt)), style = MaterialTheme.typography.titleSmall)
                    Text(
                        tr("Contact ${p.code ?: "?"} · photo ${p.delaySeconds} s after", "Contact ${p.code ?: "?"} · photo ${p.delaySeconds} s après") +
                            (if (p.x != null && p.y != null) " · ${Format.num(p.x, 1)} / ${Format.num(p.y, 1)} m" else ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MammotionColors.TextSecondary,
                    )
                    near?.let {
                        val label = it.label.ifBlank { it.kind.label }
                        Text(
                            tr("Near: $label", "Près de : $label"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MammotionColors.TextSecondary,
                        )
                    }
                }
            }
        }
        InfoNote(
            tr(
                "Photos are included in the diagnostics archive (Service → Logs → Export all).",
                "Les photos sont incluses dans l'archive de diagnostic (Service → Journaux → Tout exporter).",
            ),
        )
    }
    shown?.let { p ->
        LubaDialog(onDismissRequest = { shown = null }, title = tr("Photo after contact", "Photo après contact"), content = {
            PhotoImage(p, Modifier.fillMaxWidth().aspectRatio(4f / 3f), maxSide = 1280)
            KeyValueRow(tr("Taken", "Prise"), SimpleDateFormat("dd/MM/yyyy HH:mm:ss", I18n.locale).format(Date(p.takenAt)))
            KeyValueRow(tr("Delay after the contact", "Délai après le contact"), "${p.delaySeconds} s")
            if (p.x != null && p.y != null) KeyValueRow(tr("Contact position", "Position du contact"), "${Format.num(p.x, 2)} / ${Format.num(p.y, 2)} m")
        })
    }
}

/** JPEG image decoded off the main thread, downscaled to [maxSide] pixels. */
@Composable
internal fun PhotoImage(photo: ObstaclePhoto, modifier: Modifier, maxSide: Int) {
    val bitmap by produceState<ImageBitmap?>(null, photo.file, maxSide) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(photo.file.path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
                BitmapFactory.decodeFile(photo.file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(modifier.clip(MaterialTheme.shapes.small).background(Color.Black), contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it, contentDescription = tr("Obstacle photo", "Photo de l'obstacle"), modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit) }
            ?: Text("…", color = Color.White)
    }
}

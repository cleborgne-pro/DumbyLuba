package fr.luba.poc.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.luba.poc.i18n.tr
import fr.luba.poc.ui.components.LubaDialog
import fr.luba.poc.ui.components.LubaTextField
import fr.luba.poc.ui.components.PrimaryPillButton
import fr.luba.poc.ui.components.SecondaryPillButton
import fr.luba.poc.ui.theme.Dimens
import kotlin.math.abs

/**
 * Area names opened from the Map sheet ([AreaNames.editorOpen]): every zone of [map] (the robot's and those added on the
 * phone) with a Rename button; [onRename] saves the name ([AreaNames.rename]).
 */
@Composable
fun AreaNamesHost(map: RobotMap, onRename: (id: Long, name: String, outline: List<Point>) -> Boolean) {
    if (!AreaNames.editorOpen) return
    var renaming by remember { mutableStateOf<MapShape?>(null) }
    var newName by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    val zones = map.shapes.filter { it.kind == ShapeKind.ZONE && it.points.size >= 3 }
        .sortedBy { MapCorrections.shapeName(it).lowercase() }
    val current = renaming
    if (current == null) {
        LubaDialog(onDismissRequest = { AreaNames.editorOpen = false }, title = tr("Area names", "Noms des zones"), content = {
            Text(tr("Names are kept on this phone (the robot does not accept names from an app) and win over the robot's. " +
                "A remapped area takes the name of the one it replaces.",
                "Les noms sont gardés sur ce téléphone (le robot n'accepte pas de nom venant d'une app) et l'emportent sur ceux du robot. " +
                "Une zone recartographiée reprend le nom de celle qu'elle remplace."),
                style = MaterialTheme.typography.bodySmall)
            if (zones.isEmpty()) Text(tr("No area on the map yet.", "Aucune zone sur la carte pour l'instant."))
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                zones.forEach { z ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(MapCorrections.shapeName(z), style = MaterialTheme.typography.bodyLarge)
                            Text(MapCorrections.squareMeters(shoelace(z.points)) +
                                if (AreaNames.appName(z.id) != null) tr(" · named in the app", " · nommée dans l'app") else "",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { renaming = z; newName = z.name.trim(); failed = false }) { Text(tr("Rename", "Renommer")) }
                    }
                }
            }
        }, footer = {
            SecondaryPillButton(tr("Close", "Fermer"), { AreaNames.editorOpen = false }, Modifier.fillMaxWidth())
        })
    } else {
        val title = newName.trim()
        val valid = title.isNotEmpty() && title != current.name.trim()
        val save = { if (onRename(current.id, title, current.points)) renaming = null else failed = true }
        LubaDialog(onDismissRequest = { renaming = null }, title = tr("Rename the area", "Renommer la zone"), content = {
            LubaTextField(newName, { newName = it.take(MapCorrections.MAX_NAME_LENGTH) }, tr("Area name", "Nom de la zone"))
            if (failed) Text(tr("The name could not be saved on the phone.", "Le nom n'a pas pu être enregistré sur le téléphone."),
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }, footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.Sm)) {
                SecondaryPillButton(tr("Cancel", "Annuler"), { renaming = null }, Modifier.weight(1f))
                PrimaryPillButton(tr("Rename", "Renommer"), { save() }, Modifier.weight(1f), enabled = valid)
            }
        })
    }
}

private fun shoelace(p: List<Point>): Double =
    abs(p.indices.sumOf { i -> val a = p[i]; val b = p[(i + 1) % p.size]; a.x * b.y - b.x * a.y }) / 2

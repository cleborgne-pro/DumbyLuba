package fr.luba.poc.ble

import fr.luba.poc.i18n.tr
import fr.luba.poc.map.AreaNames
import fr.luba.poc.map.Point

/** Area renamed in the app ([AreaNames]), whatever its source; the maps take the name at once. */
fun RobotBle.renameArea(id: Long, name: String, outline: List<Point>): Boolean {
    val ok = AreaNames.rename(id, name, outline)
    event("area_renamed", if (ok) tr("Area renamed in the app", "Zone renommée dans l'app")
        else tr("Area name could not be saved", "Le nom de la zone n'a pas pu être enregistré"), mapOf("id" to id, "ok" to ok))
    if (ok) update { it.withMammotionMap(it.mammotionMap) }
    return ok
}

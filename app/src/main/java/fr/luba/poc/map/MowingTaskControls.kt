package fr.luba.poc.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.luba.poc.i18n.tr
import fr.luba.poc.mowing.WorkWindow
import fr.luba.poc.mowing.WorkWindowSetting
import fr.luba.poc.simulation.MowRange
import fr.luba.poc.simulation.ReturnReserve
import fr.luba.poc.ui.Format
import fr.luba.poc.ui.components.InfoNote
import fr.luba.poc.ui.components.LubaRangeSlider
import fr.luba.poc.ui.components.Segmented
import fr.luba.poc.ui.components.SettingsGroup
import fr.luba.poc.ui.components.SliderRow
import fr.luba.poc.ui.components.TextAction
import fr.luba.poc.ui.components.ToggleRow
import fr.luba.poc.ui.theme.Dimens
import fr.luba.poc.ui.theme.MammotionColors
import kotlin.math.roundToInt

/**
 * Mowing task settings written whenever one of them changes (kept from one task to the next, [MowingTaskStore]), and
 * per area: selecting the zones [selected] brings back the settings last used on them (not while a route [running]);
 * a new area starts from the last task. Written for the area only once its own settings are loaded.
 */
@Composable
internal fun SaveMowingTask(store: MowingTaskStore, form: MowingTaskForm, selected: Set<Long>, running: Boolean) {
    val area = MowingTaskStore.areaKey(selected)
    var loaded by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(area) {
        if (area != null && !running) store.readArea(area)?.let(form::applyArea)
        loaded = area
    }
    val settings = form.settings()
    val target = loaded.takeIf { it == area }
    LaunchedEffect(settings, target) {
        store.write(settings)
        target?.let { store.writeArea(it, settings) }
    }
}

/**
 * Part of the route of a new mowing ([MowRange]): start at x % and stop at y % of the cutting distance. Kept only while
 * the app is open ([MowingTaskForm.rangeStart]); a resume keeps the part it started with.
 */
@Composable
internal fun RouteRangeGroup(form: MowingTaskForm) {
    val colors = MammotionColors
    val start = form.rangeStart.roundToInt()
    val stop = form.rangeStop.roundToInt()
    val whole = start <= 0 && stop >= 100
    SettingsGroup(title = tr("Part of the route", "Partie du trajet")) {
        Row(Modifier.fillMaxWidth()) {
            Text(tr("Start at / stop at", "Départ à / arrêt à"), style = MaterialTheme.typography.bodyMedium, color = colors.TextSecondary, modifier = Modifier.weight(1f))
            Text(if (whole) tr("Whole route", "Trajet entier") else "$start % – $stop %", style = MaterialTheme.typography.titleSmall, color = colors.Value)
        }
        LubaRangeSlider(
            value = form.rangeStart..form.rangeStop,
            onValueChange = { range ->
                val s = range.start.roundToInt()
                val e = range.endInclusive.roundToInt()
                if (e - s >= MowRange.MIN_PERCENT) {
                    form.rangeStart = s.toFloat()
                    form.rangeStop = e.toFloat()
                }
            },
            valueRange = 0f..100f,
            steps = 99,
        )
        InfoNote(
            if (whole) {
                tr(
                    "The whole route is mowed. Move the ends to mow only part of it, in % of the cutting distance " +
                        "(for example the rest of a mowing planned again).",
                    "Tout le trajet est tondu. Déplacez les bornes pour n'en tondre qu'une partie, en % de la distance de coupe " +
                        "(par exemple la suite d'une tonte replanifiée).",
                )
            } else {
                tr(
                    "Blades OFF up to $start % of the route, mowing up to $stop %, then return to the base. " +
                        "The duration estimate covers the whole route; this mowing is not used for estimates. " +
                        "Back to the whole route when the app restarts.",
                    "Lames arrêtées jusqu'à $start % du trajet, tonte jusqu'à $stop %, puis retour à la base. " +
                        "L'estimation de durée couvre tout le trajet ; cette tonte ne sert pas aux estimations. " +
                        "Retour au trajet entier au redémarrage de l'app.",
                )
            },
        )
        if (!whole) {
            TextAction(tr("Mow the whole route", "Tondre tout le trajet"), { form.rangeStart = 0f; form.rangeStop = 100f }, Modifier.fillMaxWidth())
        }
    }
}

/** Working hours ([WorkWindowSetting]): setting shared by all tasks. */
@Composable
internal fun WorkWindowGroup() {
    val colors = MammotionColors
    val window by WorkWindowSetting.flow.collectAsStateWithLifecycle()
    SettingsGroup(title = tr("Working hours", "Plage horaire de travail")) {
        ToggleRow(
            tr("Limit mowing hours", "Limiter les heures de tonte"),
            window.enabled,
            { WorkWindowSetting.set(window.copy(enabled = it)) },
            subtitle = if (window.enabled) tr("Mowing allowed ${window.label}", "Tonte permise de ${window.label}")
            else tr("Mowing allowed at any time", "Tonte permise à toute heure"),
        )
        if (window.enabled) {
            Row(Modifier.fillMaxWidth()) {
                Text(tr("Working hours", "Heures de travail"), style = MaterialTheme.typography.bodyMedium, color = colors.TextSecondary, modifier = Modifier.weight(1f))
                Text(window.label, style = MaterialTheme.typography.titleSmall, color = colors.TextPrimary)
            }
            val step = WorkWindow.STEP
            LubaRangeSlider(value = window.startMinutes.toFloat()..window.endMinutes.toFloat(), onValueChange = { range ->
                val start = (range.start / step).roundToInt() * step
                val end = (range.endInclusive / step).roundToInt() * step
                if (end - start >= WorkWindow.MIN_SPAN)
                    WorkWindowSetting.set(window.copy(startMinutes = start, endMinutes = end))
            }, valueRange = 0f..WorkWindow.DAY.toFloat(), steps = WorkWindow.DAY / step - 1)
            InfoNote(tr("Outside: no mowing starts; a mowing in progress stops and the robot returns to base, blades stopped " +
                "(resume possible afterwards from the interrupted point); a robot left outside is brought back to base.",
                "En dehors : aucune tonte ne démarre ; une tonte en cours s'arrête et le robot rentre à la base, lames arrêtées " +
                "(reprise possible ensuite depuis le point interrompu) ; un robot resté dehors est ramené à la base."))
        }
        InfoNote(tr("Working hours set in the Mammotion app add to these: outside that range, the robot flatly refuses " +
            "to work (self-check 23), without return to base or resume. Better disable it and keep this one.",
            "Une plage horaire réglée dans l'app Mammotion s'ajoute à celle-ci : hors de cette plage, le robot refuse " +
            "net de travailler (autodiagnostic 23), sans retour à la base ni reprise. Mieux vaut la désactiver et garder celle-ci."))
    }
}

/** Recharge thresholds: return to base then resume, minimum gap of 5 %. */
@Composable
internal fun ChargeRangeRow(low: Float, high: Float, onChange: (Float, Float) -> Unit) {
    val colors = MammotionColors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.Xs)) {
        Row(Modifier.fillMaxWidth()) {
            Text(
                tr("Battery: return / resume", "Batterie : retour / reprise"),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.TextSecondary,
                modifier = Modifier.weight(1f),
            )
            Text("${low.toInt()} % – ${high.toInt()} %", style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"), color = colors.TextPrimary)
        }
        LubaRangeSlider(value = low..high, onValueChange = { range ->
            val l = range.start.roundToInt().coerceAtMost(80).toFloat()
            val h = range.endInclusive.roundToInt().toFloat()
            if (h - l >= 5f) onChange(l, h)
        }, valueRange = 10f..100f, steps = 89)
        InfoNote(
            tr(
                "Mowing stops at ${low.toInt()} % to recharge, then resumes at the interrupted point at ${high.toInt()} %.",
                "La tonte s'arrête à ${low.toInt()} % pour recharger, puis reprend au point interrompu à ${high.toInt()} %.",
            ),
        )
    }
}

/**
 * Return reserve ("Never Die Outside"): the robot heads back as soon as its battery nears the return cost plus this
 * reserve, even above the low threshold; bounded by [ReturnReserve.range].
 */
@Composable
internal fun ReturnReserveRow(reserve: Float, low: Float, onChange: (Float) -> Unit) {
    val range = ReturnReserve.range(low.roundToInt())
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.Xs)) {
        SliderRow(tr("Return reserve", "Réserve au retour"), reserve.coerceIn(range.first.toFloat(), range.last.toFloat()),
            { onChange(it.roundToInt().toFloat()) }, range.first.toFloat()..range.last.toFloat(), valueLabel = "${reserve.roundToInt()} %",
            steps = (range.last - range.first - 1).coerceAtLeast(0), enabled = range.last > range.first)
        InfoNote(tr("Far from the base, the robot returns as soon as its battery nears the cost of the return plus ${reserve.roundToInt()} %, even above ${low.roundToInt()} %. " +
            "Between ${range.first} and ${range.last} % (never above the low threshold).",
            "Loin de la base, le robot rentre dès que sa batterie approche du coût du retour plus ${reserve.roundToInt()} %, même au-dessus de ${low.roundToInt()} %. " +
            "Entre ${range.first} et ${range.last} % (jamais au-dessus du seuil bas)."))
    }
}

/** Note of the Zamboni mode: what it does, and that its rolling U-turns are not validated on the robot yet. */
internal fun zamboniNote(): String = tr(
    "Experimental. Passes taken a few rows apart with rolling U-turns, while the mowed part advances as one block: " +
        "a stop leaves no isolated stripe. Relies on 0.35 m turns not yet validated on the robot.",
    "Expérimental. Passes prises à quelques rangs d'écart avec des demi-tours en roulant, la partie tondue avançant d'un seul bloc : " +
        "un arrêt ne laisse pas de bande isolée. Repose sur des virages de 0,35 m pas encore validés sur le robot.",
)

/** Options and note of the chosen mowing mode: Optimized note, Zamboni blocks, Spiral direction (kept while another mode
 * is chosen). */
@Composable
internal fun RouteModeOptions(form: MowingTaskForm) {
    if (form.mode == CoverageMode.SWEEP) InfoNote(
        tr(
            "Long passes joined by rolling turns, outer loops driven as one spiral: as few pivots in place as possible. " +
                "The turns use the band of the perimeter loops (7-9 recommended); the direction with the fewest pivots is chosen.",
            "Longues passes reliées par des virages en roulant, tours de bordure en une seule spirale : le moins de pivots sur place possible. " +
                "Les virages utilisent la bande des tours du périmètre (7 à 9 conseillés) ; la direction avec le moins de pivots est choisie.",
        ),
    )
    if (form.mode == CoverageMode.OPTIMIZED) InfoNote(
        tr(
            "Zigzag fitted to the shape: each part takes the direction needing the fewest U-turns.",
            "Zigzag adapté à la forme : chaque partie prend la direction qui demande le moins de demi-tours.",
        ),
    )
    if (form.mode == CoverageMode.ZAMBONI) {
        InfoNote(zamboniNote())
        // Blocks ordered in Zamboni, kept while another mode is chosen.
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.Sm)) {
            Text(tr("Zamboni blocks", "Blocs en Zamboni"), style = MaterialTheme.typography.bodyLarge)
            Segmented(ZamboniBlocks.entries.map { it to it.label }, form.zamboniBlocks, { form.zamboniBlocks = it })
        }
        InfoNote(zamboniBlocksNote(form.zamboniBlocks, form.spacing.toDouble()))
    }
    if (form.mode == CoverageMode.SPIRAL) {
        // Direction of the spiral, kept while another mode is chosen.
        Column(verticalArrangement = Arrangement.spacedBy(Dimens.Sm)) {
            Text(tr("Spiral direction", "Sens de la spirale"), style = MaterialTheme.typography.bodyLarge)
            Segmented(SpiralDirection.entries.map { it to it.label }, form.spiralDirection, { form.spiralDirection = it })
        }
        InfoNote(spiralNote(form.spiralDirection))
    }
}

/** Note of the Zamboni blocks setting: the fewest passes (and width) of a block ordered in Zamboni at this [spacing]. */
internal fun zamboniBlocksNote(blocks: ZamboniBlocks, spacing: Double): String {
    val passes = blocks.minPasses(TurnOrder.step(spacing.coerceAtLeast(0.05), TurnOptimizer.FOLLOW_RADIUS_M))
    val width = Format.num(passes * spacing, 2)
    return tr(
        "Uneven borders and no-go zones cut the zone into blocks: blocks of at least $passes passes ($width m) are mowed in Zamboni, " +
            "smaller ones in zigzag. Smaller blocks follow the uneven borders, with more short runs.",
        "Les bordures irrégulières et les zones interdites découpent la zone en blocs : les blocs d'au moins $passes passes ($width m) " +
            "sont tondus en Zamboni, les plus petits en zigzag. Des blocs plus petits suivent les bordures irrégulières, avec plus de courtes séries.",
    )
}

/** Note of the Spiral mode in its [direction]: what it does, its zigzag parts and fallback, and that its turns are not
 * validated on the robot yet. */
internal fun spiralNote(direction: SpiralDirection = SpiralDirection.FROM_EDGE): String = if (direction == SpiralDirection.FROM_CENTRE) tr(
    "Experimental. Passes parallel to the boundary, joined into a spiral driven from the centre out to the boundary without U-turns; " +
        "the centre is mowed in zigzag first, the tight corners in zigzag too, the border laps last. " +
        "A zone where the spiral would mow less is mowed in zigzag (shown in the preview). Relies on 0.35 m turns not yet validated on the robot.",
    "Expérimental. Passes parallèles au contour, reliées en spirale parcourue du centre vers le contour sans demi-tour ; " +
        "le centre est d'abord tondu en zigzag, les coins serrés aussi, les tours de bordure en dernier. " +
        "Une zone où la spirale tondrait moins est tondue en zigzag (signalé dans l'aperçu). Repose sur des virages de 0,35 m pas encore validés sur le robot.",
) else tr(
    "Experimental. Passes parallel to the boundary, joined into an inward spiral without U-turns; " +
        "the centre and the tight corners are finished in zigzag. " +
        "A zone where the spiral would mow less is mowed in zigzag (shown in the preview). Relies on 0.35 m turns not yet validated on the robot.",
    "Expérimental. Passes parallèles au contour, reliées en spirale vers l'intérieur sans demi-tour ; " +
        "le centre et les coins serrés sont finis en zigzag. " +
        "Une zone où la spirale tondrait moins est tondue en zigzag (signalé dans l'aperçu). Repose sur des virages de 0,35 m pas encore validés sur le robot.",
)

/** Spiral mode and its [direction] in the summary of the route preview. */
internal fun spiralSummary(direction: SpiralDirection): String = if (direction == SpiralDirection.FROM_CENTRE)
    tr("Spiral from the centre (experimental)", "Spirale depuis le centre (expérimental)")
    else tr("Spiral from the edge (experimental)", "Spirale depuis le bord (expérimental)")

/** Subtitle of the Lawn friendly toggle in Spiral mode, where it does not apply. */
internal fun spiralLawnNote(): String = tr(
    "Not used by Spiral: no U-turns between its rings.",
    "Non utilisé par Spirale : pas de demi-tours entre ses anneaux.")

/** Subtitle of the Lawn friendly toggle in Zamboni mode, where it cannot be turned off. */
internal fun zamboniLawnNote(): String = tr(
    "Always on in Zamboni: the order weighs duration and lawn wear.",
    "Toujours actif en Zamboni : l'ordre tient compte de la durée et de l'usure du gazon.")

package fr.luba.poc.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import fr.luba.poc.Clock
import fr.luba.poc.i18n.tr
import fr.luba.poc.map.MowingTaskStore
import fr.luba.poc.protocol.Telemetry
import fr.luba.poc.simulation.RobotRouteUi
import fr.luba.poc.ui.theme.MammotionColors
import kotlinx.coroutines.delay

/** Origin of the displayed charge reading. */
enum class ChargeSource(private val labelEn: String, private val labelFr: String) {
    CLOUD("Mammotion account", "compte Mammotion"), BLE("Bluetooth", "Bluetooth");

    val label: String get() = tr(labelEn, labelFr)
}

/** Robot on its station and powered: percentage known or not, charge finished. */
data class ChargeStatus(val percent: Int?, val source: ChargeSource = ChargeSource.CLOUD, val at: Long = 0L) {
    val full: Boolean get() = (percent ?: 0) >= 100
    val label: String get() = if (full) tr("Charge complete", "Charge terminée") else tr("Charging", "En charge")
}

/** An account reading is repeated every 30 s: beyond 3 min, the value is stale. */
const val CLOUD_CHARGE_MAX_AGE_MS = 180_000L
/** BLE publishes the device state continuously: 15 s without a report is enough to declare it silent. */
const val BLE_CHARGE_MAX_AGE_MS = 15_000L
/** A timestamp up to 10 s "in the future" stays valid (screen clock sampled every 5 s); beyond that, the clock is inconsistent. */
const val CLOCK_LEAD_TOLERANCE_MS = 10_000L

/**
 * Charge state to display. Main source: the Mammotion account telemetry (`report.dev` report read
 * through the API/MQTT: battery and charging contact). If an active BLE link publishes a more recent
 * report, it wins. A reading that is too old shows nothing: a frozen charge must not suggest that it
 * is still going on. `chargeState` 1 or 2 = charging contact established, as for docking detection.
 */
fun chargeStatus(cloud: Telemetry?, ble: Telemetry?, now: Long): ChargeStatus? {
    // Timestamp lead tolerance: the screen clock is only re-read every 5 s while a BLE report arrives every second.
    fun fresh(t: Telemetry?, maxAge: Long) = t?.takeIf { it.lastDeviceAt?.let { at -> now - at in -CLOCK_LEAD_TOLERANCE_MS..maxAge } == true }
    val c = fresh(cloud, CLOUD_CHARGE_MAX_AGE_MS)
    val b = fresh(ble, BLE_CHARGE_MAX_AGE_MS)
    val (t, source) = when {
        b != null && (c == null || (b.lastDeviceAt ?: 0L) >= (c.lastDeviceAt ?: 0L)) -> b to ChargeSource.BLE
        c != null -> c to ChargeSource.CLOUD
        else -> return null
    }
    val at = t.lastDeviceAt ?: return null
    return if (t.chargeState in setOf(1, 2)) ChargeStatus(t.battery?.coerceIn(0, 100), source, at) else null
}

/**
 * Battery threshold shown next to the level: lower threshold (return to base) when the robot is not charging, upper
 * threshold (mowing resume) when it is charging.
 */
data class BatteryThreshold(val percent: Int, val charging: Boolean) {
    /** Short form for the status pill: down arrow (return) or up arrow (resume). */
    val short: String get() = if (charging) "↑ $percent %" else "↓ $percent %"
    val label: String get() = if (charging) tr("resume at $percent %", "reprise à $percent %") else tr("return at $percent %", "retour à $percent %")
    val description: String get() =
        if (charging) {
            tr("Upper threshold: mowing resumes at $percent %", "Seuil haut : reprise de la tonte à $percent %")
        } else {
            tr("Lower threshold: return to base at $percent %", "Seuil bas : retour à la base à $percent %")
        }
    /** Battery at or below the return threshold (not charging): shown in red. */
    fun reached(battery: Int?): Boolean = !charging && battery != null && battery <= percent
}

/** Mowing in progress: its thresholds; otherwise those of the next task (Map → Mow → Task settings). */
fun batteryThreshold(charging: Boolean, route: RobotRouteUi, taskLow: Int, taskHigh: Int): BatteryThreshold {
    // End of mowing below the lower threshold: return floor; short remainder while charging: early start level.
    val low = if (route.running) route.lowWatch ?: route.returnPercent else taskLow
    val high = if (route.running) route.chargeTarget ?: route.resumePercent else taskHigh
    return BatteryThreshold(if (charging) high else low, charging)
}

/** Recharge thresholds of the next task (low, high), re-read each time the screen is shown. */
@Composable
fun rememberTaskChargeThresholds(): Pair<Int, Int> {
    val context = LocalContext.current
    return remember { MowingTaskStore(context).read().sanitized().let { it.chargeLow.toInt() to it.chargeHigh.toInt() } }
}

/** Wall clock refreshed periodically, to expire a reading that has become too old. */
@Composable
fun rememberWallClock(periodMs: Long = 5_000L): Long {
    val now by produceState(Clock.now()) {
        while (true) { delay(periodMs); value = Clock.now() }
    }
    return now
}

/** Current charge state (Mammotion account, or more recent BLE), re-evaluated over time. */
@Composable
fun rememberChargeStatus(cloud: Telemetry?, ble: Telemetry?): ChargeStatus? {
    // Reading the sampled clock re-runs the evaluation every 5 s (expiry); the comparison uses the real time.
    rememberWallClock()
    return chargeStatus(cloud, ble, Clock.now())
}

/** Gauge colour: red below 20 %, orange below 50 %, green above. */
@Composable
fun chargeColor(percent: Int?): Color = when {
    percent == null -> MammotionColors.Green
    percent < 20 -> MammotionColors.Danger
    percent < 50 -> MammotionColors.Warning
    else -> MammotionColors.Green
}

/** Thin battery bar: animated level, and a light wave running along the filled part while [animated] (charging). */
@Composable
fun ChargingBar(percent: Int?, animated: Boolean, modifier: Modifier = Modifier, mark: Int? = null) {
    val tint = chargeColor(percent)
    val track = MammotionColors.Outline
    val level by animateFloatAsState((percent ?: 0) / 100f, tween(900, easing = FastOutSlowInEasing), label = "bar")
    // No wave at rest: the bar is not redrawn every frame.
    val sweep = if (animated) rememberInfiniteTransition(label = "bar-wave")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "wave") else null
    val markColor = MammotionColors.TextPrimary
    Canvas(modifier.clip(CircleShape)) {
        drawRect(track)
        val filled = size.width * level.coerceIn(0f, 1f)
        // Threshold marker (return or resume), drawn last to stay visible over the filled part.
        fun drawMark() { mark?.takeIf { it in 1..99 }?.let { m ->
            val x = size.width * m / 100f
            drawRect(markColor.copy(alpha = 0.7f), Offset(x - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
        } }
        if (filled <= 0f) { drawMark(); return@Canvas }
        drawRect(tint, size = Size(filled, size.height))
        if (sweep != null) clipRect(right = filled) {
            val band = size.width * 0.25f
            val x = -band + (filled + band) * sweep.value
            drawRect(Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0f)), x, x + band),
                Offset(x, 0f), Size(band, size.height))
        }
        drawMark()
    }
}

/** Charging halo: rings that widen and fade around a centre (under the robot). */
fun DrawScope.drawChargingRings(center: Offset, radius: Float, phase: Float, tint: Color, rings: Int = 3) {
    repeat(rings) { i ->
        val p = (phase + i.toFloat() / rings) % 1f
        drawCircle(tint.copy(alpha = 0.28f * (1f - p)), radius * (0.55f + 0.45f * p), center, style = Stroke(radius * 0.025f))
    }
}

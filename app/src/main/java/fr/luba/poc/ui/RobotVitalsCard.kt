package fr.luba.poc.ui

import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SatelliteAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import fr.luba.poc.i18n.tr
import fr.luba.poc.ui.components.BatteryThreshold
import fr.luba.poc.ui.components.ChargeStatus
import fr.luba.poc.ui.components.ChargingBar
import fr.luba.poc.ui.components.PositionQuality
import fr.luba.poc.ui.components.batteryIcon
import fr.luba.poc.ui.components.chargeColor
import fr.luba.poc.ui.theme.Dimens
import fr.luba.poc.ui.theme.MammotionColors

/** Count-up of the percentage when a new level arrives. */
private const val PERCENT_ANIMATION_MS = 900

/**
 * Robot vitals on one compact card, whatever the state: battery (level, bar, the threshold that applies now) and
 * position quality. Charging only animates the bar and switches to the resume threshold: the status badge already
 * says "Charging", so the card keeps the same height and the map stays in place.
 */
@Composable
internal fun RobotVitalsCard(battery: Int?, charge: ChargeStatus?, threshold: BatteryThreshold, position: PositionQuality,
                             modifier: Modifier = Modifier) {
    val colors = MammotionColors
    val charging = charge != null
    val batteryTint = if (threshold.reached(battery)) colors.Danger else chargeColor(battery)
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = colors.Surface,
        border = BorderStroke(1.dp, if (charging) batteryTint.copy(alpha = 0.35f) else colors.Hairline)) {
        // Top-aligned cells of the same structure: the two values and the two captions sit on one line each.
        Row(Modifier.height(IntrinsicSize.Min).padding(vertical = Dimens.Md), verticalAlignment = Alignment.Top) {
            val shown by animateIntAsState(battery ?: 0, tween(PERCENT_ANIMATION_MS), label = "battery")
            VitalCell(
                icon = batteryIcon(battery, charging), tint = batteryTint,
                value = battery?.let { "$shown %" } ?: "—",
                caption = threshold.label.replaceFirstChar { it.uppercase() },
                captionTint = if (threshold.reached(battery)) colors.Danger else colors.TextSecondary,
                description = tr("Battery ${battery?.let { "$it %" } ?: "unknown"}, ${threshold.description}",
                    "Batterie ${battery?.let { "$it %" } ?: "inconnue"}, ${threshold.description}") +
                    (charge?.let { ", ${it.label}, ${it.source.label}" } ?: ""),
            ) {
                // Bar marker: the threshold the caption gives (return when on the move, resume when charging).
                ChargingBar(battery, animated = charging && charge?.full == false, Modifier.fillMaxWidth().height(GAUGE_HEIGHT), mark = threshold.percent)
            }
            VerticalDivider(Modifier.fillMaxHeight(), color = colors.Hairline)
            VitalCell(
                icon = Icons.Rounded.SatelliteAlt, tint = positionTint(position),
                value = position.label, caption = tr("RTK position", "Position RTK"), captionTint = colors.TextSecondary,
                description = tr("RTK position: ${position.label}", "Position RTK : ${position.label}"),
            )
        }
    }
}

@Composable
private fun positionTint(position: PositionQuality): Color = when (position) {
    PositionQuality.FIX -> MammotionColors.Green
    PositionQuality.FLOAT, PositionQuality.SINGLE -> MammotionColors.Warning
    else -> MammotionColors.TextTertiary
}

/**
 * One vital: icon and value on a line, a [GAUGE_HEIGHT] slot for an optional gauge (kept empty without one, so that
 * the captions of the two cells stay on one line), then a one-line caption.
 */
@Composable
private fun RowScope.VitalCell(icon: ImageVector, tint: Color, value: String, caption: String, captionTint: Color, description: String,
                               gauge: @Composable () -> Unit = {}) {
    Column(Modifier.weight(1f).padding(horizontal = Dimens.Lg).clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            Text(value, style = MaterialTheme.typography.titleLarge, color = MammotionColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.fillMaxWidth().height(GAUGE_HEIGHT), contentAlignment = Alignment.Center) { gauge() }
        Text(caption, style = MaterialTheme.typography.bodySmall, color = captionTint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Height of the battery bar, reserved in every cell. */
private val GAUGE_HEIGHT = 4.dp

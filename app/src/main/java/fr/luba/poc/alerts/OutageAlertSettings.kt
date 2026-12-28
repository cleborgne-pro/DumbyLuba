package fr.luba.poc.alerts

import android.content.Context
import androidx.core.content.edit

/**
 * Setting: notify prolonged outages ([KINDS]: Bluetooth, robot offline, gateway, RTK). On by default. Off: no
 * notification nor panel entry for them; the loss is still written to the event log and the robot handled as before.
 */
object OutageAlertSettings {
    private const val PREFS = "robot_local_alerts_settings"
    private const val KEY = "outage_alerts"

    /** Prolonged outages, also cancelled once the link or the FIX is back. */
    val KINDS = setOf(AlertKind.BLE_LOST, AlertKind.OFFLINE, AlertKind.GATEWAY_LOST, AlertKind.RTK_LOST)

    /** Link outages, cancelled once telemetry returns. */
    val LINK_KINDS = setOf(AlertKind.BLE_LOST, AlertKind.OFFLINE, AlertKind.GATEWAY_LOST)

    fun enabled(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun set(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY, enabled) }
    }
}

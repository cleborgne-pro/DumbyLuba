package fr.luba.poc.gateway

import fr.luba.poc.i18n.tr

/**
 * State of the gateway phone read every [GatewayWifiWatch.SAMPLE_MS]; [routerReachable] null: no router known. [bssid]:
 * the access point the phone is associated with, null when Android hides it (no precise location allowed in the
 * background, or location turned off): with several access points on one SSID it shows which one carries the gateway.
 */
data class GatewayWifiSample(
    val wifi: Boolean, val ipv4: String?, val rssiDbm: Int?, val linkMbps: Int?, val frequencyMhz: Int?,
    val screenOn: Boolean, val deviceIdle: Boolean, val listening: Boolean, val pilot: Boolean, val routerReachable: Boolean?,
    val bssid: String? = null,
) {
    fun fields(): Map<String, Any?> = mapOf("wifi" to wifi, "ipv4" to ipv4, "bssid" to bssid, "rssiDbm" to rssiDbm, "linkMbps" to linkMbps,
        "frequencyMhz" to frequencyMhz, "screenOn" to screenOn, "deviceIdle" to deviceIdle, "listening" to listening,
        "pilot" to pilot, "routerReachable" to routerReachable)
}

/** Entry to write in the [GatewayLog]. */
data class GatewayWifiEntry(val event: String, val detail: String, val fields: Map<String, Any?>)

/**
 * Decides what the gateway writes about its Wi-Fi (pure, tested on the JVM). 2026-11-29: the gateway phone, screen off and
 * no pilot connected, did not answer on its address nor announce itself for 7 minutes, until its screen was turned on;
 * nothing on the phone said why. Every sample also probes the router, which doubles as the heartbeat keeping the Wi-Fi
 * out of deep power saving. Logged: the first sample, every change of connection, address, band, screen, Doze, listener
 * or pilot, a roam to another access point (BSSID) with the signal before and after, the router no longer answering ([ROUTER_MISSES] probes in a row) and answering again with the outage length,
 * and a summary every [PERIODIC_MS].
 */
class GatewayWifiWatch {
    private var last: GatewayWifiSample? = null
    private var lastLoggedAt = 0L
    private var misses = 0
    private var outageSince: Long? = null

    fun observe(now: Long, sample: GatewayWifiSample): List<GatewayWifiEntry> {
        val entries = mutableListOf<GatewayWifiEntry>()
        val before = last
        if (before == null) entries += GatewayWifiEntry("gateway_wifi", tr("Gateway Wi-Fi: ${describe(sample)}", "Wi-Fi de la passerelle : ${describe(sample)}"), sample.fields())
        else {
            val changes = changes(before, sample)
            if (changes.isNotEmpty()) entries += GatewayWifiEntry("gateway_wifi_change", changes.joinToString(" · "), sample.fields())
        }
        when (sample.routerReachable) {
            false -> {
                misses++
                if (misses == ROUTER_MISSES) {
                    outageSince = now - (ROUTER_MISSES - 1) * SAMPLE_MS
                    entries += GatewayWifiEntry("gateway_router_unreachable",
                        tr("Router not answering ($ROUTER_MISSES probes in a row): ${describe(sample)}", "Routeur muet ($ROUTER_MISSES essais de suite) : ${describe(sample)}"), sample.fields())
                }
            }
            true -> {
                outageSince?.let { since ->
                    val seconds = (now - since) / 1000
                    entries += GatewayWifiEntry("gateway_router_reachable",
                        tr("Router answering again after about $seconds s", "Routeur de nouveau joignable après environ $seconds s"), sample.fields() + ("outageS" to seconds))
                }
                misses = 0; outageSince = null
            }
            null -> Unit
        }
        if (entries.isEmpty() && now - lastLoggedAt >= PERIODIC_MS)
            entries += GatewayWifiEntry("gateway_wifi", tr("Gateway Wi-Fi: ${describe(sample)}", "Wi-Fi de la passerelle : ${describe(sample)}"), sample.fields())
        if (entries.isNotEmpty()) lastLoggedAt = now
        last = sample
        return entries
    }

    private fun changes(a: GatewayWifiSample, b: GatewayWifiSample): List<String> = buildList {
        if (a.wifi != b.wifi) add(if (b.wifi) tr("Wi-Fi connected", "Wi-Fi connecté") else tr("Wi-Fi lost", "Wi-Fi perdu"))
        if (a.ipv4 != b.ipv4) add(tr("address ${a.ipv4 ?: "none"} → ${b.ipv4 ?: "none"}", "adresse ${a.ipv4 ?: "aucune"} → ${b.ipv4 ?: "aucune"}"))
        if (a.bssid != b.bssid && a.bssid != null && b.bssid != null)
            add(tr("roamed ${a.bssid} → ${b.bssid} (${a.rssiDbm ?: "?"} → ${b.rssiDbm ?: "?"} dBm, ${a.frequencyMhz ?: "?"} → ${b.frequencyMhz ?: "?"} MHz)",
                "itinérance ${a.bssid} → ${b.bssid} (${a.rssiDbm ?: "?"} → ${b.rssiDbm ?: "?"} dBm, ${a.frequencyMhz ?: "?"} → ${b.frequencyMhz ?: "?"} MHz)"))
        else if (a.frequencyMhz != b.frequencyMhz && a.frequencyMhz != null && b.frequencyMhz != null)
            add(tr("channel ${a.frequencyMhz} → ${b.frequencyMhz} MHz (access point changed?)", "canal ${a.frequencyMhz} → ${b.frequencyMhz} MHz (point d'accès changé ?)"))
        if (a.screenOn != b.screenOn) add(if (b.screenOn) tr("screen on", "écran allumé") else tr("screen off", "écran éteint"))
        if (a.deviceIdle != b.deviceIdle) add(if (b.deviceIdle) tr("Doze on", "Doze activé") else tr("Doze off", "Doze désactivé"))
        if (a.listening != b.listening) add(if (b.listening) tr("listening for the pilot", "écoute du pilote") else tr("NOT listening for the pilot", "écoute du pilote ARRÊTÉE"))
        if (a.pilot != b.pilot) add(if (b.pilot) tr("pilot connected", "pilote connecté") else tr("pilot gone", "pilote parti"))
    }

    companion object {
        const val SAMPLE_MS = 10_000L
        const val PERIODIC_MS = 60_000L
        const val ROUTER_MISSES = 2

        fun describe(s: GatewayWifiSample): String = buildList {
            add(if (s.wifi) "Wi-Fi ${s.ipv4 ?: "?"}" else tr("no Wi-Fi", "pas de Wi-Fi"))
            s.bssid?.let { add("AP $it") }
            s.rssiDbm?.let { add("$it dBm") }
            s.frequencyMhz?.let { add("$it MHz") }
            add(if (s.screenOn) tr("screen on", "écran allumé") else tr("screen off", "écran éteint"))
            if (s.deviceIdle) add("Doze")
            add(if (s.listening) tr("listening", "en écoute") else tr("not listening", "sans écoute"))
            if (s.pilot) add(tr("pilot connected", "pilote connecté"))
            when (s.routerReachable) { true -> add(tr("router OK", "routeur OK")); false -> add(tr("router silent", "routeur muet")); null -> Unit }
        }.joinToString(" · ")
    }
}

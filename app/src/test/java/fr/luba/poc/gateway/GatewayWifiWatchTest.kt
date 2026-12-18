package fr.luba.poc.gateway

import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-11-29: the gateway phone, screen off and no pilot connected, was unreachable for 7 minutes and left no trace.
 * [GatewayWifiWatch] decides what goes into the gateway's own [GatewayLog].
 */
class GatewayWifiWatchTest {
    private val up = GatewayWifiSample(wifi = true, ipv4 = "192.168.1.50", rssiDbm = -53, linkMbps = 65, frequencyMhz = 2437,
        screenOn = false, deviceIdle = false, listening = true, pilot = true, routerReachable = true)

    /** Detail in either language (the JVM tests may run in French). */
    private fun has(text: String, vararg parts: Pair<String, String>) = parts.all { (en, fr) -> text.contains(en) || text.contains(fr) }
    private fun events(entries: List<GatewayWifiEntry>) = entries.map { it.event }

    @Test fun firstSampleThenChangesAndAMinuteSummary() {
        val watch = GatewayWifiWatch()
        assertEquals(listOf("gateway_wifi"), events(watch.observe(0, up)))
        // Unchanged within a minute: nothing; the signal alone is not a change.
        assertEquals(emptyList<String>(), events(watch.observe(10_000, up.copy(rssiDbm = -60))))
        val gone = watch.observe(20_000, up.copy(pilot = false))
        assertEquals(listOf("gateway_wifi_change"), events(gone))
        assertTrue(gone.single().detail, has(gone.single().detail, "pilot gone" to "pilote parti"))
        assertEquals(emptyList<String>(), events(watch.observe(70_000, up.copy(pilot = false))))
        assertEquals(listOf("gateway_wifi"), events(watch.observe(80_000, up.copy(pilot = false))))
        // Access point switch shows as a channel change; screen and Doze too.
        val roam = watch.observe(90_000, up.copy(pilot = false, frequencyMhz = 5180, screenOn = true, deviceIdle = true))
        assertTrue(roam.single().detail, has(roam.single().detail, "2437 → 5180" to "2437 → 5180", "screen on" to "écran allumé", "Doze on" to "Doze activé"))
    }

    @Test fun roamBetweenAccessPointsShowsBothSignals() {
        val watch = GatewayWifiWatch()
        val first = watch.observe(0, up.copy(bssid = "aa:aa:aa:aa:aa:01", rssiDbm = -74))
        assertTrue(first.single().detail, first.single().detail.contains("AP aa:aa:aa:aa:aa:01"))
        assertEquals("aa:aa:aa:aa:aa:01", first.single().fields["bssid"])
        val roam = watch.observe(10_000, up.copy(bssid = "aa:aa:aa:aa:aa:02", rssiDbm = -55, frequencyMhz = 2462))
        assertEquals(listOf("gateway_wifi_change"), events(roam))
        assertTrue(roam.single().detail, has(roam.single().detail, "roamed aa:aa:aa:aa:aa:01 → aa:aa:aa:aa:aa:02" to "itinérance aa:aa:aa:aa:aa:01 → aa:aa:aa:aa:aa:02",
            "-74 → -55 dBm" to "-74 → -55 dBm", "2437 → 2462 MHz" to "2437 → 2462 MHz"))
        // BSSID hidden (permission withdrawn): no roam invented, the channel change is still reported.
        val hidden = watch.observe(20_000, up.copy(frequencyMhz = 2412))
        assertTrue(hidden.single().detail, has(hidden.single().detail, "2462 → 2412" to "2462 → 2412") && !hidden.single().detail.contains("roamed"))
    }

    @Test fun routerOutageLoggedOnceWithItsLength() {
        val watch = GatewayWifiWatch()
        watch.observe(0, up)
        assertEquals(emptyList<String>(), events(watch.observe(10_000, up.copy(routerReachable = false))))
        assertEquals(listOf("gateway_router_unreachable"), events(watch.observe(20_000, up.copy(routerReachable = false))))
        // Still silent: no repeat until the minute summary.
        assertEquals(emptyList<String>(), events(watch.observe(30_000, up.copy(routerReachable = false))))
        val back = watch.observe(440_000, up)
        assertEquals(listOf("gateway_router_reachable"), events(back))
        assertEquals(430L, back.single().fields["outageS"])
        // A single missed probe is not an outage.
        watch.observe(450_000, up.copy(routerReachable = false))
        assertEquals(emptyList<String>(), events(watch.observe(460_000, up)))
    }

    @Test fun listenerStoppingIsCalledOut() {
        val watch = GatewayWifiWatch()
        watch.observe(0, up)
        val lost = watch.observe(10_000, up.copy(listening = false, wifi = false, ipv4 = null))
        assertTrue(lost.single().detail, has(lost.single().detail, "NOT listening" to "ARRÊTÉE", "Wi-Fi lost" to "Wi-Fi perdu"))
    }

    @Test fun logIsCappedAndKeepsThePreviousPart() {
        val dir = Files.createTempDirectory("gateway-log").toFile()
        try {
            val log = GatewayLog(dir, maxBytes = 400, now = { 1L })
            repeat(10) { log.write("gateway_report", "event $it", mapOf("n" to it, "none" to null)) }
            assertTrue(log.file.length() <= 400)
            assertTrue(log.previous.exists() && log.previous.length() <= 400)
            val last = JSONObject(log.file.readLines().last())
            assertEquals("event 9", last.getString("detail"))
            assertEquals(9, last.getJSONObject("fields").getInt("n"))
            assertTrue(last.getJSONObject("fields").isNull("none"))
        } finally { dir.deleteRecursively() }
    }
}

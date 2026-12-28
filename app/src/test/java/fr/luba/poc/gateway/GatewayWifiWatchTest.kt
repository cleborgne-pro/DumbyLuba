package fr.luba.poc.gateway

import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wi-Fi watch events and bounded JSONL journal rotation for the gateway phone. */
class GatewayWifiWatchTest {
    private val base = GatewayWifiSample(
        wifi = true,
        ipv4 = "192.0.2.10",
        rssiDbm = -58,
        linkMbps = 72,
        frequencyMhz = 2437,
        screenOn = false,
        deviceIdle = false,
        listening = true,
        pilot = false,
        routerReachable = true,
    )

    @Test fun logsInitialSampleChangesRouterOutageAndPeriodicSummary() {
        val watch = GatewayWifiWatch()
        val first = watch.observe(0L, base)
        assertEquals(listOf("gateway_wifi"), first.map { it.event })

        // Nothing changed within the periodic window.
        assertTrue(watch.observe(10_000L, base).isEmpty())

        // Channel, address, screen, Doze, listening and pilot changes.
        val changed = watch.observe(
            20_000L,
            base.copy(
                ipv4 = "198.51.100.20",
                frequencyMhz = 5180,
                screenOn = true,
                deviceIdle = true,
                listening = false,
                pilot = true,
            ),
        )
        assertEquals(listOf("gateway_wifi_change"), changed.map { it.event })
        val detail = changed.single().detail
        assertTrue(detail, detail.contains("192.0.2.10") && detail.contains("198.51.100.20"))
        assertTrue(detail, detail.contains("2437") && detail.contains("5180"))

        // Resetting back to base logs the change only; a single silent probe does not raise an outage.
        val backToBase = watch.observe(30_000L, base.copy(routerReachable = false))
        assertEquals(listOf("gateway_wifi_change"), backToBase.map { it.event })
        val watchOutage = GatewayWifiWatch()
        watchOutage.observe(0L, base)
        assertTrue(watchOutage.observe(10_000L, base.copy(routerReachable = false)).isEmpty())
        val outage = watchOutage.observe(20_000L, base.copy(routerReachable = false))
        assertEquals(listOf("gateway_router_unreachable"), outage.map { it.event })

        val recovered = watchOutage.observe(50_000L, base.copy(routerReachable = true))
        assertEquals(listOf("gateway_router_reachable"), recovered.map { it.event })
        assertEquals(40L, recovered.single().fields["outageS"])

        // Periodic summary after 60 s without changes.
        assertTrue(watchOutage.observe(100_000L, base).isEmpty())
        val periodic = watchOutage.observe(110_000L, base)
        assertEquals(listOf("gateway_wifi"), periodic.map { it.event })
    }

    @Test fun gatewayLogWritesJsonLinesAndRotatesPastMaxBytes() {
        val dir = Files.createTempDirectory("gateway-log-test").toFile()
        try {
            var now = 1_700_000_000_000L
            val log = GatewayLog(dir, maxBytes = 180L, now = { now++ })
            repeat(5) { i -> log.write("gateway_wifi", "sample $i with padding text", mapOf("i" to i, "missing" to null)) }
            assertTrue(log.file.exists())
            assertTrue(log.previous.exists())
            val lastLine = log.file.readLines().last()
            val parsed = JSONObject(lastLine)
            assertEquals("gateway_wifi", parsed.getString("event"))
            assertEquals(4, parsed.getJSONObject("fields").getInt("i"))
            assertTrue(parsed.getJSONObject("fields").isNull("missing"))
        } finally {
            dir.deleteRecursively()
        }
    }
}

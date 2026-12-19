package fr.luba.poc.gateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gateway phone switched Wi-Fi access point and no longer reachable once reconnected. */
class GatewayRelistenTest {
    private val ap1 = GatewayRelisten.keys("100", listOf("192.0.2.20"))

    @Test fun firstReportJustRecordsTheState() {
        assertFalse(GatewayRelisten.needed(null, ap1))
        assertFalse(GatewayRelisten.needed(ap1, ap1))
    }

    @Test fun newAccessPointIsAChangeEvenWithTheSameAddress() {
        assertTrue(GatewayRelisten.needed(ap1, GatewayRelisten.keys("101", listOf("192.0.2.20"))))
        assertTrue(GatewayRelisten.needed(ap1, GatewayRelisten.keys("100", listOf("192.0.2.31"))))
        // Back after a loss (state emptied): relisten even on the same network and address.
        assertTrue(GatewayRelisten.needed(emptySet(), ap1))
    }

    @Test fun wifiLostWaitsForTheNextNetwork() {
        assertFalse(GatewayRelisten.needed(ap1, emptySet()))
        assertEquals(setOf("100/192.0.2.20", "100/198.51.100.4"), GatewayRelisten.keys("100", listOf("192.0.2.20", "198.51.100.4")))
    }
}

package fr.luba.poc.gateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A gateway phone switching Wi-Fi access points must reopen its listener and announce itself again over mDNS. */
class GatewayRelistenTest {
    @Test fun firstReportAndUnchangedStateDoNotRelisten() {
        val state = GatewayRelisten.keys("net1", listOf("192.0.2.10"))
        assertFalse(GatewayRelisten.needed(null, state))
        assertFalse(GatewayRelisten.needed(state, state))
        assertFalse(GatewayRelisten.needed(state, emptySet()))
    }

    @Test fun newNetworkOrNewAddressOrReturnAfterLossRelistens() {
        val first = GatewayRelisten.keys("net1", listOf("192.0.2.10"))
        val newAddress = GatewayRelisten.keys("net1", listOf("198.51.100.10"))
        val newNetworkSameIp = GatewayRelisten.keys("net2", listOf("192.0.2.10"))
        assertTrue(GatewayRelisten.needed(first, newAddress))
        assertTrue(GatewayRelisten.needed(first, newNetworkSameIp))
        assertTrue(GatewayRelisten.needed(emptySet(), first))
        assertEquals(setOf("net1/192.0.2.10", "net1/198.51.100.10"), GatewayRelisten.keys("net1", listOf("192.0.2.10", "198.51.100.10")))
    }
}

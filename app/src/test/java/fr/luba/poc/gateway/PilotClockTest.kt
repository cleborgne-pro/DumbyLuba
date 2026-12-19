package fr.luba.poc.gateway

import fr.luba.poc.Clock
import fr.luba.poc.proto.LubaMsgProto.LubaMsg
import fr.luba.poc.protocol.Commands
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The gateway stamps robot commands with the pilot's time (gateway 1.4 s behind → robot ignored its legs). */
class PilotClockTest {
    @After fun tearDown() { PilotClock.reset(); Clock.reset() }

    @Test
    fun thePingCarriesThePilotTime() {
        val frame = GatewayProtocol.Frame(GatewayProtocol.PING, GatewayProtocol.pilotPing(1_796_547_000_123L))
        assertEquals(1_796_547_000_123L, GatewayProtocol.pingTime(frame))
        assertNull(GatewayProtocol.pingTime(GatewayProtocol.Frame(GatewayProtocol.PING)))
    }

    @Test
    fun theFastestPingOfTheWindowSetsTheOffset() {
        // Pilot 1 400 ms ahead; pings 30, 5 and 80 ms in transit.
        PilotClock.sample(pilotTime = 10_000 + 1_400 - 30, now = 10_000)
        PilotClock.sample(pilotTime = 10_250 + 1_400 - 5, now = 10_250)
        PilotClock.sample(pilotTime = 10_500 + 1_400 - 80, now = 10_500)
        assertEquals(1_395L, Clock.commandOffsetMs)
        // Older samples leave the window.
        PilotClock.sample(pilotTime = 30_000 + 1_400 - 20, now = 30_000)
        assertEquals(1_380L, Clock.commandOffsetMs)
    }

    @Test
    fun commandsCarryThePilotTime() {
        Clock.wall = { 1_796_547_000_000L }
        PilotClock.sample(pilotTime = 1_796_547_001_400L, now = 1_796_547_000_000L)
        val sent = LubaMsg.parseFrom(Commands().movement(100, 0))
        assertEquals(1_796_547_001_400L, sent.timestamp)
    }
}

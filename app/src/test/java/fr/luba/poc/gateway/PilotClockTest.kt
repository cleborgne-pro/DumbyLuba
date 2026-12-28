package fr.luba.poc.gateway

import fr.luba.poc.Clock
import fr.luba.poc.proto.LubaMsgProto.LubaMsg
import fr.luba.poc.protocol.Commands
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pilot wall clock carried in pings, used by the gateway to stamp robot commands. */
class PilotClockTest {
    @After fun reset() {
        PilotClock.reset()
        Clock.reset()
    }

    @Test fun pingPayloadCarriesPilotTimeAndEmptyPingIsIgnored() {
        val frame = GatewayProtocol.Frame(GatewayProtocol.PING, GatewayProtocol.pilotPing(1_700_000_001_400L))
        assertEquals(1_700_000_001_400L, GatewayProtocol.pingTime(frame))
        assertNull(GatewayProtocol.pingTime(GatewayProtocol.Frame(GatewayProtocol.PING)))
    }

    @Test fun keepsFastestPingInWindowEvictsOldSamplesAndResets() {
        val base = 1_700_000_000_000L
        PilotClock.sample(base + 1_400L, now = base)
        // Slower ping arrives 200 ms late (smaller apparent offset): largest offset is kept.
        PilotClock.sample(base + 1_450L, now = base + 250L)
        assertEquals(1_400L, Clock.commandOffsetMs)
        Clock.wall = { base + 500L }
        assertEquals(base + 1_900L, Clock.commandNow())
        val msg = LubaMsg.parseFrom(Commands().movement(100, 0))
        assertEquals(base + 1_900L, msg.timestamp)

        // Past the 10 s window, the old offset is evicted.
        PilotClock.sample(base + 11_000L + 200L, now = base + 11_000L)
        assertEquals(200L, Clock.commandOffsetMs)

        PilotClock.reset()
        assertEquals(0L, Clock.commandOffsetMs)
    }

    @Test fun ignoresOutOfRangeOffsetAndHandlesGatewayClockJump() {
        val base = 1_700_000_000_000L
        PilotClock.sample(base + 500L, now = base)
        assertEquals(500L, Clock.commandOffsetMs)

        // Bogus offset beyond +-10 minutes is ignored.
        PilotClock.sample(base + PilotClock.MAX_OFFSET_MS + 2_000L, now = base + 1_000L)
        PilotClock.sample(base - PilotClock.MAX_OFFSET_MS - 1_000L, now = base + 1_000L)
        assertEquals(500L, Clock.commandOffsetMs)

        // Gateway clock jumps backwards (NTP adjustment): previous window discarded.
        PilotClock.sample(base - 2_000L + 100L, now = base - 2_000L)
        assertEquals(100L, Clock.commandOffsetMs)
    }
}

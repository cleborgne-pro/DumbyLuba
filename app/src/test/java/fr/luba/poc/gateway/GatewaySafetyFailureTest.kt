package fr.luba.poc.gateway

import fr.luba.poc.map.PhoneGravity
import fr.luba.poc.proto.LubaMsgProto.LubaMsg
import fr.luba.poc.protocol.Blufi
import fr.luba.poc.protocol.Commands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Failures of the gateway's safety reducer (audit of 2026-11-12): counted, visible, blades OFF in the safety stop. */
class GatewaySafetyFailureTest {
    private val robot = Blufi()
    private fun notification() = robot.encode(Commands().stop(), 247).single()

    private fun bladesOffSent(payloads: List<ByteArray>) =
        payloads.map { LubaMsg.parseFrom(it) }.any { it.hasDriver() && it.driver.hasMowCtrlByHand() && it.driver.mowCtrlByHand.cutKnifeCtrl == 0 }

    @Test fun listenerFailureMakesTheSafetyStopTurnTheBladesOff() {
        val safety = GatewaySafety().apply { onMessage = { error("listener bug") } }
        assertFalse(safety.bladesMayTurn)
        safety.notified(notification())
        val payloads = requireNotNull(safety.emergencyPayloads())
        assertEquals(2, payloads.size)
        assertTrue(bladesOffSent(payloads))
    }

    @Test fun reducerFailureIsCountedAndReported() {
        val reported = mutableListOf<String>()
        val safety = GatewaySafety(reduce = { _, _ -> throw IllegalStateException("reducer bug") })
            .apply { onFailure = { reported += it } }
        safety.notified(notification())
        safety.notified(notification())
        assertEquals(2, safety.telemetryFailures)
        assertTrue(safety.bladesMayTurn)
        assertEquals("${GatewaySafety.TELEMETRY_FAILURE_TEXT} (IllegalStateException)", reported.first())
        assertTrue(bladesOffSent(requireNotNull(safety.emergencyPayloads())))
    }

    @Test fun notificationsReadWithoutFailureKeepTheSafetyStopUnchanged() {
        val safety = GatewaySafety().apply { onMessage = {} }
        safety.notified(notification())
        assertEquals(0, safety.telemetryFailures)
        assertEquals(1, requireNotNull(safety.emergencyPayloads()).size)
    }

    @Test fun failureCountTravelsInTheHealthFrameWithOrWithoutGravity() {
        val health = GatewayHealth(batteryPercent = 80, telemetryFailures = 3)
        val withoutGravity = requireNotNull(GatewayHealth.decode(health.encode()))
        assertNull(withoutGravity.gravity)
        assertEquals(3, withoutGravity.telemetryFailures)
        val tilted = health.copy(gravity = PhoneGravity(0.5, -1.0, 9.7), gravityAgeMs = 40)
        val withGravity = requireNotNull(GatewayHealth.decode(tilted.encode()))
        assertEquals(40, withGravity.gravityAgeMs)
        assertEquals(3, withGravity.telemetryFailures)
        assertEquals(36, GatewayHealth(batteryPercent = 80).encode().size)
    }

    @Test fun failureCountIsAWarningForThePilot() {
        assertTrue(GatewayHealth(telemetryFailures = 2).warnings().any { "2" in it && "télémétrie" in it })
        assertTrue(GatewayHealth().warnings().none { "télémétrie" in it })
    }
}

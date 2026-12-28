package fr.luba.poc.ble

import fr.luba.poc.alerts.AlertKind
import fr.luba.poc.alerts.OutageAlertSettings
import fr.luba.poc.alerts.Severity
import fr.luba.poc.map.Point
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Alert holding during retries, immediate OFF_MAP posting, outage toggle and auto-resolution on reconnect. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RobotAlertHoldTest {
    private val bench = RobotBench(Point(5.0, 2.0), 90.0)

    @After fun tearDown() {
        OutageAlertSettings.set(bench.app, true)
        bench.close()
    }

    @Test fun `off-map alert is posted immediately even while a route is running`() {
        bench.mowingUnderway()
        bench.ble.alerts.alert(AlertKind.OFF_MAP, Severity.WARNING, "Outside mapped zones")
        bench.awaitReal(5000, "immediate OFF_MAP alert") { bench.alerted(AlertKind.OFF_MAP) }
        bench.ble.stop()
    }

    @Test fun `outage alert setting mutes prolonged outage notifications and logs it`() {
        OutageAlertSettings.set(bench.app, false)
        bench.installMap()
        bench.connect()
        bench.ble.disconnect()
        bench.until(3_000, "disconnected") { !bench.state.ready }
        bench.ble.alerts.alert(AlertKind.BLE_LOST, Severity.CRITICAL, "Link silent")
        bench.advance(25_000)
        assertFalse(bench.alerted(AlertKind.BLE_LOST))
        assertTrue(
            bench.state.events.toString(),
            bench.state.events.any { it.contains("Alerte de coupure non notifiée") },
        )
    }

    @Test fun `brief link drop resolved on reconnection without posting link restored`() {
        bench.installMap()
        bench.connect()
        bench.link.drop()
        bench.until(15_000, "reconnection") { bench.links.size == 2 && bench.state.connection == ConnectionState.Receiving }
        bench.advance(25_000)
        assertFalse(bench.alerted(AlertKind.RECOVERY))
        assertFalse(bench.alerted(AlertKind.BLE_LOST))
        assertTrue(
            bench.state.events.toString(),
            bench.state.events.any { it.contains("notifications de coupure retirées") },
        )
        bench.ble.disconnect()
    }
}

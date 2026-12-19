package fr.luba.poc.simulation

import org.junit.Assert.*
import org.junit.Test

class NativeDockingTest {
    @Test fun waitsForTheReturnStateThenTheChargingContact() {
        val dock = NativeDocking(requestedAt = 1000)
        assertEquals("Report older than the request ignored", NativeDocking.Step.Waiting, dock.observe(1500, 900, 11, 0))
        assertEquals(NativeDocking.Step.Waiting, dock.observe(2000, 1900, 11, 0))
        assertEquals(NativeDocking.Step.Returning, dock.observe(4000, 3900, 14, 0))
        assertEquals(NativeDocking.Step.Returning, dock.observe(60_000, 59_900, 14, 0))
        assertEquals(NativeDocking.Step.Docked, dock.observe(70_000, 69_900, 15, 1))
    }

    @Test fun chargingReportedLateAfterLeavingTheReturnStateIsAccepted() {
        val dock = NativeDocking(requestedAt = 0)
        dock.observe(1000, 900, 14, 0)
        assertEquals(NativeDocking.Step.Returning, dock.observe(2000, 1900, 11, 0))
        assertEquals(NativeDocking.Step.Docked, dock.observe(4000, 3900, 11, 2))
    }

    @Test fun failsWhenTheRobotNeverStartsOrStopsWithoutContact() {
        val idle = NativeDocking(requestedAt = 0)
        assertTrue(idle.observe(16_000, 15_900, 11, 0) is NativeDocking.Step.Failed)
        val stopped = NativeDocking(requestedAt = 0)
        stopped.observe(1000, 900, 14, 0)
        stopped.observe(2000, 1900, 11, 0)
        val failure = stopped.observe(8000, 7900, 11, 0)
        assertTrue(failure is NativeDocking.Step.Failed)
        assertTrue((failure as NativeDocking.Step.Failed).reason.contains("sans contact de charge"))
        val slow = NativeDocking(requestedAt = 0)
        slow.observe(1000, 900, 14, 0)
        assertTrue(slow.observe(301_000, 300_900, 14, 0) is NativeDocking.Step.Failed)
    }

    @Test fun chargingContactBeforeLeavingTheReturnStateIsNotYetSettled() {
        // 2026-10-15, 13:59:18: charge contact reported in state 14, state 11 one second later.
        val dock = NativeDocking(requestedAt = 0)
        dock.observe(1000, 900, 14, 0)
        assertEquals(NativeDocking.Step.Docked, dock.observe(41_000, 40_900, 14, 1))
        assertFalse(NativeDocking.settled(14))
        assertFalse(NativeDocking.settled(null))
        assertTrue(NativeDocking.settled(11))
        assertTrue(NativeDocking.settled(15))
    }

    /** The robot gave up (-1203) 6 cm from the approach point; asking again from there docked. */
    @Test fun aGiveUpInFrontOfTheBaseIsAskedAgainATimeoutIsNot() {
        val stopped = NativeDocking(requestedAt = 0)
        stopped.observe(1000, 900, 14, 0)
        stopped.observe(10_000, 9_900, 11, 0)
        val gaveUp = stopped.observe(16_000, 15_900, 11, 0) as NativeDocking.Step.Failed
        assertTrue(NativeDocking.retry(gaveUp, 1, 0.06))
        assertTrue(NativeDocking.retry(gaveUp, NativeDocking.MAX_ATTEMPTS - 1, 0.06))
        assertFalse("attempts used up", NativeDocking.retry(gaveUp, NativeDocking.MAX_ATTEMPTS, 0.06))
        assertFalse("wandered off", NativeDocking.retry(gaveUp, 1, 1.5))
        assertFalse("position unknown", NativeDocking.retry(gaveUp, 1, null))
        val slow = NativeDocking(requestedAt = 0)
        slow.observe(1000, 900, 14, 0)
        val timeout = slow.observe(6 * 60_000L, 6 * 60_000L - 100, 14, 0) as NativeDocking.Step.Failed
        assertFalse(NativeDocking.retry(timeout, 1, 0.06))
    }

    /** A -1203 read five minutes late stopped the resumed mowing; during the docking the watch decides. */
    @Test fun rechargeFailedOnlyStopsARouteWhenItIsNewAndNotDocking() {
        val started = 1796120551000L
        assertTrue("older than the route", NativeDocking.ignoredRouteError(-1203, 1796120222L, started, docking = false))
        assertTrue("while docking", NativeDocking.ignoredRouteError(-1203, 1796120600L, started, docking = true))
        assertFalse("new, not docking", NativeDocking.ignoredRouteError(-1203, 1796120600L, started, docking = false))
        assertFalse("another error", NativeDocking.ignoredRouteError(-1300, 1796120222L, started, docking = true))
    }
}

package fr.luba.poc.diagnostics

import fr.luba.poc.autonomy.RobotObserver
import fr.luba.poc.map.Point
import fr.luba.poc.proto.LubaMsgProto.LubaMsg
import fr.luba.poc.proto.MctrlSysProto.MctlSys
import fr.luba.poc.proto.MctrlSysProto.systemUpdateBuf_msg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiftResumeTest {
    /** 2026-11-29, Frontyard: resumes at 1795942358 and 1795942501 stopped by tilts dated 11 s and 25 s earlier. */
    @Test fun liftDatedBeforeTheStartIsStaleUnlessTheRobotIsStillLifted() {
        val startMs = 1_795_942_355_000L
        assertTrue(LiftResume.stale(1_795_942_347L, startMs, selfCheck = 10))
        assertTrue(LiftResume.stale(1_795_942_330L, startMs, selfCheck = null))
        // Robot reporting itself lifted now: still a lift.
        assertFalse(LiftResume.stale(1_795_942_347L, startMs, selfCheck = LiftResume.LIFTED_SELF_CHECK))
        // During the tracking, or within the clock tolerance: a real lift.
        assertFalse(LiftResume.stale(1_795_942_357L, startMs, selfCheck = 10))
        assertFalse(LiftResume.stale(1_795_942_354L, startMs, selfCheck = 10))
        // Robot internal clock (100403, not a date), no date or no start: cannot be judged, still a lift.
        assertFalse(LiftResume.stale(100_403L, startMs, selfCheck = 10))
        assertFalse(LiftResume.stale(null, startMs, selfCheck = 10))
        assertFalse(LiftResume.stale(1_795_942_347L, 0L, selfCheck = 10))
    }

    @Test fun automaticResumeBoundedPerMowingAndSamePlaceOnlyDuringItsRetry() {
        val tip = Point(-2.49, 17.88)
        assertEquals(LiftResume.Decision.Resume, LiftResume.decide(emptyList(), tip))
        // Lifted again at the tip before getting away from it: left to the user.
        assertTrue(LiftResume.decide(listOf(tip), Point(-2.53, 18.33)) is LiftResume.Decision.Refuse)
        // Lifted again there while retrying the segment deferred at the tip: resumed, that segment is given up.
        assertEquals(LiftResume.Decision.Resume, LiftResume.decide(listOf(tip), Point(-2.53, 18.33), retry = true))
        assertEquals(LiftResume.Decision.Resume, LiftResume.decide(listOf(tip), Point(1.48, 16.07)))
        val five = listOf(tip, Point(1.48, 16.07), Point(5.0, 13.0), Point(7.0, 12.0), Point(-1.0, 17.5))
        assertTrue(LiftResume.decide(five, Point(3.0, 15.0)) is LiftResume.Decision.Refuse)
        assertTrue(LiftResume.decide(five, Point(3.0, 15.0), retry = true) is LiftResume.Decision.Refuse)
        assertTrue(LiftResume.decide(emptyList(), null) is LiftResume.Decision.Refuse)
    }

    @Test fun robotLevelOnlyWhenItReportsNotLifted() {
        assertTrue(LiftResume.level(10))
        assertFalse(LiftResume.level(LiftResume.LIFTED_SELF_CHECK))
        assertFalse(LiftResume.level(null))
    }

    private fun history(vararg data: Long) = LubaMsg.newBuilder().setSys(MctlSys.newBuilder()
        .setSystemUpdateBuf(systemUpdateBuf_msg.newBuilder().addAllUpdateBufData(data.toList()))).build()

    /** Gateway tracking: a tilt dated before the leg started no longer stops it; a tilt during the leg still does. */
    @Test fun gatewayTrackingIgnoresATiltDatedBeforeItStarted() {
        var wall = 1_795_942_355_000L
        var urgent: String? = null
        val observer = RobotObserver({ 0L }, { wall }, { reason, _ -> urgent = reason })
        observer.accept(history(2, 23, 1, 1014, 1_795_942_000L)) // baseline
        observer.active = true
        observer.accept(history(2, 23, 2, -1004, 1_795_942_347L, 1014, 1_795_942_000L))
        assertNull(urgent)
        wall += 5_000
        observer.accept(history(2, 23, 3, -2801, 1_795_942_359L, -1004, 1_795_942_347L, 1014, 1_795_942_000L))
        assertTrue(urgent.orEmpty(), urgent.orEmpty().contains("2801"))
    }
}

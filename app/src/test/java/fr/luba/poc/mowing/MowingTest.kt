package fr.luba.poc.mowing

import fr.luba.poc.proto.LubaMsgProto.LubaMsg
import fr.luba.poc.proto.MctrlSysProto.*
import fr.luba.poc.protocol.*
import org.junit.Assert.*
import org.junit.Test

class MowingTest {
    private val config = MowConfig(listOf(123L, 456L))
    @Test fun nativeCommandsNeverContainJoystickOrBladeDriver() {
        val c = Commands()
        val route = LubaMsg.parseFrom(c.prepareMowing(config))
        assertFalse(route.hasDriver())
        assertEquals(config.zones, route.nav.bidireReqconverPath.zoneHashsList)
        assertEquals(60, route.nav.bidireReqconverPath.knifeHeight)
        assertEquals(0.3f, route.nav.bidireReqconverPath.speed)
        listOf(1, 2, 3, 4, 5, 7).forEach { action ->
            val m = LubaMsg.parseFrom(c.taskControl(action))
            assertFalse(m.hasDriver()); assertEquals(action, m.nav.todevTaskctrl.action)
            assertEquals(1, m.nav.todevTaskctrl.type)
        }
        assertEquals(1, LubaMsg.parseFrom(c.leaveDock()).nav.todevOneTouchLeavePile)
    }
    @Test fun selectedParametersReachNativePreparation() {
        val config = MowConfig(listOf(123L), heightMm = 45, checkerboard = true, spacingCm = 30, speedMps = 0.5f)
        val route = LubaMsg.parseFrom(Commands().prepareMowing(config)).nav.bidireReqconverPath
        assertEquals(45, route.knifeHeight)
        assertEquals(30, route.channelWidth)
        assertEquals(0.5f, route.speed)
        assertEquals(1, route.channelMode)
        assertEquals(90, route.towardIncludedAngle)
        val simple = LubaMsg.parseFrom(Commands().prepareMowing(config.copy(checkerboard = false))).nav.bidireReqconverPath
        assertEquals(0, simple.channelMode)
        assertEquals(0, simple.towardIncludedAngle)
    }
    @Test fun invalidParametersAreRejectedBeforeSending() {
        listOf(4, 36).forEach { width ->
            assertThrows(IllegalArgumentException::class.java) { config.copy(spacingCm = width) }
        }
        listOf(Float.NaN, Float.POSITIVE_INFINITY, 0.1f, 0.7f).forEach { speed ->
            assertThrows(IllegalArgumentException::class.java) { config.copy(speedMps = speed) }
        }
    }
    @Test fun chargingCommandsMatchDocumentedProtocolWithoutStartingMowing() {
        val c=Commands()
        val back=LubaMsg.parseFrom(c.returnToDock())
        assertEquals(5,back.nav.todevTaskctrl.action)
        assertEquals(1,back.nav.todevTaskctrl.type)
        assertEquals(0,back.nav.todevTaskctrl.result)
        assertFalse(back.hasDriver())
        val cancel=LubaMsg.parseFrom(c.cancelReturnToDock())
        assertEquals(12,cancel.nav.todevTaskctrl.action)
        assertEquals(1,cancel.nav.todevTaskctrl.type)
        val leave=LubaMsg.parseFrom(c.leaveDock())
        assertEquals(1,leave.nav.todevOneTouchLeavePile)
        assertFalse(leave.nav.hasTodevTaskctrl())
    }
    @Test fun chargeAndWorkProgressAreDecodedWithoutFakingDeviceFreshness() {
        val r = TelemetryReducer()
        r.accept(LubaMsg.newBuilder().setSys(MctlSys.newBuilder().setToappReportData(
            report_info_data.newBuilder().setDev(rpt_dev_status.newBuilder().setBatteryVal(80).setChargeState(1))
                .setWork(rpt_work.newBuilder().setProgress(35)))).build(), 1000, 1000)
        assertEquals(1, r.value.chargeState); assertEquals(35, r.value.workProgress)
        r.accept(LubaMsg.newBuilder().setSys(MctlSys.newBuilder().setToappReportData(
            report_info_data.newBuilder().setWork(rpt_work.newBuilder().setProgress(40)))).build(), 2000, 2000)
        assertEquals(1000L, r.value.lastDeviceAt); assertEquals(40, r.value.workProgress)
    }
}

package fr.luba.poc.protocol

import fr.luba.poc.proto.LubaMsgProto.LubaMsg

/** BLE is the transport; NAV missions would still hand the route over to the firmware.
 * Exceptions, each only when explicitly chosen by the caller:
 *  - the native return to base (action 5, [nativeReturn]) for docking, once the local route has driven the robot to
 *    the approach point in front of the base;
 *  - the firmware leave-dock ([leavePile]), sent once by the gateway's station exit when the robot, still on its
 *    charging contacts with a nominal self-check, ignores the exit commands ([fr.luba.poc.autonomy.PileLeave]).
 * Native mowing remains forbidden; neither exception opens the other, nor any other native action. */
object ExternalNavigationPolicy {
    const val NATIVE_RETURN_ACTION = 5
    fun allows(payload: ByteArray, nativeReturn: Boolean = false, leavePile: Boolean = false): Boolean {
        val message = LubaMsg.parseFrom(payload)
        if (!message.hasNav()) return true
        val nav = message.nav
        val allowed = if (nativeReturn) setOf(2, 4, 12, NATIVE_RETURN_ACTION) else setOf(2, 4, 12)
        return !nav.hasBidireReqconverPath() && (nav.todevOneTouchLeavePile == 0 || leavePile) &&
            (!nav.hasTodevTaskctrl() || nav.todevTaskctrl.action in allowed)
    }
}

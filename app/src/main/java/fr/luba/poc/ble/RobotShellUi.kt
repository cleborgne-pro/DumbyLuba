package fr.luba.poc.ble

import androidx.compose.runtime.Immutable

/**
 * What the app shell reads (navigation bar, global STOP bar, keep-screen-on, background search, setup steps):
 * the connection and the activities running, without the telemetry. It changes a few times per mission, whereas
 * [RobotUi] is emitted at 1 Hz at rest and 5 Hz while a route is tracked; collecting this projection keeps the
 * shell from recomposing on every position.
 */
@Immutable
data class RobotShellUi(
    val connection: ConnectionState = ConnectionState.Disconnected,
    val ready: Boolean = false,
    val viaGateway: Boolean = false,
    val scanning: Boolean = false,
    val selectedAddress: String? = null,
    val manualActive: Boolean = false,
    val routeRunning: Boolean = false,
    /** Route with blades running (mowing), as opposed to a route with blades stopped. */
    val routeCutting: Boolean = false,
    val navRunning: Boolean = false,
    /** Move with blades running (blade move test). */
    val navMowing: Boolean = false,
    val bladeTestActive: Boolean = false,
    val teachRunning: Boolean = false,
    val campaignRunning: Boolean = false,
    /** Frontal border test: positioning, then slow advance towards the outline. */
    val borderTestRunning: Boolean = false,
    /** Command cutoff test (motor watchdog): slow forward drive, then silence. */
    val silenceTestRunning: Boolean = false,
    /** Back-off of "Unblock" or of the collision lock. */
    val backingOff: Boolean = false,
    /** Return to the base driven by the Mammotion firmware. */
    val nativeReturnActive: Boolean = false,
    /** Cutting height sequence (deck motor). */
    val heightSequenceRunning: Boolean = false,
    /** Contact while driving with the joystick: the obstacle sheet opens over any screen. */
    val manualContactId: String? = null,
    /** No Mammotion map known for the connected robot (read over Bluetooth once per connection). */
    val mammotionMapEmpty: Boolean = true,
    /** Sync with the Mammotion map: between two drives the robot records or waits for its next outline. */
    val mapSyncRunning: Boolean = false,
) {
    /**
     * Activity that moves or may move the robot, its deck or its blades: the global STOP stays on screen and the
     * screen stays on. Every such activity belongs here (the frontal border test and the back-offs were missing: the
     * map hid the STOP while the robot drove towards a border or reversed).
     */
    val robotActive: Boolean
        get() = manualActive || routeRunning || navRunning || bladeTestActive || teachRunning || campaignRunning ||
            borderTestRunning || silenceTestRunning || backingOff || nativeReturnActive || heightSequenceRunning || mapSyncRunning

    companion object {
        fun from(ui: RobotUi) = RobotShellUi(
            connection = ui.connection,
            ready = ui.ready,
            viaGateway = ui.viaGateway,
            scanning = ui.scanning,
            selectedAddress = ui.selected?.address,
            manualActive = ui.manualActive,
            routeRunning = ui.robotRoute.running,
            routeCutting = ui.robotRoute.cutProgress != null,
            navRunning = ui.navTest.running,
            navMowing = ui.navTest.tonte,
            bladeTestActive = ui.bladeTestActive,
            teachRunning = ui.teach.running,
            campaignRunning = ui.campaign.running,
            borderTestRunning = ui.borderFrontal.running,
            silenceTestRunning = ui.silenceTest.running,
            backingOff = ui.unlockPending || ui.backOffPending,
            nativeReturnActive = ui.nativeReturnActive,
            heightSequenceRunning = ui.heightSequence.running,
            manualContactId = ui.manualContactId,
            mammotionMapEmpty = ui.mammotionMap.shapes.isEmpty(),
            mapSyncRunning = ui.mapSyncRunning,
        )
    }
}

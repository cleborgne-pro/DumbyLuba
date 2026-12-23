package fr.luba.poc.ble

import fr.luba.poc.diagnostics.TimingStats

/**
 * Counters of the link over the app run, read by the diagnostic campaign ([DiagnosticCampaign]): GATT write latencies,
 * logical commands completed, zero setpoints queued and completed, STOP acknowledgements, longest interval of the
 * monitor tick. A campaign starts them again from zero ([reset]), except the STOP acknowledgements.
 */
internal class LinkCounters {
    var writeTimes = TimingStats()
    var logicalCommandsCompleted = 0L
    var zeroCommandsQueued = 0L
    var zeroCommandsCompleted = 0L
    var stopAckCount = 0L
    var maxLoopDelayMs = 0L

    fun reset() {
        writeTimes = TimingStats()
        logicalCommandsCompleted = 0; zeroCommandsQueued = 0; zeroCommandsCompleted = 0
        maxLoopDelayMs = 0
    }
}

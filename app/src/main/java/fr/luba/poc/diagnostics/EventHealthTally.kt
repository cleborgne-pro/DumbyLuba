package fr.luba.poc.diagnostics

import fr.luba.poc.EventHealth

/**
 * Health of a launch ([EventHealth]) counted as its lines are written, on the log's writer thread. It replaces a parse
 * of the whole launch log at every read: the Service hub asks every 30 s, and a log of several tens of MB was read back
 * on the writer thread, delaying the lines behind it (audit of 2026-11-05, item 9). Parts trimmed by the log retention
 * stay counted: the health is that of the launch, not of what is left on disk.
 */
internal class EventHealthTally {
    private var events = 0
    private var stops = 0
    private var failures = 0
    private var linkLosses = 0
    private var lastLinkLossAt = 0L
    private var preparationTotal = 0.0
    private var preparationCount = 0

    /** Line written: [kind] of the event at [at] (wall clock), [preparationMs] for a successful route preparation. */
    fun accept(kind: String, at: Long, preparationMs: Double?) {
        events++
        when (kind) {
            "stop_request" -> stops++
            "failure" -> { failures++; linkLost(at) }
            in LINK_LOSS_KINDS -> linkLost(at)
        }
        if (preparationMs != null && preparationMs >= 0) { preparationTotal += preparationMs; preparationCount++ }
    }

    private fun linkLost(at: Long) {
        linkLosses++
        if (at > lastLinkLossAt) lastLinkLossAt = at
    }

    fun value() = EventHealth(events, stops, failures, linkLosses, lastLinkLossAt,
        if (preparationCount == 0) null else (preparationTotal / preparationCount).toLong())

    companion object {
        // "failure" is counted with the link losses in its own branch; the others only add a link loss.
        private val LINK_LOSS_KINDS = setOf("gateway_outage", "gateway_keepalive_lost", "nav_motion_starved")

        /** Duration of a successful route preparation logged by [kind] with [fields], else null. */
        fun preparationMs(kind: String, fields: Map<String, Any?>): Double? =
            if (kind != "simulation_preparation" || fields["result"]?.toString() != "READY") null
            else (fields["elapsedMs"] as? Number)?.toDouble()
    }
}

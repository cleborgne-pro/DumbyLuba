package fr.luba.poc.gateway

/**
 * Answers the gateway owes on the current channel for one kind of request (WRITE → WRITTEN, RSSI → RSSI_RESULT): one
 * per frame sent, in order. When the pilot gives up a request already sent (link keep-alive lost in a Wi-Fi cut), its
 * late answer must not be credited to the next request (audit of 2026-11-05, item 10): it is marked stale and swallowed.
 * An answer that never comes is no risk: the gateway reports a Bluetooth loss after 3 s without a GATT response.
 */
internal class OwedAnswers {
    private var owed = 0
    private var stale = 0

    /** Called before the frame leaves, so that its answer always finds it counted. */
    @Synchronized fun sent() { owed++ }

    /** True when this answer belongs to a given-up request and must not reach the pilot. */
    @Synchronized fun swallow(): Boolean {
        if (owed > 0) owed--
        if (stale == 0) return false
        stale--
        return true
    }

    /** The pilot gave up every request still unanswered. */
    @Synchronized fun giveUp() { stale = owed }

    /** New channel: the answers owed on the old one will never come. */
    @Synchronized fun reset() { owed = 0; stale = 0 }
}

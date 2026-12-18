package fr.luba.poc.gateway

/**
 * When the gateway phone must listen and announce itself again (2026-11-29: the gateway phone on the robot switched Wi-Fi
 * access point and, once reconnected, no pilot could reach it; the mDNS announcement had only been made at start).
 *
 * The Wi-Fi state is a set of `network/address` keys (IPv4 addresses of every Wi-Fi network Android reports), so a new
 * network counts as a change even when the access point hands out the same address.
 */
object GatewayRelisten {
    /** Wait for the handover to settle (old network lost, new one addressed) before listening again. */
    const val SETTLE_MS = 2_000L
    /** Consecutive accept failures after which the listener is reopened instead of retried. */
    const val ACCEPT_FAILURES = 3

    /**
     * True when the listener and the announcement must be renewed: a previous state is known ([previous] null means the
     * first report, right after the service bound its socket) and the current Wi-Fi state is addressed and different.
     * An empty [current] (Wi-Fi lost) waits for the next network.
     */
    fun needed(previous: Set<String>?, current: Set<String>): Boolean =
        previous != null && current.isNotEmpty() && current != previous

    /** State keys of one Wi-Fi network: `network/IPv4` for each address. */
    fun keys(network: String, addresses: List<String>): Set<String> = addresses.map { "$network/$it" }.toSet()
}

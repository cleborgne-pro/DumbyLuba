package fr.luba.poc.simulation

/**
 * Gateway tracking stopped by a congested Bluetooth link to the robot, not by a lost one: write queue saturated or a
 * write left unconfirmed for a moment ([fr.luba.poc.gateway.GatewayRobot.linkProblem]). The gateway has stopped the
 * robot and the link is still open, so the mission resumes by itself from the robot's real position once the link has
 * settled. Until 2026-11-30 these ended the mowing ("BLE interrupted: write queue saturated (6 frames pending)", three
 * times in one morning with the gateway phone on weak Bluetooth). A closed link or a write refused by the robot still
 * stops the mission.
 */
object LinkStall {
    /** Resumes for a congested link in one mission; beyond that the link is deemed too unstable. */
    const val MAX_RESUMES = 8
    /** Pause before the resume, for the gateway's write queue to drain. */
    const val SETTLE_MS = 5_000L

    private val MARKERS = listOf(
        "write queue saturated", "file d'écriture saturée",
        "write unconfirmed by the robot", "écriture sans confirmation du robot",
    )

    /** Stop reason sent by the gateway (either language, phone or ESP32) that is a congested link. */
    fun transient(reason: String?): Boolean = reason != null && MARKERS.any { reason.contains(it, ignoreCase = true) }
}

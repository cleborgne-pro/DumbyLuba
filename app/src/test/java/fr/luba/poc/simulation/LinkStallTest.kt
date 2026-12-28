package fr.luba.poc.simulation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Congested gateway Bluetooth stops may be resumed once the queue drains; hard link failures still stop the mission. */
class LinkStallTest {
    @Test fun matchesCongestedLinkMessagesInBothLanguages() {
        assertTrue(LinkStall.transient("BLE interrupted: write queue saturated (6 frames pending)"))
        assertTrue(LinkStall.transient("BLE interrompu : file d'écriture saturée (6 trames en attente)"))
        assertTrue(LinkStall.transient("BLE interrupted: write unconfirmed by the robot for 3.2 s"))
        assertTrue(LinkStall.transient("BLE interrompu : écriture sans confirmation du robot depuis 3,2 s"))
    }

    @Test fun rejectsHardFailuresAndUnrelatedStops() {
        assertFalse(LinkStall.transient(null))
        assertFalse(LinkStall.transient("BLE interrupted: robot Bluetooth link closed"))
        assertFalse(LinkStall.transient("BLE interrompu : liaison Bluetooth fermée"))
        assertFalse(LinkStall.transient("BLE interrupted: write refused by the robot (code 133)"))
        assertFalse(LinkStall.transient("Route deviation >30 cm"))
    }
}

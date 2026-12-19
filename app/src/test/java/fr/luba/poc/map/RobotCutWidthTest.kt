package fr.luba.poc.map

import fr.luba.poc.protocol.ModelSupport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** Cutting width and pass spacing follow the connected model (a 19 cm Yuka mini was planned as a 40 cm LUBA). */
class RobotCutWidthTest {
    @After fun reset() = Geometry.useRobot(null)

    @Test fun `Yuka mini cuts 19 cm, LUBA 2 and unknown robots 40 cm`() {
        assertEquals(0.40, Geometry.CUT_WIDTH_M, 1e-9)
        Geometry.useRobot("Yuka-MNDEMO01")
        assertEquals(0.19, Geometry.CUT_WIDTH_M, 1e-9)
        assertEquals(0.095, CoveragePlanner.ZIGZAG_LOOP_INSET_M, 1e-9)
        Geometry.useRobot("Luba-VSDEMO01")
        assertEquals(0.40, Geometry.CUT_WIDTH_M, 1e-9)
    }

    @Test fun `LUBA spacing too wide for a Yuka mini deck brought back to 12 cm, a chosen 10 cm kept`() {
        Geometry.useRobot("Yuka-MNDEMO01")
        val wide = MowingTaskForm(MowingTaskSettings(spacingM = 0.25f)).apply { fitRobot("Yuka-MNDEMO01") }
        assertEquals(0.12f, wide.spacing, 1e-6f)
        assertEquals(0.19f, wide.cutWidth, 1e-6f)
        val chosen = MowingTaskForm(MowingTaskSettings(spacingM = 0.10f)).apply { fitRobot("Yuka-MNDEMO01") }
        assertEquals(0.10f, chosen.spacing, 1e-6f)
        // LUBA: nothing forced.
        Geometry.useRobot("Luba-VSDEMO01")
        val luba = MowingTaskForm(MowingTaskSettings(spacingM = 0.30f)).apply { fitRobot("Luba-VSDEMO01") }
        assertEquals(0.30f, luba.spacing, 1e-6f)
        assertEquals(ModelSupport.LUBA_CUT_WIDTH_M.toFloat(), luba.cutWidth, 1e-6f)
    }
}

/** Robot size of the connected model: the Yuka mini is 413 mm wide, not the LUBA 2's 513 mm. */
class RobotEnvelopeActiveTest {
    @After fun reset() = Geometry.useRobot(null)

    @Test fun `the connected Yuka mini sets the envelope, the LUBA 2 otherwise`() {
        assertEquals(fr.luba.poc.obstacles.RobotEnvelope.LUBA2, fr.luba.poc.obstacles.RobotEnvelope.active)
        Geometry.useRobot("Yuka-MNDEMO01")
        assertEquals(0.413, fr.luba.poc.obstacles.RobotEnvelope.active.widthM, 1e-9)
        Geometry.useRobot("Luba-VSDEMO01")
        assertEquals(fr.luba.poc.obstacles.RobotEnvelope.LUBA2, fr.luba.poc.obstacles.RobotEnvelope.active)
    }
}

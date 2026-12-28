package fr.luba.poc.map

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings remembered per area (set of zones), the battery thresholds staying shared. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MowingTaskAreaTest {
    private val store = MowingTaskStore(ApplicationProvider.getApplicationContext())

    @Test fun `area key ignores the selection order, none without a zone`() {
        assertEquals(MowingTaskStore.areaKey(listOf(3L, 1L)), MowingTaskStore.areaKey(setOf(1L, 3L)))
        assertNull(MowingTaskStore.areaKey(emptySet()))
    }

    @Test fun `each area keeps its own settings, the recharge thresholds stay those of the last task`() {
        val back = MowingTaskStore.areaKey(setOf(7L))!!
        val front = MowingTaskStore.areaKey(setOf(8L, 9L))!!
        assertNull(store.readArea(back))
        store.writeArea(back, MowingTaskSettings(mode = CoverageMode.SPIRAL, spacingM = 0.15f, orientation = OrientationMode.MANUAL, manualAngleDeg = 40))
        store.writeArea(front, MowingTaskSettings(mode = CoverageMode.ZAMBONI, spacingM = 0.30f, borderPasses = 2))
        store.write(MowingTaskSettings(chargeLow = 30f, chargeHigh = 95f))
        val b = store.readArea(back)!!
        assertEquals(CoverageMode.SPIRAL, b.mode)
        assertEquals(0.15f, b.spacingM)
        assertEquals(40, b.manualAngleDeg)
        assertEquals(30f, b.chargeLow)
        assertEquals(95f, b.chargeHigh)
        val f = store.readArea(front)!!
        assertEquals(CoverageMode.ZAMBONI, f.mode)
        assertEquals(2, f.borderPasses)
    }
}

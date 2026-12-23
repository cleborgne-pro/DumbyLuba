package fr.luba.poc.ui.brand

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import fr.luba.poc.ui.theme.LubaTheme
import fr.luba.poc.withComposeTestActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Startup intro: it takes over from the system splash at the same icon size, ends on its own in under a second and a
 * half, and a tap anywhere skips it; no "tap to continue" prompt for an intro that never waits.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class DumbyIntroTest {
    val compose = createComposeRule()
    @get:Rule val rules: RuleChain = withComposeTestActivity(compose)

    private var finished = 0

    private fun show() {
        compose.mainClock.autoAdvance = false
        compose.setContent { LubaTheme(false) { DumbyIntro(onFinished = { finished++ }) } }
        compose.mainClock.advanceTimeByFrame()
    }

    @Test fun `first frame matches the Android 12 splash icon box`() {
        assertEquals(288.dp, introMascotSize(0f))
        assertTrue(introMascotSize(1f) < introMascotSize(0f))
    }

    @Test fun `ends on its own after the mowing pass`() {
        show()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(0, finished)
        compose.mainClock.advanceTimeBy(600)
        assertEquals(1, finished)
    }

    @Test fun `a tap skips it, without any prompt on screen`() {
        show()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("Touchez pour continuer").assertDoesNotExist()
        compose.onNodeWithText("DumbyLuba").performClick()
        assertTrue(finished >= 1)
        assertFalse(IntroTimeline.END_MS + IntroTimeline.HOLD_MS + IntroTimeline.EXIT_MS > 1_500)
    }
}

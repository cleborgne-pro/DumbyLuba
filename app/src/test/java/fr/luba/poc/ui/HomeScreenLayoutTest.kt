package fr.luba.poc.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.luba.poc.Clock
import fr.luba.poc.auth.CloudUi
import fr.luba.poc.ble.ConnectionState
import fr.luba.poc.ble.RobotUi
import fr.luba.poc.ble.SeenRobot
import fr.luba.poc.map.MapShape
import fr.luba.poc.map.Point
import fr.luba.poc.map.RobotMap
import fr.luba.poc.protocol.Telemetry
import fr.luba.poc.ui.theme.LubaTheme
import fr.luba.poc.withComposeTestActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Robot tab on short screens: the map card and its mowing button stay in view without scrolling, even while charging
 * (the former charging card pushed them below the Fold cover screen), and the robot photo is still shown. A tall phone
 * keeps the controls at the bottom. Unfolded, two columns centred in landscape, one column in portrait.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeScreenLayoutTest {
    val compose = createComposeRule()
    @get:Rule val rules: RuleChain = withComposeTestActivity(compose)

    private val map = RobotMap(listOf(MapShape(1, 0, listOf(Point(0.0, 0.0), Point(20.0, 0.0), Point(20.0, 15.0), Point(0.0, 15.0)), "Pelouse")), true)
    private val charging = RobotUi(robotMap = map, connection = ConnectionState.Receiving, ready = true, ageMs = 0,
        selected = SeenRobot("Luba-VS-DEMO", "00:00", -60),
        telemetry = Telemetry(battery = 64, chargeState = 1, lastDeviceAt = Clock.now(), rtkStatus = 4))

    /** Robot tab in [height] of page (screen minus status, STOP and tab bars), as in the app. */
    private fun show(height: Dp) {
        // Outer box: the window imposes its full height as a minimum, the page box only gets [height].
        compose.setContent { LubaTheme(false) { Box(Modifier.fillMaxSize()) { Box(Modifier.fillMaxWidth().height(height)) { HomeScreen(charging, CloudUi(), map) } } } }
        compose.waitForIdle()
    }

    private fun assertInView(text: String, height: Dp) {
        val bottom = compose.onNodeWithText(text).assertIsDisplayed().getBoundsInRoot().bottom
        assertTrue("\"$text\" ends at $bottom, below the $height page", bottom <= height)
    }

    // Fold cover screen: 475 x 751 dp, about 560 dp left once the status, STOP and tab bars are drawn.
    @Config(sdk = [35], qualifiers = "w475dp-h751dp-xxhdpi")
    @Test fun `fold cover screen while charging, map and mowing button in view`() {
        show(560.dp)
        compose.onNodeWithText("En charge").assertIsDisplayed()
        // Vitals card read as one sentence: battery, the resume threshold that applies while charging, the source.
        compose.onNodeWithContentDescription("Batterie 64 %, Seuil haut : reprise de la tonte à 90 %, En charge, Bluetooth").assertIsDisplayed()
        assertInView("Démarrer une tonte", 560.dp)
        compose.onNodeWithContentDescription("LUBA 2 AWD · ouvrir la carte").assertIsDisplayed()
    }

    // Fold unfolded: robot on the left, vitals and map on the right.
    @Config(sdk = [35], qualifiers = "w932dp-h704dp-xxhdpi")
    @Test fun `unfolded fold, robot beside its controls`() {
        show(570.dp)
        assertInView("Démarrer une tonte", 570.dp)
        val photo = compose.onNodeWithContentDescription("LUBA 2 AWD · ouvrir la carte").getBoundsInRoot()
        val button = compose.onNodeWithText("Démarrer une tonte").getBoundsInRoot()
        assertTrue("photo ${photo.right} left of the mowing button ${button.left}", photo.right <= button.left)
        // Centred in the page below the header, not stuck to its top with an empty half below.
        val centre = (photo.top + photo.bottom) / 2
        val bodyCentre = (52.dp + 570.dp) / 2
        assertTrue("photo centred at $centre, page body at $bodyCentre", centre in bodyCentre - 60.dp..bodyCentre + 20.dp)
    }

    // Fold unfolded in portrait: 704 dp wide but taller than wide, a single column like a tall phone.
    @Config(sdk = [35], qualifiers = "w704dp-h932dp-xxhdpi")
    @Test fun `unfolded fold in portrait, robot above its controls`() {
        show(798.dp)
        assertInView("Démarrer une tonte", 798.dp)
        val photo = compose.onNodeWithContentDescription("LUBA 2 AWD · ouvrir la carte").getBoundsInRoot()
        val button = compose.onNodeWithText("Démarrer une tonte").getBoundsInRoot()
        assertTrue("photo ${photo.bottom} above the mowing button ${button.top}", photo.bottom <= button.top)
        assertTrue("photo ${photo.bottom - photo.top} tall", photo.bottom - photo.top >= 300.dp)
    }

    // Tall phone: 412 x 915 dp, about 800 dp of page under the status bar, above the tab bar.
    @Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun `tall phone, controls at the bottom and robot centred above them`() {
        show(800.dp)
        val button = compose.onNodeWithText("Démarrer une tonte").assertIsDisplayed().getBoundsInRoot()
        assertTrue("mowing button ends at ${button.bottom}, not at the bottom of the 800 dp page", button.bottom in 740.dp..800.dp)
        val photo = compose.onNodeWithContentDescription("LUBA 2 AWD · ouvrir la carte").getBoundsInRoot()
        // Header 52 dp: the free space is split above the photo and under the identity instead of left at the bottom.
        assertTrue("photo top ${photo.top} stuck to the header", photo.top > 80.dp)
    }

    @Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
    @Test fun `hero height, full on a tall phone, shrunk on a short screen, never below its minimum`() {
        val column = 380.dp
        val natural = column / 1.55f
        assertTrue(heroHeight(1000.dp, column, COMPACT_BELOW_HERO) == natural)
        val short = heroHeight(560.dp, column, COMPACT_BELOW_HERO)
        assertTrue("$short", short < natural && short >= HERO_MIN_HEIGHT)
        assertTrue(heroHeight(300.dp, column, COMPACT_BELOW_HERO) == HERO_MIN_HEIGHT)
    }
}

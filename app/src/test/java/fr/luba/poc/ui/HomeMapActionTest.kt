package fr.luba.poc.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import fr.luba.poc.auth.CloudUi
import fr.luba.poc.ble.ConnectionState
import fr.luba.poc.ble.RobotUi
import fr.luba.poc.ble.SeenRobot
import fr.luba.poc.map.MapShape
import fr.luba.poc.map.Point
import fr.luba.poc.map.RobotMap
import fr.luba.poc.ui.theme.LubaTheme
import fr.luba.poc.withComposeTestActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Main action of the "My map" card: start a mowing with a map; without one, the step that leads to a map (read the robot
 * map when it is linked, connect it otherwise) instead of a mowing that cannot start.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class HomeMapActionTest {
    val compose = createComposeRule()
    @get:Rule val rules: RuleChain = withComposeTestActivity(compose)

    private val lawn = RobotMap(listOf(MapShape(1, 0, listOf(Point(0.0, 0.0), Point(20.0, 0.0), Point(20.0, 15.0), Point(0.0, 15.0)), "Pelouse")), true)
    private val linked = RobotUi(connection = ConnectionState.Receiving, ready = true, ageMs = 0, selected = SeenRobot("Luba-VSDEMO01", "AA:BB:CC:DD:EE:FF", -60))
    private val calls = mutableListOf<String>()

    private fun show(state: RobotUi, map: RobotMap) {
        compose.setContent {
            LubaTheme(false) {
                Box(Modifier.fillMaxSize()) {
                    HomeScreen(state, CloudUi(), map, onStartMowing = { calls += "mow" }, onFetch = { calls += "fetch" }, onOpenRobot = { calls += "robot" })
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun `with a map, start mowing`() {
        show(linked.copy(robotMap = lawn), lawn)
        compose.onNodeWithText("Démarrer une tonte").assertIsDisplayed().performClick()
        assertEquals(listOf("mow"), calls)
    }

    @Test fun `no map and the robot linked, read its map`() {
        show(linked, RobotMap())
        compose.onNodeWithText("Démarrer une tonte").assertDoesNotExist()
        compose.onNodeWithText("Lire la carte du robot").assertIsDisplayed().performClick()
        assertEquals(listOf("fetch"), calls)
    }

    @Test fun `no map and no robot, connect it`() {
        show(RobotUi(), RobotMap())
        compose.onNodeWithText("Démarrer une tonte").assertDoesNotExist()
        compose.onNodeWithText("Connecter le robot").assertIsDisplayed().performClick()
        assertEquals(listOf("robot"), calls)
    }
}

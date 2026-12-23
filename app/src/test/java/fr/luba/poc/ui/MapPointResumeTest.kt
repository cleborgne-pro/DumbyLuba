package fr.luba.poc.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import fr.luba.poc.ble.ConnectionState
import fr.luba.poc.ble.RobotUi
import fr.luba.poc.ble.SeenRobot
import fr.luba.poc.map.MapScreen
import fr.luba.poc.map.MapShape
import fr.luba.poc.map.Point
import fr.luba.poc.map.RobotMap
import fr.luba.poc.protocol.Telemetry
import fr.luba.poc.simulation.PointResume
import fr.luba.poc.simulation.SimulationSession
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
 * Resume of an interrupted move to a point (audit of 2026-11-05): "Resume" drove the robot again at once, without the
 * supervision and off-map confirmations the move asks for, and without drawing its path. It now reopens the move
 * panel on the same destination, where both confirmations are required again.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h800dp-xxhdpi")
class MapPointResumeTest {
    val compose = createComposeRule()
    @get:Rule val rules: RuleChain = withComposeTestActivity(compose)

    private val robot = SeenRobot("Luba-VSDEMO01", "AA:BB:CC:DD:EE:FF", -50)
    private val zone = MapShape(1, 0, listOf(Point(0.0, 0.0), Point(12.0, 0.0), Point(12.0, 8.0), Point(0.0, 8.0)), "Pelouse")
    private val state = RobotUi(robotMap = RobotMap(listOf(zone), true, "test"), connection = ConnectionState.Receiving, ready = true,
        selected = robot, telemetry = Telemetry(battery = 80, x = 3.0, y = 4.0, heading = 0.0, robotState = 11),
        pointResume = PointResume(robot.address, Point(9.0, 4.0), 0L, "STOP manuel"))

    @Test fun `resume reopens the move panel with its confirmations instead of driving at once`() {
        var started = 0
        compose.setContent { LubaTheme(false) { Box(Modifier.fillMaxSize()) {
            MapScreen(state, SimulationSession(), onFetchMap = {}, onOpenRobot = {}, onOpenAccount = {}, onBack = {},
                onStartPointNavigation = { started++ })
        } } }
        compose.waitForIdle()
        compose.onNodeWithText("Déplacement au point interrompu").assertExists()
        compose.onNodeWithText("Reprendre").performClick()
        compose.waitForIdle()
        assertEquals("no move without the confirmations", 0, started)
        compose.onNodeWithText("Déplacer à un point").assertExists()
        compose.onNodeWithText("Je supervise le déplacement, zone dégagée et arrêt accessible").assertExists()
        compose.onNodeWithText("Aller au point").assertIsNotEnabled()
    }
}

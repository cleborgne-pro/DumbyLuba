package fr.luba.poc.manual

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import fr.luba.poc.ble.ConnectionState
import fr.luba.poc.ble.RobotBle
import fr.luba.poc.ble.RobotUi
import fr.luba.poc.ble.SeenRobot
import fr.luba.poc.camera.LiveCamera
import fr.luba.poc.ui.theme.LubaTheme
import fr.luba.poc.withComposeTestActivity
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Manual control while the supervision box is not ticked: the joysticks are locked, so the idle "Joystick ready" status
 * is not shown under the hint that says how to unlock them; a stop or refusal reason still is.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class JoystickPanelStatusTest {
    val compose = createComposeRule()
    @get:Rule val rules: RuleChain = withComposeTestActivity(compose)

    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val robot by lazy { RobotBle(ApplicationProvider.getApplicationContext()) }

    // Static camera view: LiveCamera is a process-wide object that another class may have left changed.
    @Before fun staticCamera() {
        LiveCamera.setVisible(context, true); LiveCamera.relevant = true; LiveCamera.eligible = false; LiveCamera.blocked = ""
    }
    @After fun reset() { LiveCamera.relevant = false; Snapshot.sendApplyNotifications() }

    private fun show(ui: RobotUi) {
        compose.setContent { LubaTheme(false) { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { JoystickPanel(robot, ui) } } }
        compose.waitForIdle()
    }

    private fun linked(status: String? = null) = RobotUi(connection = ConnectionState.Receiving, ready = true,
        selected = SeenRobot("Luba-VSDEMO01", "AA:BB:CC:DD:EE:FF", -60)).let { if (status != null) it.copy(manualStatus = status) else it }

    @Test fun `locked joysticks, the idle status is left out until supervision is ticked`() {
        show(linked())
        compose.onNodeWithText("Cochez « Je supervise le robot » pour déverrouiller les joysticks.").assertExists()
        compose.onNodeWithText("Joystick prêt — lames OFF").assertDoesNotExist()
        compose.onNodeWithText("Je supervise le robot").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Joystick prêt — lames OFF").assertExists()
    }

    @Test fun `locked joysticks, a stop reason stays shown`() {
        show(linked("Pilotage refusé : robot verrouillé"))
        compose.onNodeWithText("Pilotage refusé : robot verrouillé").assertExists()
    }

    @Test fun `idle status from another language stays hidden until unlocked and shows in current language`() {
        show(linked("Joystick ready — blades OFF"))
        compose.onNodeWithText("Joystick ready — blades OFF").assertDoesNotExist()
        compose.onNodeWithText("Joystick prêt — lames OFF").assertDoesNotExist()
        compose.onNodeWithText("Je supervise le robot").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Joystick prêt — lames OFF").assertExists()
    }
}

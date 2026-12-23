package fr.luba.poc.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import fr.luba.poc.ui.components.LocalRobotStop
import fr.luba.poc.ui.components.LubaDialog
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
 * A modal dialog covers the global STOP bar (audit of 2026-11-05: the charging station dialog stayed open while its
 * route drove the robot): while the robot may move, every dialog offers the global STOP itself.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class DialogStopTest {
    val compose = createComposeRule()
    @get:Rule val rules: RuleChain = withComposeTestActivity(compose)

    @Test fun `a dialog offers the global STOP while the robot may move, and only then`() {
        var stops = 0
        var moving by mutableStateOf(true)
        compose.setContent { LubaTheme(false) {
            CompositionLocalProvider(LocalRobotStop provides if (moving) ({ stops += 1 }) else null) {
                LubaDialog(onDismissRequest = {}, title = "Station de charge", content = { Text("Contenu") })
            }
        } }
        compose.onNodeWithText("STOP").performClick()
        assertEquals(1, stops)
        moving = false
        compose.waitForIdle()
        compose.onNodeWithText("STOP").assertDoesNotExist()
        compose.onNodeWithText("Contenu").assertExists()
    }
}

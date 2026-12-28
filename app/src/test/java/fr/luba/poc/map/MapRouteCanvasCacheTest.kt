package fr.luba.poc.map

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import fr.luba.poc.ble.RobotUi
import fr.luba.poc.protocol.Telemetry
import fr.luba.poc.simulation.MowRange
import fr.luba.poc.simulation.RobotRouteUi
import fr.luba.poc.simulation.SimulationUi
import fr.luba.poc.ui.theme.LubaTheme
import fr.luba.poc.withComposeTestActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** [MapRouteCanvas] static layer stays cached across 5 Hz telemetry emissions, pans and rotations. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class MapRouteCanvasCacheTest {
    private lateinit var compose: AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>
    @get:Rule val rules: RuleChain = withComposeTestActivity(createAndroidComposeRule<ComponentActivity>().also { compose = it })

    private val zone1 = MapShape(1L, 0, listOf(Point(0.0, 0.0), Point(10.0, 0.0), Point(10.0, 8.0), Point(0.0, 8.0)), "Zone 1")
    private val zone2 = MapShape(2L, 0, listOf(Point(12.0, 0.0), Point(18.0, 0.0), Point(18.0, 6.0), Point(12.0, 6.0)), "Zone 2")
    private val map = RobotMap(listOf(zone1, zone2))
    private val bounds = MapBounds.of(map.shapes.flatMap { it.points })

    private fun renderFrame() {
        compose.waitForIdle()
        ShadowLooper.idleMainLooper()
        val root = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(root.width.coerceAtLeast(1), root.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        root.draw(AndroidCanvas(bmp))
    }

    @Test fun staticLayerSkipsTelemetryPanAndRotationAndRedrawsOnZoomOrSelection() {
        var robotUi by mutableStateOf(RobotUi(robotMap = map))
        var camera by mutableStateOf(MapCamera(zoom = 1.0))
        var selected by mutableStateOf(setOf(1L))
        var preview by mutableStateOf<Preview?>(null)
        var range by mutableStateOf<MowRange?>(null)
        var staticDraws = 0

        compose.setContent {
            LubaTheme(false) {
                val follow = rememberRobotFollow()
                val pointMove = remember { PointMoveState() }
                val pointTarget = remember { PointTarget() }
                val geometry = remember { LiveGeometry() }
                Box(Modifier.fillMaxSize()) {
                    MapRouteCanvas(
                        map = map,
                        selected = selected,
                        camera = { camera },
                        follow = follow,
                        bounds = bounds,
                        viewportTop = 40f,
                        viewportBottom = 40f,
                        state = robotUi,
                        sim = SimulationUi(),
                        preview = preview,
                        mapBase = null,
                        cutWidth = 0.4f,
                        extraLayers = emptySet(),
                        heatShown = false,
                        signalView = SignalReliefView(SurveySignal.WIFI, emptyList(), null, shading = false),
                        accesses = emptyList(),
                        draftAccess = emptyList(),
                        showingRobotRoute = true,
                        simWheels = WheelTravel(0.0, 0.0),
                        resumeSkip = null,
                        pointMove = pointMove,
                        pointTarget = pointTarget,
                        demo = false,
                        recoveryPoints = emptyList(),
                        zoneNameLabels = emptyList(),
                        routeGeometry = geometry,
                        coverageLayer = null,
                        paint = null,
                        range = range,
                        onStaticDraw = { staticDraws++ },
                    )
                }
            }
        }
        renderFrame()
        val initialDraws = staticDraws
        assertTrue("Expected initial draw of static layer", initialDraws >= 1)

        // 5 Hz telemetry and robot trail emissions keep static layer untouched.
        robotUi = robotUi.copy(
            telemetry = Telemetry(x = 2.0, y = 3.0, heading = 45.0),
            robotRoute = RobotRouteUi(started = true, running = true, trail = listOf(Point(1.0, 1.0), Point(2.0, 3.0))),
        )
        renderFrame()
        assertEquals(initialDraws, staticDraws)

        // Panning and rotating move only the GPU container graphicsLayer.
        camera = camera.copy(offset = Point(35.0, -20.0), rotation = 25.0)
        renderFrame()
        assertEquals(initialDraws, staticDraws)

        // Zooming updates scale-dependent stroke widths on the static layer.
        camera = camera.copy(zoom = 2.0)
        renderFrame()
        val afterZoom = staticDraws
        assertTrue("Expected static redraw on zoom", afterZoom > initialDraws)

        // Selection and preview changes redraw the static layer.
        selected = setOf(1L, 2L)
        renderFrame()
        val afterSelect = staticDraws
        assertTrue("Expected static redraw on zone selection", afterSelect > afterZoom)

        preview = Preview(
            runs = listOf(listOf(Point(1.0, 1.0), Point(9.0, 1.0))),
            meters = 8.0,
            angle = 0,
            connectors = 0,
            mode = CoverageMode.LINES,
        )
        renderFrame()
        val afterPreview = staticDraws
        assertTrue("Expected static redraw on preview change", afterPreview > afterSelect)

        // Changing MowRange draws only in the dynamic layer; MapStaticLayer stays cached.
        range = MowRange(25.0, 75.0)
        renderFrame()
        assertEquals(afterPreview, staticDraws)
    }
}

package fr.luba.poc

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A tapped notification opens the notifications panel once (audit of 2026-11-05): the activity recreated by a fold,
 * a rotation or a language change keeps its intent, and reopened the panel over the STOP bar every time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityLaunchRequestTest {
    @Test fun `a notification request is handled at the first creation only, not after a recreation`() {
        val intent = Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java).putExtra("local_alerts", true)
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        assertEquals(1, controller.get().alertRequests)
        controller.recreate()
        assertEquals(0, controller.get().alertRequests)
    }
}

package fr.luba.poc.auth

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** Clock of a cloud map reading (DumbyLuba#3): the time spent sending a command is not counted. */
class ReadingClockTest {
    @Test fun `time spent sending is excluded, failed sends included`() = runBlocking {
        var t = 1_000L
        val clock = ReadingClock { t }
        t += 500
        clock.excluding { t += 60_000 }
        assertEquals(1_500L, clock.now())
        try { clock.excluding { t += 2_000; error("refused") }; fail("failure kept") } catch (_: IllegalStateException) {}
        t += 300
        assertEquals("only the wait for the robot counts", 1_800L, clock.now())
    }
}

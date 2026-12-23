package fr.luba.poc.ui

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

/** Times shown to people (status sheet, last contact, interrupted task) carry no milliseconds; diagnostics keep them. */
class FormatClockTest {
    private val at = LocalDateTime.of(2026, 11, 6, 14, 32, 5, 123_000_000).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun `clock without milliseconds, with or without seconds`() {
        assertEquals("14:32:05", Format.clock(at))
        assertEquals("14:32", Format.clock(at, seconds = false))
    }

    @Test fun `diagnostic time keeps the milliseconds`() {
        assertEquals("14:32:05.123", Format.time(at))
    }
}

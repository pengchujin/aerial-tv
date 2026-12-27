package app.orchard.tv.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeatherAgeTest {
    private val hour = 60 * 60 * 1000L
    private val reading = WeatherNow(12, WeatherKind.Clear, day = true, readAt = 1_000_000_000L)

    @Test
    fun aFreshReadingShowsNoAge() {
        assertNull(Weather.hoursOld(reading, reading.readAt + 2 * hour + 59 * 60_000L))
    }

    @Test
    fun anOldReadingShowsWholeHours() {
        assertEquals(3, Weather.hoursOld(reading, reading.readAt + 3 * hour))
        assertEquals(11, Weather.hoursOld(reading, reading.readAt + 11 * hour + 59 * 60_000L))
    }

    /** Booted at yesterday's time, read, then the network moved the clock 17 hours on (issue #2153). */
    @Test
    fun aClockSetForwardKeepsTheReadingsAge() {
        val readAt = 1_000_000_000L
        val jump = 17 * hour
        assertEquals(readAt + jump, Weather.readAtAfterClockSet(readAt, 30_000L, readAt + 43_000L + jump, 73_000L))
    }

    @Test
    fun aClockSetBackKeepsTheReadingsAge() {
        val readAt = 1_000_000_000L
        assertEquals(readAt - hour, Weather.readAtAfterClockSet(readAt, 30_000L, readAt - hour + 5_000L, 35_000L))
    }

    @Test
    fun aSmallCorrectionLeavesItAlone() {
        assertNull(Weather.readAtAfterClockSet(1_000_000_000L, 30_000L, 1_000_000_000L + 5_000L + 2_000L, 35_000L))
    }
}

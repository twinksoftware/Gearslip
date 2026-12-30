package app.seb3thehacker.gearslip.car

import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** New York on 29 December 2026: dawn's golden hour near 11:57 UTC, sunset near 21:39 UTC. */
class SunClockTest {
    private fun night(time: String) = SunClock.isNight(Instant.parse("2026-12-29T${time}:00Z"), 40.71, -74.01)

    @Test fun duskStartsBeforeSunset() {
        assertFalse(night("21:10"))
        assertTrue(night("21:35"))
    }

    @Test fun dayStartsAfterTheGoldenHourBegins() {
        assertTrue(night("11:55"))
        assertFalse(night("12:25"))
    }

    @Test fun middayAndMidnight() {
        assertFalse(night("17:00"))
        assertTrue(night("05:00"))
    }
}

package app.seb3thehacker.gearslip

import app.seb3thehacker.gearslip.car.UnitSystem
import app.seb3thehacker.gearslip.host.convertDistance
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class UnitSystemTest {
    @Test
    fun regionsPickTheirOwnMix() {
        assertEquals(UnitSystem.US, UnitSystem.forRegion("US"))
        assertEquals(UnitSystem.UK, UnitSystem.forRegion("GB"))
        assertEquals(UnitSystem.UK, UnitSystem.forRegion("JE"))
        assertEquals(UnitSystem.METRIC, UnitSystem.forRegion("IE"))
        assertEquals(UnitSystem.METRIC, UnitSystem.forRegion(""))
    }

    @Test
    fun androidTemperaturePreferenceWins() {
        assertEquals(UnitSystem.UK.copy(fahrenheit = true), UnitSystem.forRegion("GB", "fahrenhe"))
        assertEquals(UnitSystem.US.copy(fahrenheit = false), UnitSystem.forRegion("US", "celsius"))
        assertEquals(UnitSystem.UK, UnitSystem.forLocale(Locale.forLanguageTag("en-GB")))
        assertEquals(UnitSystem.METRIC.copy(fahrenheit = true), UnitSystem.forLocale(Locale.forLanguageTag("de-DE-u-mu-fahrenhe")))
    }

    @Test
    fun ukShortDistancesAreInYards() {
        val was = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            assertEquals("300 yd", convertDistance(274.0, UnitSystem.UK))
            assertEquals("0.3 mi", convertDistance(500.0, UnitSystem.UK))
            assertEquals("350 ft", convertDistance(100.0, UnitSystem.US))
            assertEquals("0.2 mi", convertDistance(274.0, UnitSystem.US))
            assertEquals("270 m", convertDistance(274.0, UnitSystem.METRIC))
        } finally {
            Locale.setDefault(was)
        }
    }
}

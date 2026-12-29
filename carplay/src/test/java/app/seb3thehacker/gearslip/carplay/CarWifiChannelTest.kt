package app.seb3thehacker.gearslip.carplay

import app.seb3thehacker.gearslip.carplay.net.CarWifiChannel
import app.seb3thehacker.gearslip.carplay.net.CarWifiChannel.AccessPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarWifiChannelTest {
    private val seen =
        listOf(
            AccessPoint("Car", "02:00:00:00:00:01", 2412),
            AccessPoint("Other", "02:00:00:00:00:02", 5745),
            AccessPoint("Car", "02:00:00:00:00:03", 5745),
        )

    @Test
    fun `the car's 5 GHz channel becomes a frequency`() {
        assertEquals(5745, CarWifiChannel.preferredMhz(149))
        assertEquals(5220, CarWifiChannel.preferredMhz(44))
    }

    @Test
    fun `no preference without a 5 GHz channel`() {
        assertNull(CarWifiChannel.preferredMhz(null))
        assertNull(CarWifiChannel.preferredMhz(0))
        assertNull(CarWifiChannel.preferredMhz(6))
    }

    @Test
    fun `picks the car's own access point on that channel`() {
        assertEquals("02:00:00:00:00:03", CarWifiChannel.pick(seen, "Car", 5745))
        assertNull(CarWifiChannel.pick(seen, "Car", 5220))
    }
}

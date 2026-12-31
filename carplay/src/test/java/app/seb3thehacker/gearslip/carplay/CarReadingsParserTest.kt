package app.seb3thehacker.gearslip.carplay

import app.seb3thehacker.gearslip.carplay.iap2.CarReadingsParser
import app.seb3thehacker.gearslip.carplay.iap2.Iap2Csm
import org.junit.Assert.assertEquals
import org.junit.Test

/** Made-up sentences: a car outside JYP's building in Seoul. */
class CarReadingsParserTest {
    private fun sentence(body: String) = "$" + body + "*%02X".format(body.fold(0) { sum, c -> sum xor c.code }) + "\r\n"

    private fun location(vararg sentences: String) = Iap2Csm.string(0, sentences.joinToString(""))

    @Test
    fun readsAPosition() {
        val body =
            location(
                sentence("GPGGA,120000,3731.2600,N,12707.5200,E,1,08,0.9,38.0,M,,M,,"),
                sentence("GPRMC,120000,A,3731.2600,N,12707.5200,E,10.0,90.0,291226,,"),
            )
        val readings = CarReadingsParser.location(body, CarReadings())
        assertEquals(37.521, readings.latitude!!, 1e-6)
        assertEquals(127.12533333, readings.longitude!!, 1e-6)
        assertEquals(38.0, readings.altitude!!, 0.0)
        assertEquals(8, readings.satellites)
        assertEquals(5.14444, readings.speed!!, 1e-6)
        assertEquals(90.0, readings.heading!!, 0.0)
        assertEquals(listOf("GPGGA", "GPRMC"), CarReadingsParser.sentenceNames(body))
    }

    @Test
    fun takesTheNewestWheelSpeed() {
        val body = location(sentence("PASCD,100.0,C,3,0,2,0.0,11.5,0.1,12.5"))
        assertEquals(12.5, CarReadingsParser.location(body, CarReadings()).wheelSpeed!!, 0.0)
    }

    @Test
    fun keepsTheLastReadingWhenThereIsNoFixOrTheSentenceIsDamaged() {
        val before = CarReadings(latitude = 1.0)
        val noFix = location(sentence("GPGGA,120000,,,,,0,00,,,M,,M,,"))
        val damaged = location("\$GPGGA,120000,3731.2600,N,12707.5200,E,1,08,0.9,38.0,M,,M,,*00\r\n")
        assertEquals(before, CarReadingsParser.location(noFix, before))
        assertEquals(before, CarReadingsParser.location(damaged, before))
    }

    @Test
    fun speedIsTheFasterOfWheelsAndSatellites() {
        val wheels = sentence("PASCD,100.0,C,3,0,1,0.0,0.0")
        val moving = sentence("GPRMC,120000,A,3731.2600,N,12707.5200,E,010.0,090.0,010126,,,A")
        assertEquals(0.0, CarReadingsParser.speed(location(wheels))!!, 0.0)
        assertEquals(5.14444, CarReadingsParser.speed(location(wheels + moving))!!, 1e-6)
        assertEquals(null, CarReadingsParser.speed(location(sentence("GPGGA,120000,,,,,0,00,,,M,,M,,"))))
    }

    @Test
    fun readsVehicleStatus() {
        val body = Iap2Csm.u16(3, 325) + Iap2Csm.u16(4, 0xFFFB) + Iap2Csm.u8(6, 0)
        assertEquals(
            CarReadings(rangeKm = 325, outsideCelsius = -5, rangeWarning = false),
            CarReadingsParser.vehicleStatus(body, CarReadings()),
        )
    }
}

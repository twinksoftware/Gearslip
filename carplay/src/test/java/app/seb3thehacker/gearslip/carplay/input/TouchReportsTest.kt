package app.seb3thehacker.gearslip.carplay.input

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchReportsTest {
    /** A Digitizer page, [fingers] finger usages and a 16-bit report size: enough to be read. */
    private fun touchScreen(fingers: Int): ByteArray {
        val finger = byteArrayOf(0x09, 0x22, 0x75, 0x10)
        return (0 until fingers).fold(byteArrayOf(0x05, 0x0D)) { bytes, _ -> bytes + finger }
    }

    /** The Consumer page: buttons, not a touch screen. */
    private val buttons = byteArrayOf(0x05, 0x0C, 0x75, 0x01)

    @Test
    fun onlyAScreenWithOneFingerCountsAsOneFinger() {
        assertTrue(TouchReports.reportsOneFinger(listOf(touchScreen(1), buttons)))
        assertFalse(TouchReports.reportsOneFinger(listOf(touchScreen(2), buttons)))
    }

    @Test
    fun aCarWithNoTouchScreenIsNotCalledOneFinger() {
        assertFalse(TouchReports.reportsOneFinger(listOf(buttons)))
        assertFalse(TouchReports.reportsOneFinger(emptyList()))
    }
}

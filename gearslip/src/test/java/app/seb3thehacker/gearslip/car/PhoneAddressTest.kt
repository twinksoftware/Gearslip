package app.seb3thehacker.gearslip.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneAddressTest {
    @Test
    fun `finds an address however it was written`() {
        assertEquals("12:34:56:AB:CD:EF", PhoneAddress.find("12:34:56:ab:cd:ef\n"))
        assertEquals("12:34:56:AB:CD:EF", PhoneAddress.find("Bluetooth address: 12-34-56-AB-CD-EF"))
    }

    @Test
    fun `ignores what is no address`() {
        assertNull(PhoneAddress.find("null"))
        assertNull(PhoneAddress.find("12:34:56:AB:CD"))
        assertNull(PhoneAddress.find("12:34:56:AB:CD:EF:01"))
    }

    @Test
    fun `ignores the placeholder Android gives apps`() {
        assertNull(PhoneAddress.find("02:00:00:00:00:00"))
        assertNull(PhoneAddress.find("00:00:00:00:00:00"))
    }
}

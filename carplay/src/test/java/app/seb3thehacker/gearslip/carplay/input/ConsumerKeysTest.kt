package app.seb3thehacker.gearslip.carplay.input

import org.junit.Assert.assertEquals
import org.junit.Test

class ConsumerKeysTest {
    /** The buttons a smartBox dongle described in a 2022 Ioniq 5: one bit each. */
    private val dongle =
        "05 0c 09 01 a1 01 05 0c 0a b0 00 0a b1 00 0a b5 00 0a b6 00 15 00 25 01 75 01 95 04 81 02 75 04 95 01 81 01 c0"
            .split(" ").map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `the dongle's next and previous are read from their bits`() {
        val keys = ConsumerKeys.parseDescriptor(dongle)!!
        assertEquals(listOf(0xB5), keys.usagesFor(byteArrayOf(0x04)))
        assertEquals(listOf(0xB6), keys.usagesFor(byteArrayOf(0x08)))
        assertEquals(emptyList<Int>(), keys.usagesFor(byteArrayOf(0x00)))
    }
}

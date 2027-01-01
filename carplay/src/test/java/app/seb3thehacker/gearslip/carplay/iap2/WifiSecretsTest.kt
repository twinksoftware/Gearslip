package app.seb3thehacker.gearslip.carplay.iap2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiSecretsTest {
    private val password = "straykids8"
    private val passwordHex = password.toByteArray().joinToString(" ") { "%02x".format(it) }

    private fun message(id: Int): ByteArray {
        val body = byteArrayOf(0, 14, 0, 2) + password.toByteArray()
        val size = body.size + 6
        return byteArrayOf(0x40, 0x40, 0, size.toByte(), (id shr 8).toByte(), id.toByte()) + body
    }

    @Test
    fun hidesTheBodyAndNothingAfterIt() {
        for (id in listOf(0x5703, 0x4301)) {
            val shown = WifiSecrets.RawDump().hex(message(id) + byteArrayOf(0x2c, 0x51))
            assertFalse(shown.contains(passwordHex))
            assertTrue(shown.startsWith("40 40 00 14 "))
            assertTrue(shown.endsWith("** 2c 51"))
        }
    }

    @Test
    fun hidesAMessageSplitAnywhere() {
        val bytes = message(0x5703)
        for (cut in 1 until bytes.size) {
            val dump = WifiSecrets.RawDump()
            val shown = dump.hex(bytes.copyOfRange(0, cut)) + " " + dump.hex(bytes.copyOfRange(cut, bytes.size))
            assertEquals(bytes.size - 6, shown.split(" ").count { it == "**" })
        }
    }

    @Test
    fun leavesOtherMessagesAlone() {
        assertTrue(WifiSecrets.RawDump().hex(message(0x1d01)).contains(passwordHex))
        assertTrue(WifiSecrets.hex(0x1d01, message(0x1d01)).contains(passwordHex))
        assertFalse(WifiSecrets.hex(0x4301, message(0x4301)).contains(passwordHex))
    }
}

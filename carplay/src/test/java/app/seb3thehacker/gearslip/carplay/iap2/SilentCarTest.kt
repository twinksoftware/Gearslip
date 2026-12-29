package app.seb3thehacker.gearslip.carplay.iap2

import app.seb3thehacker.gearslip.carplay.bt.Iap2BluetoothClient
import app.seb3thehacker.gearslip.carplay.transport.InMemoryStreamPair
import app.seb3thehacker.gearslip.carplay.transport.Iap2LinkChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** A 2023 Bolt sometimes takes the Bluetooth connection and then says nothing at all. */
class SilentCarTest {
    private fun millisUntilGivenUp(
        carSends: ByteArray?,
        timeoutMillis: Long,
    ): Pair<IOException, Long> {
        val pair = InMemoryStreamPair()
        val channel = Iap2LinkChannel(pair.sideA, adapterMode = false)
        try {
            carSends?.let(pair.sideB::write)
            val session = Iap2SenderSession(channel, {}, "00:11:22:33:44:55", "Felix's phone", {}, {}, { null }, null)
            val began = System.nanoTime()
            val error = assertThrows(IOException::class.java) { session.run(timeoutMillis) }
            return error to (System.nanoTime() - began) / 1_000_000
        } finally {
            channel.close()
        }
    }

    @Test
    fun aSilentCarIsGivenUpEarly() {
        val (error, millis) = millisUntilGivenUp(carSends = null, timeoutMillis = 60_000)
        assertTrue(error is Iap2SenderSession.SilentCarException)
        assertTrue("took $millis ms", millis in 7_000..12_000)
    }

    @Test
    fun aCarThatSaidSomethingGetsTheWholeWait() {
        val hello = byteArrayOf(0, 8, 0, 4, 8, 1, 0x10, 0)
        val (error, millis) = millisUntilGivenUp(hello, timeoutMillis = 10_000)
        assertFalse(error is Iap2SenderSession.SilentCarException)
        assertTrue("took $millis ms", millis >= 9_900)
    }

    @Test
    fun repeatedSilenceWaitsLonger() {
        assertEquals(listOf(12_000L, 24_000L, 48_000L, 60_000L, 60_000L), (1..5).map(Iap2BluetoothClient::silentRetryDelay))
    }
}

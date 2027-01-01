package app.seb3thehacker.gearslip.carplay.bt

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The car calls before Gearslip has a session to talk to it. */
class WaitingCallTest {
    private val fromCar = PipedInputStream()
    private val car = PipedOutputStream(fromCar)
    private val toCar = ByteArrayOutputStream()
    private val hungUp = CountDownLatch(1)
    private val call = WaitingCall("02:00:00:00:00:01", fromCar, toCar) { fromCar.close() }

    @Test
    fun whatTheCarSaidWhileWaitingIsStillThere() {
        call.listen(hungUp::countDown)
        val hello = byteArrayOf(0xFF.toByte(), 0x55, 2, 0, 0xEE.toByte(), 0x10)
        car.write(hello)
        car.flush()
        Thread.sleep(200)
        val buffer = ByteArray(64)
        val count = call.stream.read(buffer)
        assertArrayEquals(hello, buffer.copyOf(count))
        assertTrue(call.open)
        call.stream.write(byteArrayOf(1, 2))
        assertArrayEquals(byteArrayOf(1, 2), toCar.toByteArray())
    }

    @Test
    fun aCarThatHangsUpIsNoticed() {
        call.listen(hungUp::countDown)
        car.close()
        assertTrue(hungUp.await(3, TimeUnit.SECONDS))
        assertFalse(call.open)
        assertEquals(-1, call.stream.read(ByteArray(8)))
    }
}

package app.seb3thehacker.gearslip.carplay.iap2

import app.seb3thehacker.gearslip.carplay.transport.DuplexStream
import app.seb3thehacker.gearslip.carplay.transport.InMemoryStreamPair
import app.seb3thehacker.gearslip.carplay.transport.Iap2LinkChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections
import kotlin.concurrent.thread

/**
 * Plays a 2022 Toyota C-HR (issue #268) against the whole handshake. Its link table, message lists
 * and restart are from the log of 2026-12-29; what it does after the restart is what an iPhone's
 * captures show of other cars that send 0xAA06.
 */
class ToyotaRestartTest {
    private class Car(
        private val stream: DuplexStream,
        private val alwaysRestarts: Boolean,
    ) {
        val received: MutableList<Int> = Collections.synchronizedList(ArrayList())
        private val buffered = ArrayList<Byte>()
        private var sequence = 74
        private var synced = false
        private var restarted = false
        private var certificateRequests = 0

        fun run() {
            val chunk = ByteArray(4096)
            while (true) {
                val count = runCatching { stream.read(chunk) }.getOrDefault(-1)
                if (count < 0) return
                repeat(count) { buffered += chunk[it] }
                while (takeFrame()) Unit
            }
        }

        private fun takeFrame(): Boolean {
            while (buffered.size >= 2 && !(buffered[0] == 0xFF.toByte() && buffered[1] == 0x5A.toByte())) buffered.removeAt(0)
            if (buffered.size < 9) return false
            val length = (buffered[2].toInt() and 0xFF shl 8) or (buffered[3].toInt() and 0xFF)
            if (buffered.size < length) return false
            val frame = ByteArray(length) { buffered[it] }
            repeat(length) { buffered.removeAt(0) }
            onFrame(frame)
            return true
        }

        private fun onFrame(frame: ByteArray) {
            val control = frame[4].toInt() and 0xFF
            val theirs = frame[5]
            when {
                control == 0x80 && !synced -> {
                    synced = true
                    stream.write(Iap2LinkEngine.MARKER)
                    write(0x80, 0, 0, LINK_TABLE)
                }
                control == 0xC0 -> write(0x40, theirs.toInt(), 0, null)
                control == 0x40 && frame.size > 9 && synced -> onMessage(frame.copyOfRange(9, frame.size - 1), theirs.toInt())
            }
        }

        private fun onMessage(
            csm: ByteArray,
            theirs: Int,
        ) {
            val id = (csm[4].toInt() and 0xFF shl 8) or (csm[5].toInt() and 0xFF)
            received += id
            when (id) {
                Iap2MessageIds.START_IDENTIFICATION -> write(0x40, theirs, 1, IDENTITY)
                Iap2MessageIds.MFI_REQUEST_CERTIFICATE ->
                    if (!restarted || alwaysRestarts) {
                        restarted = true
                        synced = false
                        stream.write(Iap2LinkEngine.MARKER)
                    } else if (certificateRequests++ == 0) {
                        write(0x40, theirs, 1, Iap2Csm.encode(0xAA06, Iap2Csm.string(0, "serial")))
                    } else {
                        write(0x40, theirs, 1, Iap2Csm.encode(0xAA01, Iap2Csm.param(0, ByteArray(300) { 0x30 })))
                    }
            }
        }

        private fun write(
            control: Int,
            ack: Int,
            session: Int,
            payload: ByteArray?,
        ) {
            if (payload != null) sequence++
            val length = 9 + (payload?.let { it.size + 1 } ?: 0)
            val head = listOf(0xFF, 0x5A, length shr 8, length and 0xFF, control, sequence, ack and 0xFF, session)
            val body = payload?.let { it + (-it.sum() and 0xFF).toByte() } ?: ByteArray(0)
            stream.write((head + (-head.sum() and 0xFF)).map { it.toByte() }.toByteArray() + body)
        }
    }

    private fun connect(alwaysRestarts: Boolean): Triple<List<Int>, IOException?, Int> {
        val pair = InMemoryStreamPair()
        val car = Car(pair.sideB, alwaysRestarts)
        val channel = Iap2LinkChannel(pair.sideA, adapterMode = false)
        var error: IOException? = null
        try {
            thread(isDaemon = true) { car.run() }
            val phone =
                thread(isDaemon = true) {
                    try {
                        Iap2SenderSession(channel, {}, "00:11:22:33:44:55", "Felix's phone", {}, {}, { null }, null).run(20_000)
                    } catch (e: IOException) {
                        error = e
                    }
                }
            val giveUp = System.nanoTime() + 10_000_000_000L
            while (phone.isAlive && Iap2MessageIds.MFI_REQUEST_CHALLENGE !in car.received.toList() && System.nanoTime() < giveUp) {
                Thread.sleep(20)
            }
            return Triple(car.received.toList(), error, channel.restarts)
        } finally {
            channel.close()
        }
    }

    @Test
    fun theHandshakeRunsAgainAndReachesTheChallenge() {
        val (received, _, restarts) = connect(alwaysRestarts = false)
        assertEquals(1, restarts)
        assertEquals(
            listOf(0x1D00, 0x1D02, 0xAA00, 0x1D00, 0x1D02, 0xAA00, 0xAA00, 0xAA02),
            received.take(8),
        )
    }

    @Test
    fun aCarThatNeverStopsRestartingIsGivenUp() {
        val (_, error, _) = connect(alwaysRestarts = true)
        assertTrue("$error", error?.message == "the car keeps starting the link over")
    }

    private companion object {
        val LINK_TABLE = byteArrayOf(1, 5, 8, 0, 0, 0, 0, 0, 0, 0, 1, 0, 2, 3, 2, 1)

        fun ids(vararg ids: Int) = ids.flatMap { listOf((it shr 8).toByte(), it.toByte()) }.toByteArray()

        val IDENTITY: ByteArray =
            Iap2Csm.encode(
                0x1D01,
                Iap2Csm.string(0, "CAR MULTIMEDIA") + Iap2Csm.string(1, "CN-SS2BE5AE") +
                    Iap2Csm.string(2, "Toyota Multimedia") +
                    Iap2Csm.param(6, ids(0xEA03, 0xEA02, 0x5703, 0xAA06)) +
                    Iap2Csm.param(7, ids(0x4E09, 0x4E0A, 0xEA00, 0xEA01, 0x5702, 0x4E0D, 0x4E0E, 0x4E0C)),
            )
    }
}

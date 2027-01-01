package app.seb3thehacker.gearslip.audio

import app.seb3thehacker.gearslip.Protobuf
import app.seb3thehacker.gearslip.ServiceDiscovery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * One head unit acks the directions channel about 10 s late while it plays on, and spoken
 * directions stopped mid-word waiting for it. [AudioLink.releaseByTime] counts its chunks as
 * played once their time has passed, but only after the car has shown that it acks late: any
 * other car would be sent more than its window holds.
 */
class AudioLinkLateAckTest {

    private val sent = AtomicInteger()
    private val read = ByteArray(CAPTURE_BYTES)

    private fun startedLink() = AudioLink(
        ServiceDiscovery.AudioService(
            serviceId = 4,
            streamType = 1,
            codecType = ServiceDiscovery.CODEC_PCM,
            configs = listOf(ServiceDiscovery.AudioConfig(48_000, 16, 2)),
        ),
        sendOnChannel = { id, _ -> if (id == MSG_DATA) sent.incrementAndGet() },
        sendControl = { _, _ -> },
        asksFocus = false,
        onReady = {},
        onClose = {},
    ).apply {
        releaseByTime = true
        // Config { status = READY; max_unacked = 96; configuration_indices = 0 }
        onMessage(MSG_CONFIG, Protobuf.varintField(1, 2) + Protobuf.varintField(2, 96) + Protobuf.varintField(3, 0))
        start()
    }

    private fun ack(link: AudioLink) =
        link.onMessage(MSG_ACK, Protobuf.varintField(1, 2) + Protobuf.varintField(2, 1))

    /** Writes for less than the second after which an unanswered window is reopened anyway. */
    private fun writeWithoutAcks(link: AudioLink) {
        val writer = Thread {
            while (!Thread.currentThread().isInterrupted) link.write(read, read.size)
        }.apply { isDaemon = true; start() }
        try {
            Thread.sleep(800)
        } finally {
            writer.interrupt()
            link.stop()
        }
    }

    @Test
    fun aCarThatAcksOnTimeKeepsItsWindow() {
        val link = startedLink()
        link.write(read, read.size)
        ack(link)
        writeWithoutAcks(link)
        // Half a second of 21 ms chunks is 23, after the one the car acked.
        assertEquals(1 + 23, sent.get())
    }

    @Test
    fun aCarThatAcksLateIsNotWaitedFor() {
        val link = startedLink()
        link.write(read, read.size)
        Thread.sleep(1_200)
        ack(link)
        writeWithoutAcks(link)
        assertTrue("only ${sent.get()} chunks went out", sent.get() > 1 + 23 + 10)
    }

    private companion object {
        const val MSG_DATA = 0
        const val MSG_CONFIG = 32771
        const val MSG_ACK = 32772
        const val CAPTURE_BYTES = 4096
    }
}

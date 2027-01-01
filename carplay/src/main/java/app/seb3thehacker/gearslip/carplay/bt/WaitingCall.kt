package app.seb3thehacker.gearslip.carplay.bt

import app.seb3thehacker.gearslip.carplay.transport.StreamDuplexStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream

/**
 * A car's own call to the phone's iAP2 service, answered before anything is ready to talk to it.
 * What the car says meanwhile is kept, so a session that takes [stream] later misses nothing, and
 * a car that hangs up is noticed although nobody is listening yet.
 */
class WaitingCall(
    /** The Bluetooth address of the car that called. */
    val address: String,
    private val input: InputStream,
    output: OutputStream,
    private val hangUp: () -> Unit,
) {
    private val heard = PipedInputStream(1 shl 16)
    private val sink = PipedOutputStream(heard)

    private val since = System.nanoTime()

    /**
     * Held too long to talk on. A 2023 Bolt greets the phone about once a second at first, then
     * gives up and keeps the line open; a session on such a line got nothing (2026-12-28).
     */
    val stale: Boolean get() = (System.nanoTime() - since) / 1_000_000 > FRESH_MILLIS

    /** How long the car has been held. */
    val heldSeconds: Long get() = (System.nanoTime() - since) / 1_000_000_000

    @Volatile
    var open = true
        private set

    val stream = StreamDuplexStream(heard, output) { close() }

    /** Starts listening to the car. [onHungUp] runs once, when the call ends from either side. */
    fun listen(onHungUp: () -> Unit) {
        Thread({
            val buffer = ByteArray(4096)
            try {
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    sink.write(buffer, 0, count)
                    sink.flush()
                }
            } catch (_: java.io.IOException) {
                // Closed by either side.
            } finally {
                close()
                onHungUp()
            }
        }, "iap2-bt-waiting").apply {
            isDaemon = true
            start()
        }
    }

    fun close() {
        open = false
        runCatching { hangUp() }
        // The session reads what is left, then the end of the stream.
        runCatching { sink.close() }
    }

    private companion object {
        const val FRESH_MILLIS = 5_000L
    }
}

package app.seb3thehacker.gearslip.carplay.iap2

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Replays the link frames a 2023 Chevrolet Bolt sent on 2026-12-28. */
class Iap2LinkRestartTest {
    private val synVersion1 = bytes("ff5a001a80140000f90105080005dc00491e030100010302019f")
    private val ackOfEcho = bytes("ff5a000940146400e6")
    private val synVersion2 = bytes("ff5a001a80e300002a0105080005dc00491e030100020302019e")

    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun ack(
        sequence: Int,
        acknowledged: Int,
    ): ByteArray {
        val head = intArrayOf(0xFF, 0x5A, 0x00, 0x09, 0x40, sequence, acknowledged, 0x00)
        return (head.toList() + (-head.sum() and 0xFF)).map { it.toByte() }.toByteArray()
    }

    private fun establishedLink(allowRestart: Boolean): Iap2LinkEngine {
        val engine = Iap2LinkEngine()
        engine.allowPeerRestart = allowRestart
        engine.start(0)
        engine.feed(synVersion1, 10)
        engine.feed(ackOfEcho, 20)
        engine.takeOutput()
        assertEquals(Iap2LinkEngine.State.NORMAL, engine.state)
        return engine
    }

    @Test
    fun theNewSynIsAnsweredAndTheLinkComesBack() {
        val engine = establishedLink(allowRestart = true)
        engine.sendControl(byteArrayOf(1, 2, 3), 30)
        engine.takeOutput()

        engine.feed(synVersion2, 40)
        assertTrue(engine.pollEvent() is Iap2LinkEngine.Event.Restarted)
        val echo = engine.takeOutput()
        assertEquals(0xC0, echo[4].toInt() and 0xFF)
        assertEquals(0xE3, echo[6].toInt() and 0xFF)
        // The echoed table keeps the car's control session at version 2
        assertArrayEquals(bytes("010002030201"), echo.copyOfRange(echo.size - 7, echo.size - 1))

        // Queued until the car confirms, then sent on the new link
        engine.sendControl(byteArrayOf(4, 5, 6), 50)
        assertEquals(0, engine.takeOutput().size)
        engine.feed(ack(0xE3, echo[5].toInt() and 0xFF), 60)
        assertEquals(Iap2LinkEngine.State.NORMAL, engine.state)
        val data = engine.takeOutput()
        assertArrayEquals(byteArrayOf(4, 5, 6), data.copyOfRange(9, 12))
        assertEquals(1, data[7].toInt())
    }

    @Test
    fun aRepeatOfTheSameSynIsNotAnotherRestart() {
        val engine = establishedLink(allowRestart = true)
        engine.feed(synVersion1, 30)
        assertEquals(Iap2LinkEngine.State.NORMAL, engine.state)
        assertEquals(null, engine.pollEvent())
    }

    @Test
    fun withoutPermissionALateSynIsIgnored() {
        val engine = establishedLink(allowRestart = false)
        engine.feed(synVersion2, 30)
        assertEquals(Iap2LinkEngine.State.NORMAL, engine.state)
        assertEquals(null, engine.pollEvent())
        assertEquals(0, engine.takeOutput().size)
    }

    @Test
    fun aMarkerAloneOpensTheLinkAgain() {
        val engine = establishedLink(allowRestart = true)
        engine.sendControl(byteArrayOf(1, 2, 3), 30)
        engine.takeOutput()

        // In two pieces, as Bluetooth may deliver it
        engine.feed(bytes("ff5502"), 40)
        engine.feed(bytes("00ee10"), 41)
        assertEquals(null, engine.pollEvent())
        engine.advanceTime(291)
        assertTrue(engine.pollEvent() is Iap2LinkEngine.Event.Restarted)
        assertEquals(Iap2LinkEngine.State.NEGOTIATING, engine.state)
        val opening = engine.takeOutput()
        assertArrayEquals(Iap2LinkEngine.MARKER, opening.copyOf(6))
        assertEquals(0x80, opening[10].toInt() and 0xFF)

        // An ACK can't finish the negotiation before the car's new SYN, and more markers change nothing
        engine.feed(ackOfEcho, 300)
        engine.feed(Iap2LinkEngine.MARKER, 310)
        assertEquals(Iap2LinkEngine.State.NEGOTIATING, engine.state)
        engine.feed(synVersion2, 320)
        val echo = engine.takeOutput()
        engine.feed(ack(0xE3, echo[5].toInt() and 0xFF), 330)
        assertEquals(Iap2LinkEngine.State.NORMAL, engine.state)
        assertEquals(null, engine.pollEvent())
    }

    @Test
    fun aSynRightAfterTheMarkerIsOneRestart() {
        val engine = establishedLink(allowRestart = true)
        engine.feed(Iap2LinkEngine.MARKER + synVersion2, 40)
        assertTrue(engine.pollEvent() is Iap2LinkEngine.Event.Restarted)
        val echo = engine.takeOutput()
        assertEquals(0xC0, echo[4].toInt() and 0xFF)
        engine.feed(ack(0xE3, echo[5].toInt() and 0xFF), 50)
        engine.advanceTime(400)
        assertEquals(Iap2LinkEngine.State.NORMAL, engine.state)
        assertEquals(null, engine.pollEvent())
    }

    @Test
    fun withoutPermissionALateMarkerIsIgnored() {
        val engine = establishedLink(allowRestart = false)
        engine.feed(Iap2LinkEngine.MARKER, 30)
        engine.advanceTime(400)
        assertEquals(Iap2LinkEngine.State.NORMAL, engine.state)
        assertEquals(0, engine.takeOutput().size)
    }
}

package app.seb3thehacker.gearslip.speech

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MicDeskTest {

    private val desk = MicDesk()

    @Test fun `an app that isn't allowed gets nothing`() {
        assertNull(desk.lend { false })
    }

    @Test fun `a refused app leaves the one listening alone`() {
        val first = desk.lend { true }!!
        assertNull(desk.lend { false })
        assertTrue(first.live())
    }

    @Test fun `a second app takes over from the first`() {
        val first = desk.lend { true }!!
        val second = desk.lend { true }!!
        assertFalse(first.live())
        assertTrue(second.live())
    }

    @Test fun `leaving the screen ends a turn for good`() {
        var onScreen = true
        val turn = desk.lend { onScreen }!!
        assertTrue(turn.live())
        onScreen = false
        assertFalse(turn.live())
        onScreen = true
        assertFalse(turn.live())
    }

    @Test fun `the app stopping ends its turn`() {
        val turn = desk.lend { true }!!
        turn.endByApp()
        assertFalse(turn.live())
        assertTrue(turn.endedByApp)
    }

    @Test fun `an app put out first isn't counted as stopping itself`() {
        val turn = desk.lend { true }!!
        turn.end()
        turn.endByApp()
        assertFalse(turn.endedByApp)
    }

    @Test fun `Gearslip's voice puts the app out and hands back its turn to wait for`() {
        val turn = desk.lend { true }!!
        assertSame(turn, desk.voiceStarts("voice"))
        assertFalse(turn.live())
        assertFalse(turn.awaitClosed(1))
        turn.closed()
        assertTrue(turn.awaitClosed(1))
    }

    @Test fun `no app gets in until every voice is done`() {
        assertNull(desk.voiceStarts("button"))
        desk.voiceStarts("reply")
        desk.voiceEnds("button")
        assertNull(desk.lend { true })
        desk.voiceEnds("reply")
        assertNotNull(desk.lend { true })
    }

    @Test fun `ending a voice twice does no harm`() {
        desk.voiceStarts("voice")
        desk.voiceEnds("voice")
        desk.voiceEnds("voice")
        desk.voiceStarts("voice")
        assertNull(desk.lend { true })
    }

    @Test fun `samples go out low byte first`() {
        assertArrayEquals(byteArrayOf(0x34, 0x12, -1, -1), pcmBytes(shortArrayOf(0x1234, -1, 7), 2))
    }
}

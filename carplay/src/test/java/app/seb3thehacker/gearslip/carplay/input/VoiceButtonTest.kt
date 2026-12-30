package app.seb3thehacker.gearslip.carplay.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceButtonTest {
    /** 22:13:56.366 to 22:14:01.514 on 2026-12-28, in milliseconds after 22:13:00. */
    private val bolt = listOf(56_366L, 56_855L, 59_853L, 61_389L, 61_514L)

    @Test
    fun theBoltsFiveCommandsAreThreePresses() {
        val button = VoiceButton()
        assertEquals(listOf(56_366L, 59_853L, 61_389L), bolt.filter(button::onRequest))
    }

    @Test
    fun aSteadyStreamIsOnePress() {
        val button = VoiceButton()
        assertEquals(1, (0L..5_000L step 500).count(button::onRequest))
    }

    @Test
    fun aPressRightAfterThePhoneStartsCounts() {
        assertTrue(VoiceButton().onRequest(0))
    }

    @Test
    fun theLogNeverHoldsTextOrData() {
        val line = VoiceButton.describe(mapOf("action" to 2, "down" to true, "name" to "secret", "data" to byteArrayOf(1)))
        assertEquals("{action=2, down=true, name=<String>, data=<byte[]>}", line)
        assertFalse("secret" in line)
        assertEquals("none", VoiceButton.describe(null))
    }
}

package app.seb3thehacker.gearslip.audio

import app.seb3thehacker.gearslip.audio.MuteLimit.Answer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MuteLimitTest {
    @Test fun `a volume press now and then is always muted again`() {
        val limit = MuteLimit()
        repeat(50) { assertEquals(Answer.MUTE, limit.unmuted(it * 1_000L)) }
    }

    @Test fun `a phone that keeps coming back on is left alone after three bursts`() {
        val limit = MuteLimit()
        var now = 0L
        val answers = List(40) { limit.unmuted(now).also { a -> now += if (a == Answer.PAUSE) MuteLimit.PAUSE_MS else 100L } }
        assertEquals(15, answers.count { it == Answer.MUTE })
        assertEquals(2, answers.count { it == Answer.PAUSE })
        assertTrue(answers.drop(17).all { it == Answer.GIVE_UP })
    }
}

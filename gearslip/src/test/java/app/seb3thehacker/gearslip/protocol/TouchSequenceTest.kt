package app.seb3thehacker.gearslip.protocol

import app.seb3thehacker.gearslip.TouchPoint
import org.junit.Assert.assertEquals
import org.junit.Test

class TouchSequenceTest {
    private fun t(action: Int, vararg ids: Int, index: Int = 0) =
        InputProtocol.Touch(action, index, ids.map { TouchPoint(it, 10f, 20f) })

    private fun TouchSequence.actions(vararg touches: InputProtocol.Touch) =
        touches.flatMap { next(it) }.map { it.action }

    @Test fun `a proper gesture passes through unchanged`() {
        val s = TouchSequence()
        assertEquals(listOf(0, 2, 5, 6, 1), s.actions(t(0, 1), t(2, 1), t(5, 1, 2, index = 1), t(6, 1, 2, index = 1), t(1, 1)))
        assertEquals(0, s.fixed)
    }

    @Test fun `a press that starts with a second finger becomes a press`() {
        // The Subaru in issue #81: 5, 2, 1.
        assertEquals(listOf(0, 2, 1), TouchSequence().actions(t(5, 1), t(2, 1), t(1, 1)))
    }

    @Test fun `a bare lift gets a press before it`() {
        assertEquals(listOf(0, 1, 0, 1), TouchSequence().actions(t(1, 1), t(1, 1)))
    }

    @Test fun `two fingers lifted as two ups end as pointer up then up`() {
        val s = TouchSequence()
        assertEquals(listOf(0, 5, 6, 1), s.actions(t(0, 1), t(5, 1, 2, index = 1), t(1, 1, 2, index = 1), t(1, 1)))
    }

    @Test fun `a move with nothing down starts a press`() {
        assertEquals(listOf(0, 2, 1), TouchSequence().actions(t(2, 1), t(1, 1)))
    }
}

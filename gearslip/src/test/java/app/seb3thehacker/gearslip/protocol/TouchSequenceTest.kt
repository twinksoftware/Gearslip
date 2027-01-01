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

    private fun p(action: Int, x: Float, y: Float, unknown: Boolean = false) =
        InputProtocol.Touch(action, 0, listOf(TouchPoint(1, x, y)), if (unknown) setOf(1) else emptySet())

    @Test fun `a garbled lift lands where the finger last was`() {
        // The 2024 Buick: down, move, a move and a lift at y=6206557.
        val s = TouchSequence()
        val out = listOf(p(0, 1046f, 346f), p(2, 1046f, 314f), p(2, 1139f, 1079f, true), p(1, 1039f, 1079f, true))
            .flatMap { s.next(it) }
        assertEquals(listOf(0, 2, 2, 1), out.map { it.action })
        assertEquals(listOf(346f, 314f, 314f, 314f), out.map { it.points.single().y })
        assertEquals(1046f, out.last().points.single().x)
        assertEquals(2, s.garbled)
        assertEquals(true, s.idle)
    }

    @Test fun `a garbled press is dropped and the next good touch starts it`() {
        val s = TouchSequence()
        assertEquals(emptyList<Int>(), s.actions(p(0, 0f, 1079f, true)))
        assertEquals(listOf(0, 2, 1), s.actions(p(2, 500f, 300f), p(1, 0f, 1079f, true)))
        assertEquals(emptyList<Int>(), s.actions(p(0, 0f, 1079f, true)))
    }

    @Test fun `a finger's last position is forgotten once it lifts`() {
        val s = TouchSequence()
        s.actions(p(0, 500f, 300f), p(1, 500f, 300f))
        assertEquals(emptyList<Int>(), s.actions(p(1, 0f, 1079f, true)))
    }
}

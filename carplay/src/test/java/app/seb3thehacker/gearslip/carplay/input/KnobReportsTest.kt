package app.seb3thehacker.gearslip.carplay.input

import app.seb3thehacker.gearslip.carplay.input.KnobReports.Button
import app.seb3thehacker.gearslip.carplay.input.KnobReports.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The knob of a 2023 Bolt EV: its own descriptor, and reports it sent on 2026-12-29. */
class KnobReportsTest {
    private val knob =
        KnobReports.fromDescriptor(
            bytes(
                "05 01 09 08 a1 01 05 09 09 01 15 00 25 01 75 01 95 01 81 02 05 0c 0a 24 02 15 00 25 01 75 01 95 01 81 02 " +
                    "75 06 95 01 81 01 05 01 09 30 09 31 15 81 25 7f 75 08 95 02 81 02 05 01 09 38 15 81 25 7f 75 08 95 01 81 06 c0",
            ),
        )!!

    @Test
    fun eachClickOfTheKnobIsATurn() {
        assertEquals(listOf(Event.Turn(-1)), read("00 00 00 ff"))
        assertEquals(emptyList<Event>(), read("00 00 00 00"))
        assertEquals(listOf(Event.Turn(-1)), read("00 00 00 ff"))
        assertEquals(listOf(Event.Turn(2)), read("00 00 00 02"))
    }

    @Test
    fun aPressAndBackHaveBothEdges() {
        assertEquals(listOf(Event.Key(Button.PRESS, down = true)), read("01 00 00 00"))
        assertEquals(emptyList<Event>(), read("01 00 00 00"))
        assertEquals(listOf(Event.Key(Button.PRESS, down = false)), read("00 00 00 00"))
        assertEquals(listOf(Event.Key(Button.BACK, down = true)), read("02 00 00 00"))
    }

    @Test
    fun aPushedKnobGoesOneWayAtATime() {
        assertEquals(listOf(Event.Key(Button.RIGHT, down = true)), read("00 7f 20 00"))
        assertEquals(listOf(Event.Key(Button.RIGHT, down = false), Event.Key(Button.UP, down = true)), read("00 00 81 00"))
        assertEquals(listOf(Event.Key(Button.UP, down = false)), read("00 00 00 00"))
    }

    @Test
    fun aTouchScreenIsNoKnob() {
        assertNull(
            KnobReports.fromDescriptor(
                bytes(
                    "05 0d 09 04 a1 01 05 0d 09 22 a1 02 05 0d 09 33 15 00 25 01 75 01 95 01 81 02 75 07 95 01 81 01 " +
                        "05 01 09 30 15 00 26 80 07 75 10 95 01 81 02 09 31 15 00 26 e3 03 75 10 95 01 81 02 c0 c0",
                ),
            ),
        )
    }

    private fun read(hex: String) = knob.read(bytes(hex))

    private fun bytes(hex: String) = hex.split(" ").map { it.toInt(16).toByte() }.toByteArray()
}

package app.seb3thehacker.gearslip.carplay

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionHistoryTest {
    private val history = SessionHistory()

    @Test
    fun firstSessionHasNothingBeforeIt() {
        assertEquals(
            "session 1 of this run, 0 before it with this car, car dialled in; none ended before it",
            history.started(1_000, "car dialled in", before = 0),
        )
    }

    @Test
    fun nextSessionSaysHowTheLastOneEnded() {
        history.started(0, "car dialled in", before = 4)
        history.ended(30_000, "Disconnect", linkOpened = true)
        assertEquals(
            "session 2 of this run, 5 before it with this car, phone dialled out; " +
                "the last one ended 42s ago (Disconnect, Wi-Fi link opened)",
            history.started(72_900, "phone dialled out", before = 5),
        )
        history.ended(80_000, "started over", linkOpened = false)
        assertEquals(
            "session 3 of this run, 6 before it with this car, phone dialled out; " +
                "the last one ended 4s ago (started over, Wi-Fi link never opened)",
            history.started(84_000, "phone dialled out", before = 6),
        )
    }
}

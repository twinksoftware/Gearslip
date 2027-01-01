package app.seb3thehacker.gearslip

import app.seb3thehacker.gearslip.update.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateHoldTest {

    private val day = 24 * 60 * 60 * 1000L
    private val first = "2026-12-01T12:00:00Z"
    private val later = "2026-12-09T12:00:00Z"

    private fun millis(time: String) = java.time.Instant.parse(time).toEpochMilli()

    @Test
    fun countsFromTheLaterOfPublicationAndFile() {
        assertEquals(millis(later), UpdateChecker.releaseTime(first, later))
        assertEquals(millis(later), UpdateChecker.releaseTime(later, first))
    }

    @Test
    fun aMissingTimeNeverInstallsByItself() {
        assertEquals(0L, UpdateChecker.releaseTime("", later))
        assertEquals(0L, UpdateChecker.releaseTime(first, ""))
        assertFalse(UpdateChecker.holdOver(0L, millis(later), 0))
    }

    @Test
    fun waitsTheChosenNumberOfDays() {
        val released = millis(first)
        assertTrue(UpdateChecker.holdOver(released, released, 0))
        assertFalse(UpdateChecker.holdOver(released, released + 3 * day - 1, 3))
        assertTrue(UpdateChecker.holdOver(released, released + 3 * day, 3))
        assertFalse(UpdateChecker.holdOver(released, released + 13 * day, 14))
    }

    @Test
    fun ageInWholeDays() {
        val released = millis(first)
        assertEquals(0, UpdateChecker.ageDays(released, released + day - 1))
        assertEquals(8, UpdateChecker.ageDays(released, millis(later)))
        assertEquals(0, UpdateChecker.ageDays(released, released - day))
        assertNull(UpdateChecker.ageDays(0L, released))
    }
}

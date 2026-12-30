package app.seb3thehacker.gearslip.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DonatePromptTest {
    private val first = LocalDate.of(2027, 1, 4)

    @Test
    fun aDailyDriverIsAskedAfterThreeWeeks() {
        assertFalse(DonatePrompt.isTime(days = 15, first, first.plusDays(20)))
        assertTrue(DonatePrompt.isTime(days = 16, first, first.plusDays(21)))
    }

    @Test
    fun aWeekendDriverIsAskedOnTheTenthDay() {
        assertFalse(DonatePrompt.isTime(days = 9, first, first.plusDays(56)))
        assertTrue(DonatePrompt.isTime(days = 10, first, first.plusDays(63)))
    }
}

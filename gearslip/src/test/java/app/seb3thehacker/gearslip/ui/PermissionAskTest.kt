package app.seb3thehacker.gearslip.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionAskTest {

    @Test
    fun `a refusal Android gives by itself is unseen`() {
        assertTrue(refusedUnseen(listOf(false, false), refusedOnce = false, tookMs = 300))
    }

    @Test
    fun `a refusal in the dialog is not, however quick`() {
        assertFalse(refusedUnseen(listOf(false), refusedOnce = true, tookMs = 300))
    }

    @Test
    fun `closing the dialog without an answer is not`() {
        assertFalse(refusedUnseen(listOf(false), refusedOnce = false, tookMs = 4_000))
    }

    @Test
    fun `one permission allowed means a dialog was shown`() {
        assertFalse(refusedUnseen(listOf(true, false), refusedOnce = false, tookMs = 300))
    }

    @Test
    fun `a request that never ran is not a refusal`() {
        assertFalse(refusedUnseen(emptyList(), refusedOnce = false, tookMs = 300))
    }
}

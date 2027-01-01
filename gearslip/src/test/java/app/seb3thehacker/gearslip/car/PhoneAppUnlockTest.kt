package app.seb3thehacker.gearslip.car

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneAppUnlockTest {

    @Test
    fun `a phone locked since the car connected keeps its apps off the car screen`() {
        PhoneAppUnlock.carConnected(locked = true)
        assertFalse(PhoneAppUnlock.mayOpen(locked = true))
        assertFalse(PhoneAppUnlock.mayOpen(locked = true))
    }

    @Test
    fun `one unlock opens them for the rest of the drive`() {
        PhoneAppUnlock.carConnected(locked = true)
        assertTrue(PhoneAppUnlock.mayOpen(locked = false))
        assertTrue(PhoneAppUnlock.mayOpen(locked = true))
    }

    @Test
    fun `a phone unlocked as the car connects counts`() {
        PhoneAppUnlock.carConnected(locked = false)
        assertTrue(PhoneAppUnlock.mayOpen(locked = true))
    }

    @Test
    fun `the next connection asks again`() {
        PhoneAppUnlock.carConnected(locked = true)
        PhoneAppUnlock.mayOpen(locked = false)
        PhoneAppUnlock.carConnected(locked = true)
        assertFalse(PhoneAppUnlock.mayOpen(locked = true))
    }
}

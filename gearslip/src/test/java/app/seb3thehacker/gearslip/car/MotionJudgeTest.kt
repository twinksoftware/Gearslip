package app.seb3thehacker.gearslip.car

import app.seb3thehacker.gearslip.car.DrivingState.Restriction
import app.seb3thehacker.gearslip.car.DrivingState.Source
import app.seb3thehacker.gearslip.notify.CarMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionJudgeTest {
    private val judge = MotionJudge()

    private fun see(speed: Float? = null, fresh: Boolean = true, gps: Boolean? = null, status: Int? = null, park: Boolean = false, at: Long = 0L) =
        judge.judge(speed?.let { Reading(it, fresh) }, gps, status, park, at)

    @Test
    fun `with no speed at all, video is held back and typing is not`() {
        val state = see()
        assertEquals(Source.UNKNOWN, state.source)
        assertTrue(state.restricts(Restriction.VIDEO))
        assertFalse(state.restricts(Restriction.KEYBOARD))
        assertFalse(state.locked)
        assertFalse(state.moving)
    }

    @Test
    fun `a tunnel keeps the whole lock on`() {
        see(gps = true)
        val state = see()
        assertEquals(Source.LOST, state.source)
        assertTrue(state.locked)
        assertTrue(state.restricts(Restriction.KEYBOARD))
    }

    @Test
    fun `stopping where there is still a signal unlocks`() {
        see(gps = true)
        assertTrue(see(gps = false).restrictions.isEmpty())
    }

    @Test
    fun `confirming parked unlocks until the car is seen moving`() {
        see(gps = true)
        see()
        judge.confirmParked()
        assertTrue(see().restrictions.isEmpty())
        assertTrue(see(gps = true).locked)
        assertEquals(Source.LOST, see().source)
    }

    @Test
    fun `a car that went quiet while moving stays locked`() {
        see(speed = 20f)
        assertEquals(Source.LOST, see(speed = 20f, fresh = false).source)
    }

    @Test
    fun `a car that sends speed only when it changes counts as stopped after zero`() {
        see(speed = 20f)
        see(speed = 0f)
        assertTrue(see(speed = 0f, fresh = false).restrictions.isEmpty())
    }

    @Test
    fun `an old zero from a car never seen moving proves nothing`() {
        see(speed = 0f)
        assertEquals(Source.UNKNOWN, see(speed = 0f, fresh = false).source)
    }

    @Test
    fun `GPS movement outranks an old zero from the car`() {
        see(speed = 20f)
        see(speed = 0f)
        see(speed = 0f, fresh = false, gps = true)
        assertEquals(Source.LOST, see(speed = 0f, fresh = false).source)
    }

    @Test
    fun `a status that is always zero proves nothing`() {
        assertEquals(Source.UNKNOWN, see(status = 0).source)
        see(gps = true, status = 0)
        assertEquals(Source.LOST, see(status = 0).source)
    }

    @Test
    fun `a status that has locked before unlocks at zero`() {
        assertEquals(setOf(Restriction.VIDEO, Restriction.KEYBOARD), see(status = 3).restrictions)
        assertTrue(see(status = 0).restrictions.isEmpty())
    }

    @Test
    fun `a car in Park unlocks with no speed and no question`() {
        val state = see(park = true)
        assertTrue(state.restrictions.isEmpty())
        assertFalse(state.canConfirmParked)
        assertEquals(Source.UNKNOWN, see().source)
    }

    @Test
    fun `parking in a garage unlocks once the last fix runs out`() {
        see(gps = true)
        assertTrue(see(gps = true, park = true, at = 0L).locked)
        assertTrue(see(gps = true, park = true, at = 15_000L).locked)
        assertTrue(see(park = true, at = 16_000L).restrictions.isEmpty())
    }

    @Test
    fun `a car that says Park all through a drive isn't believed`() {
        see(gps = true, park = true, at = 0L)
        see(gps = true, park = true, at = 20_000L)
        assertEquals(Source.LOST, see(park = true, at = 40_000L).source)
    }

    @Test
    fun `a zero the phone is unsure of is no proof of standing still`() {
        assertFalse(CarMotion.believable(0f, 20f))
        assertTrue(CarMotion.believable(0f, 0.5f))
        assertTrue(CarMotion.believable(0f, null))
        assertTrue(CarMotion.believable(15f, 20f))
    }
}

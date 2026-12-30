package app.seb3thehacker.gearslip.host

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarStartTest {
    private val navigate = "androidx.car.app.action.NAVIGATE"
    private val dial = "android.intent.action.DIAL"

    @Test fun `a geo link goes to the map as written`() {
        assertEquals(CarStart.Navigate("geo:37.5,127.0"), CarStart.parse(navigate, "geo:37.5,127.0"))
    }

    @Test fun `a number can be called`() {
        assertEquals(CarStart.Dial("+1 555-0100"), CarStart.parse(dial, "tel:+1%20555-0100"))
    }

    @Test fun `anything else is ignored`() {
        assertNull(CarStart.parse(navigate, "https://example.com"))
        assertNull(CarStart.parse(dial, "tel:*21*5550100#"))
        assertNull(CarStart.parse(dial, "tel:%2A%2306%23"))
        assertNull(CarStart.parse(dial, "tel:"))
        assertNull(CarStart.parse("android.intent.action.VIEW", "geo:0,0"))
        assertNull(CarStart.parse(dial, null))
    }
}

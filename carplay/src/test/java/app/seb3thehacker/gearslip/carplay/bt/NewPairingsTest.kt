package app.seb3thehacker.gearslip.carplay.bt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewPairingsTest {
    private var now = 0L
    private val pairings = NewPairings { now }

    @Test
    fun aCarPlayCarCountsOnceAfterPairing() {
        pairings.paired(CAR)
        now = 4_000
        assertTrue(pairings.isNewCar(CAR, offersCarPlay = true))
        assertFalse(pairings.isNewCar(CAR, offersCarPlay = true))
    }

    @Test
    fun anIncompleteFirstReportDoesNotLoseTheCar() {
        pairings.paired(CAR)
        assertFalse(pairings.isNewCar(CAR, offersCarPlay = false))
        assertTrue(pairings.isNewCar(CAR, offersCarPlay = true))
    }

    @Test
    fun aCarPairedLongAgoIsLeftAlone() {
        assertFalse(pairings.isNewCar(CAR, offersCarPlay = true))
        pairings.paired(CAR)
        now = NewPairings.RECENT_MILLIS + 1
        assertFalse(pairings.isNewCar(CAR, offersCarPlay = true))
    }

    @Test
    fun aPairingThatWasUndoneDoesNotCount() {
        pairings.paired(CAR)
        pairings.unpaired(CAR)
        assertFalse(pairings.isNewCar(CAR, offersCarPlay = true))
    }

    private companion object {
        const val CAR = "00:11:22:33:44:55"
    }
}

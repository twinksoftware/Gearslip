package app.seb3thehacker.gearslip.host

import app.seb3thehacker.gearslip.host.MapAppLocation.Grants
import app.seb3thehacker.gearslip.host.MapAppLocation.Problem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapAppLocationTest {

    private fun grants(asksBackground: Boolean = true, asksFine: Boolean = true, background: Boolean = false, fine: Boolean = false) =
        Grants(asksBackground, asksFine, background, fine)

    @Test fun `precise location all the time needs nothing`() {
        assertNull(MapAppLocation.problem(grants(background = true, fine = true)))
    }

    @Test fun `while using the app asks for all the time`() {
        assertEquals(Problem.NOT_ALL_THE_TIME, MapAppLocation.problem(grants(fine = true)))
    }

    @Test fun `no location at all asks for all the time`() {
        assertEquals(Problem.NOT_ALL_THE_TIME, MapAppLocation.problem(grants()))
    }

    @Test fun `approximate location all the time asks for precise`() {
        assertEquals(Problem.APPROXIMATE, MapAppLocation.problem(grants(background = true)))
    }

    @Test fun `an app that never asks for precise location isn't asked to turn it on`() {
        assertNull(MapAppLocation.problem(grants(asksFine = false, background = true)))
    }

    @Test fun `an app with no all the time choice is left alone`() {
        assertNull(MapAppLocation.problem(grants(asksBackground = false, fine = true)))
        assertNull(MapAppLocation.problem(grants(asksBackground = false)))
    }
}

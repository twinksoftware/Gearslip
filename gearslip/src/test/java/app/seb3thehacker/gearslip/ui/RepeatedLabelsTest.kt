package app.seb3thehacker.gearslip.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RepeatedLabelsTest {
    @Test
    fun onlyNamesSharedByTwoOrMoreApps() {
        assertEquals(setOf("camera"), repeatedLabels(listOf("Camera", "Clock", "Camera", "Maps", "Camera")))
    }

    @Test
    fun caseDoesNotTellAppsApart() {
        assertEquals(setOf("files"), repeatedLabels(listOf("Files", "files")))
    }

    @Test
    fun noRepeatsNoSubtitles() {
        assertEquals(emptySet<String>(), repeatedLabels(listOf("Phone", "Messages")))
        assertEquals(emptySet<String>(), repeatedLabels(emptyList()))
    }
}

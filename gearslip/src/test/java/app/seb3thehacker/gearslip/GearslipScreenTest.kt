package app.seb3thehacker.gearslip

import app.seb3thehacker.gearslip.host.GearslipScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GearslipScreenTest {

    @Test
    fun readsTheDocsExample() {
        val screen = GearslipScreen.parse(
            """
            {"protocol":1,"type":"list","title":"Stations","items":[
              {"id":"r6","title":"BBC Radio 6","subtitle":"Music","icon":"play"},
              {"id":"r4","title":"BBC Radio 4","subtitle":"Speech","icon":"play"}],
             "actions":[{"id":"refresh","title":"Refresh","icon":"refresh","primary":true}]}
            """,
        )!!
        assertEquals(GearslipScreen.Type.LIST, screen.type)
        assertEquals("Stations", screen.title)
        assertEquals(listOf("r6", "r4"), screen.items.map { it.id })
        assertEquals(GearslipScreen.Glyph.PLAY, screen.items[0].icon)
        assertTrue(screen.actions.single().primary)
    }

    @Test
    fun refusesWhatIsNotAScreen() {
        assertNull(GearslipScreen.parse(null))
        assertNull(GearslipScreen.parse("not json"))
        assertNull(GearslipScreen.parse("""{"type":"carousel"}"""))
        assertNull(GearslipScreen.parse("""{"protocol":2,"type":"list"}"""))
        assertNull(GearslipScreen.parse("{\"type\":\"list\",\"title\":\"" + "x".repeat(GearslipScreen.MAX_JSON) + "\"}"))
    }

    @Test
    fun cutsToTheLimits() {
        val rows = (1..30).joinToString(",") { """{"id":"$it","title":"Row $it"}""" }
        val actions = (1..5).joinToString(",") { """{"id":"a$it","title":"A $it","primary":true}""" }
        val list = GearslipScreen.parse("""{"type":"list","items":[$rows],"actions":[$actions]}""")!!
        assertEquals(GearslipScreen.MAX_ITEMS, list.items.size)
        assertEquals(GearslipScreen.MAX_ACTIONS, list.actions.size)
        assertEquals(1, list.actions.count { it.primary })
        val pane = GearslipScreen.parse("""{"type":"pane","items":[$rows]}""")!!
        assertEquals(GearslipScreen.MAX_PANE_ITEMS, pane.items.size)
        val long = GearslipScreen.parse("""{"type":"list","title":"${"t".repeat(200)}"}""")!!
        assertEquals(GearslipScreen.MAX_TITLE, long.title.length)
        assertTrue(long.title.endsWith("…"))
    }

    @Test
    fun dropsBadItemsAndUnknownGlyphs() {
        val screen = GearslipScreen.parse(
            """{"type":"grid","items":[
              {"id":"a","title":"A","icon":"rocket"},
              {"id":"","title":"No id"},
              {"id":"b"},
              {"id":"a","title":"Again"},
              {"id":"c","title":"C","enabled":false},
              {"id":"q","title":"Search","type":"input","value":"jazz"}]}""",
        )!!
        assertEquals(listOf("a", "c", "q"), screen.items.map { it.id })
        assertNull(screen.items[0].icon)
        assertFalse(screen.items[1].enabled)
        assertTrue(screen.items[2].input)
        assertEquals("jazz", screen.items[2].value)
    }

    @Test
    fun aMessageKeepsItsTextAndDropsItems() {
        val screen = GearslipScreen.parse(
            """{"type":"message","text":"Signed out.\u0007","items":[{"id":"x","title":"X"}],"actions":[{"id":"in","title":"Sign in"}]}""",
        )!!
        assertEquals("Signed out.", screen.text)
        assertTrue(screen.items.isEmpty())
        assertEquals("in", screen.actions.single().id)
    }
}

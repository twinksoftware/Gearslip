package app.seb3thehacker.gearslip.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarCardsTest {
    private fun card(app: String, id: String, title: String = id, endsAt: Long = 1_000) =
        CarCard(BarItems.keyFor(app), id, title, "", null, endsAt)

    // What an app sends

    @Test
    fun textIsCutToLengthOnOneLine() {
        val card = CardText.of(" tour ", "Stray\n Kids   on tour", "x".repeat(500), null)
        assertEquals("tour", card.id)
        assertEquals("Stray Kids on tour", card.title)
        assertEquals(80, card.text.length)
    }

    @Test
    fun aCardLastsADayAtMost() {
        val day = CardText.MAX_SECONDS * 1000
        assertEquals(60_000, CardText.of("a", "b", null, 60).lastsMs)
        assertEquals(day, CardText.of("a", "b", null, null).lastsMs)
        assertEquals(day, CardText.of("a", "b", null, -5).lastsMs)
        assertEquals(day, CardText.of("a", "b", null, Long.MAX_VALUE).lastsMs)
    }

    // The cards held

    @Test
    fun theSameIdReplacesTheCardWhereItStands() {
        val cards = listOf(card("skz", "seoul"), card("skz", "tokyo"))
        val next = CarCards.withCard(cards, card("skz", "tokyo", "Tokyo in 3 days"), 0)
        assertEquals(listOf("seoul", "Tokyo in 3 days"), next.map { it.title })
    }

    @Test
    fun twoAppsCanUseTheSameId() {
        assertEquals(2, CarCards.withCard(listOf(card("skz", "a")), card("garage", "a"), 0).size)
    }

    @Test
    fun anAppsOldestCardGoesPastTheLimit() {
        var cards = listOf(card("garage", "door"))
        listOf("1", "2", "3", "4").forEach { cards = CarCards.withCard(cards, card("skz", it), 0) }
        assertEquals(listOf("4", "3", "2", "door"), cards.map { it.id })
    }

    @Test
    fun aCardWhoseTimeIsUpIsDropped() {
        val cards = listOf(card("skz", "old", endsAt = 100), card("skz", "new", endsAt = 900))
        assertEquals(listOf("next", "new"), CarCards.withCard(cards, card("skz", "next"), 100).map { it.id })
    }

    @Test
    fun cardsFollowTheDriversOrderAndSwitches() {
        val cards = listOf(card("skz", "a"), card("garage", "b"), card("blocked", "c"))
        val items = listOf(BarItem("app:garage", true), BarItem("app:blocked", false), BarItem("app:skz", true))
        assertEquals(listOf("b", "a"), CarCards.ranked(cards, items, cardsOn = true).map { it.id })
        assertTrue(CarCards.ranked(cards, items, cardsOn = false).isEmpty())
    }

    // The saved order

    @Test
    fun theOrderSurvivesBeingSaved() {
        val items = listOf(BarItem("app:skz", false, ask = true), BarItem(BarItems.MUSIC, false), BarItem(BarItems.TURN, true), BarItem(BarItems.OTHERS, true), BarItem(BarItems.CONTACTS, false))
        assertEquals(items, BarItems.decode(BarItems.encode(items)))
    }

    @Test
    fun turnAndMusicAreAlwaysListed() {
        assertEquals(BarItems.DEFAULT, BarItems.decode(""))
        assertEquals(BarItems.DEFAULT, BarItems.decode("not json"))
        assertEquals(
            listOf("app:skz", BarItems.TURN, BarItems.MUSIC, BarItems.OTHERS, BarItems.CONTACTS),
            BarItems.decode(BarItems.encode(listOf(BarItem("app:skz", true)))).map { it.key },
        )
    }

    @Test
    fun movingSwapsTwoItems() {
        val moved = BarItems.swapped(BarItems.DEFAULT, BarItems.MUSIC, BarItems.TURN)
        assertEquals(listOf(BarItems.MUSIC, BarItems.TURN, BarItems.OTHERS, BarItems.CONTACTS), moved.map { it.key })
        assertEquals(BarItems.DEFAULT, BarItems.swapped(BarItems.DEFAULT, "gone", BarItems.TURN))
    }

    // Who gives way

    private val turn = BarWant("turn", 290f)
    private val music = BarWant("music", 220f)
    private val small = BarWant("card", 140f)

    @Test
    fun theLowestGivesWayFirst() {
        assertEquals(setOf("turn", "music", "card"), fitBar(listOf(turn, music, small), 670f))
        assertEquals(setOf("turn", "music"), fitBar(listOf(turn, music, small), 669f))
        assertEquals(setOf("turn"), fitBar(listOf(turn, music), 519f))
        assertEquals(setOf("music", "card"), fitBar(listOf(music, small, turn), 519f))
    }

    @Test
    fun aSmallerItemTakesTheRoomABiggerOneCannotUse() {
        assertEquals(setOf("turn", "card"), fitBar(listOf(turn, music, small), 450f))
    }

    @Test
    fun theFirstShowsHoweverSmallTheBar() {
        assertEquals(setOf("turn"), fitBar(listOf(turn, small), 100f))
        assertTrue(fitBar(emptyList(), 100f).isEmpty())
    }

    @Test
    fun favouritesLeaveRoomForTheTurn() {
        assertEquals(0, favouritesThatFit(200f))
        assertEquals(0, favouritesThatFit(343f))
        assertEquals(1, favouritesThatFit(344f))
        assertEquals(3, favouritesThatFit(460f))
        assertEquals(1, favouritesThatFitRail(300f))
        assertEquals(3, favouritesThatFitRail(480f))
    }
}

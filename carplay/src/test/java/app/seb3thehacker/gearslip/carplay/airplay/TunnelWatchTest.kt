package app.seb3thehacker.gearslip.carplay.airplay

import org.junit.Assert.assertEquals
import org.junit.Test

/** A 2023 Bolt that takes the screen but sometimes never moves its iAP2 link to Wi-Fi. */
class TunnelWatchTest {
    private var now = 0L
    private val did = mutableListOf<String>()

    private fun watch(
        opensAt: Long = Long.MAX_VALUE,
        endsAt: Long = Long.MAX_VALUE,
    ) = TunnelWatch(
        opened = { now >= opensAt },
        current = { now < endsAt },
        askAgain = { did += "ask@$now" },
        startOver = { did += "over@$now" },
        sleep = { now += it },
    ).run()

    @Test
    fun aCarThatOpensItsLinkIsLeftAlone() {
        watch(opensAt = 1_100)
        assertEquals(emptyList<String>(), did)
    }

    @Test
    fun askingAgainIsEnoughForACarThatThenOpensIt() {
        watch(opensAt = 3_000)
        assertEquals(listOf("ask@2500"), did)
    }

    @Test
    fun aCarThatNeverOpensItIsStartedOver() {
        watch()
        assertEquals(listOf("ask@2500", "over@6000"), did)
    }

    @Test
    fun aSessionThatEndedIsNotStartedOver() {
        watch(endsAt = 4_000)
        assertEquals(listOf("ask@2500"), did)
    }

    @Test
    fun aCarNewToThePhoneIsStartedOverToo() {
        assertEquals(TunnelWatch.MAX_START_OVERS_UNKNOWN, TunnelWatch.startOversFor(opensIt = false, worksWithout = false))
    }

    @Test
    fun aCarThatWorksWithoutTheLinkIsNotInterruptedAgain() {
        assertEquals(0, TunnelWatch.startOversFor(opensIt = false, worksWithout = true))
        assertEquals(TunnelWatch.MAX_START_OVERS, TunnelWatch.startOversFor(opensIt = true, worksWithout = true))
    }
}

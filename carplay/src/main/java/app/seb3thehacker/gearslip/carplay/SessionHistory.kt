package app.seb3thehacker.gearslip.carplay

/**
 * What came before each CarPlay session in this run of the app, for the log.
 *
 * In 19 sessions on one 2023 Bolt (2026-12-28 and 29) the messages were the same whether the car
 * moved its link to Wi-Fi or not. It didn't in the 3 that were a phone's first with the car, nor in
 * the 4 that followed a session the phone had ended in the same run. It did in the other 12, and in
 * all 6 where the car had called the phone. The cause isn't known, so the log says which of these held.
 */
internal class SessionHistory {
    private class End(
        val at: Long,
        val how: String,
        val linkOpened: Boolean,
    )

    private var count = 0
    private var last: End? = null

    /** The picture is up. [now] is in milliseconds; [before] counts earlier sessions with this car. */
    @Synchronized
    fun started(
        now: Long,
        source: String,
        before: Int,
    ): String {
        count++
        val previous =
            last?.let { "the last one ended ${(now - it.at) / 1000}s ago (${it.how}, Wi-Fi link ${if (it.linkOpened) "opened" else "never opened"})" }
                ?: "none ended before it"
        return "session $count of this run, $before before it with this car, $source; $previous"
    }

    @Synchronized
    fun ended(
        now: Long,
        how: String,
        linkOpened: Boolean,
    ) {
        last = End(now, how, linkOpened)
    }

    companion object {
        /** One for the whole process: a [CarPlaySession] lasts only until Disconnect. */
        val shared = SessionHistory()
    }
}

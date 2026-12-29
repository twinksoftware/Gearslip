package app.seb3thehacker.gearslip.carplay.airplay

import android.content.Context

/**
 * Watches for the car to move its iAP2 link to Wi-Fi once the screen is up.
 *
 * A 2023 Bolt does so within 1.1 s, or never: 3 sessions of 10 on 2026-12-28 had the same
 * handshake to the letter and no link. It ended each of those 50 to 57 s later, and then ignored
 * the phone for a minute or more. So the car is asked once more, and then the session starts over
 * while the car still listens.
 */
class TunnelWatch(
    private val opened: () -> Boolean,
    /** The session this watch belongs to is still the one running. */
    private val current: () -> Boolean,
    private val askAgain: () -> Unit,
    private val startOver: () -> Unit,
    private val sleep: (Long) -> Unit = Thread::sleep,
) {
    /** Blocks until the link is up, the session is gone, or the watch has started it over. */
    fun run() {
        if (waitFor(ASK_AGAIN_MILLIS)) return
        askAgain()
        if (waitFor(START_OVER_MILLIS - ASK_AGAIN_MILLIS)) return
        startOver()
    }

    /** True when there is nothing left to do. */
    private fun waitFor(millis: Long): Boolean {
        var left = millis
        while (left > 0) {
            if (opened() || !current()) return true
            sleep(STEP_MILLIS)
            left -= STEP_MILLIS
        }
        return opened() || !current()
    }

    companion object {
        const val ASK_AGAIN_MILLIS = 2_500L
        const val START_OVER_MILLIS = 6_000L
        private const val STEP_MILLIS = 100L

        /** More failures in a row than this, and the session is left to the car. */
        const val MAX_START_OVERS = 3

        private const val FILE = "carplay_wifi_link"

        /** Some receivers never open the link and work without it, so only a car that has is started over. */
        fun carOpensIt(
            context: Context,
            car: String,
        ): Boolean = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(car, false)

        fun rememberCarOpensIt(
            context: Context,
            car: String,
        ) {
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(car, true).apply()
        }
    }
}

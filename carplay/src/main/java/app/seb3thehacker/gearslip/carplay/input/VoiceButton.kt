package app.seb3thehacker.gearslip.carplay.input

/**
 * Turns the car's `requestSiri` commands into presses of its voice button. A 2023 Bolt sends more
 * than one for a press, and what tells them apart isn't known yet, so the first counts and the
 * rest are ignored until [QUIET_MS] has passed without one.
 */
internal class VoiceButton {
    private var lastAt: Long? = null

    /** A command arrived at [now], in milliseconds of a clock that never goes back. True for a new press. */
    @Synchronized
    fun onRequest(now: Long): Boolean {
        val last = lastAt
        lastAt = now
        return last == null || now - last >= QUIET_MS
    }

    companion object {
        const val QUIET_MS = 1_000L

        /** A command's params for the log: numbers and switches as they are, only the type of anything else. */
        fun describe(params: Any?): String =
            when (params) {
                null -> "none"
                is Number, is Boolean -> params.toString()
                is Map<*, *> -> params.entries.joinToString(prefix = "{", postfix = "}") { "${it.key}=${describe(it.value)}" }
                else -> "<${params.javaClass.simpleName}>"
            }
    }
}

package app.seb3thehacker.gearslip.audio

/**
 * How often a phone that keeps unmuting itself is muted again. In a 2024 Skoda something turned
 * the sound back on each time Gearslip muted it, ten times a second, and the volume rose and fell
 * for the whole drive (issue #271). A burst of unmutes earns a pause, since a held volume key
 * makes one too; after [MAX_BURSTS] the phone is left as it is until the next recording.
 */
internal class MuteLimit {
    enum class Answer { MUTE, PAUSE, GIVE_UP }

    private val recent = ArrayDeque<Long>()
    private var bursts = 0

    /** The phone came back on at [now], in milliseconds. */
    fun unmuted(now: Long): Answer {
        if (bursts >= MAX_BURSTS) return Answer.GIVE_UP
        while (recent.isNotEmpty() && now - recent.first() >= WINDOW_MS) recent.removeFirst()
        if (recent.size < MAX_IN_WINDOW) {
            recent.addLast(now)
            return Answer.MUTE
        }
        recent.clear()
        bursts++
        return if (bursts >= MAX_BURSTS) Answer.GIVE_UP else Answer.PAUSE
    }

    companion object {
        private const val WINDOW_MS = 3_000L
        private const val MAX_IN_WINDOW = 5
        private const val MAX_BURSTS = 3

        /** How long a [Answer.PAUSE] lasts before the phone is muted again. */
        const val PAUSE_MS = 2_000L
    }
}

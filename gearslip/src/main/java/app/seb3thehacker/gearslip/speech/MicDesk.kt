package app.seb3thehacker.gearslip.speech

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Decides which car app gets the microphone, and when it loses it. One app at a time, and
 * Gearslip's own voice goes before any of them: while it listens no app gets in, and the one
 * already listening is put out.
 */
internal class MicDesk {

    /** One app's turn at the microphone. [allowed] is asked again for every piece of audio. */
    class Turn(private val allowed: () -> Boolean) {
        @Volatile private var over = false
        private val closed = CountDownLatch(1)

        /** Whether the app may still hear anything. Once false, it stays false. */
        fun live(): Boolean {
            if (!over && !allowed()) over = true
            return !over
        }

        fun end() { over = true }

        /** Whether the app stopped of its own accord, rather than being put out. */
        @Volatile var endedByApp = false
            private set

        fun endByApp() {
            if (!over) endedByApp = true
            over = true
        }

        /** The microphone is closed, so the next listener can open it. */
        fun closed() {
            over = true
            closed.countDown()
        }

        fun awaitClosed(ms: Long): Boolean = closed.await(ms, TimeUnit.MILLISECONDS)
    }

    private val voices = mutableSetOf<Any>()
    private var turn: Turn? = null

    /** A turn for an app, ending any other app's. Null when it isn't [allowed] or Gearslip is listening. */
    @Synchronized
    fun lend(allowed: () -> Boolean): Turn? {
        if (voices.isNotEmpty() || !allowed()) return null
        turn?.end()
        return Turn(allowed).also { turn = it }
    }

    /** Gearslip starts listening. Returns the app's turn it ended, whose microphone may still be closing. */
    @Synchronized
    fun voiceStarts(voice: Any): Turn? {
        voices += voice
        return turn?.also { it.end() }.also { turn = null }
    }

    @Synchronized
    fun voiceEnds(voice: Any) { voices -= voice }
}

package app.seb3thehacker.gearslip.car

/** What the driver can say once a reply has been read back. */
internal enum class ReplyCommand {
    CANCEL, CHANGE, SEND;

    companion object {
        /**
         * The command in [text], or null for talk that wasn't meant for Gearslip. Sending can't be
         * undone, so it takes a short phrase: a passenger or the radio saying "okay" in the middle
         * of a sentence doesn't send anything. "No, change it" is a change, not a cancel.
         */
        fun of(text: String): ReplyCommand? {
            val words = replyWords(text)
            return when {
                "cancel" in words -> CANCEL
                words.any { it in CHANGE_WORDS } -> CHANGE
                words.any { it in CANCEL_WORDS } -> CANCEL
                "send" in words && words.size <= MAX_SEND_WORDS -> SEND
                words.any { it in YES_WORDS } && words.size <= MAX_YES_WORDS -> SEND
                else -> null
            }
        }

        private const val MAX_SEND_WORDS = 6
        private const val MAX_YES_WORDS = 3
        private val CANCEL_WORDS = setOf("stop", "don't", "no", "nope")
        private val CHANGE_WORDS = setOf("change", "redo", "again", "edit", "wrong", "fix")
        private val YES_WORDS = setOf("yes", "yeah", "yep", "ok", "okay", "go")
    }
}

internal fun replyWords(text: String) = text.lowercase().split(Regex("[^a-z']+")).filter { it.isNotEmpty() }

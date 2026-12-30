package app.seb3thehacker.gearslip.car

/** Answers what [AssistantCommands] doesn't understand. */
interface Assistant {

    /** What came back: words to say, or a command to run. */
    sealed interface Answer {
        data class Say(val text: String) : Answer
        data class Run(val command: String) : Answer
    }

    /**
     * Never throws for a failure: it comes back as words to say. Cancelling the coroutine drops
     * the answer.
     */
    suspend fun ask(heard: String): Answer

    companion object {
        /** The one the driver set up, or null. */
        val current: Assistant? get() = ServerAssistant.takeIf { it.enabled }
    }
}

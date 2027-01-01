package app.seb3thehacker.gearslip.car

import android.content.Context

/** Answers what [AssistantCommands] doesn't understand. */
interface Assistant {

    /** What came back: words to say, or a command to run. */
    sealed interface Answer {
        /** [expectsReply] when [text] asks the driver something, so the microphone should open again. */
        data class Say(val text: String, val expectsReply: Boolean = false) : Answer
        data class Run(val command: String) : Answer
    }

    /** Whether a command it hands back may place a call. Only for one the driver runs themselves. */
    val mayCall: Boolean get() = false

    /**
     * Never throws for a failure: it comes back as words to say. Cancelling the coroutine drops
     * the answer. [isReply] when the driver is answering this assistant's own question.
     */
    suspend fun ask(heard: String, isReply: Boolean): Answer

    companion object {
        /** The one the driver picked, or null when there is none to ask. */
        suspend fun current(context: Context): Assistant? = when (val choice = CarSettings.voiceAssistant.value) {
            AssistantChoice.None -> null
            AssistantChoice.Server -> ServerAssistant.takeIf { it.enabled }
            is AssistantChoice.App -> AssistantApps.assistant(context, choice)
        }
    }
}

/** Who gets the phrases Gearslip has no command for. */
sealed interface AssistantChoice {
    data object None : AssistantChoice

    /** The driver's own AI server, [CarSettings.aiServer]. */
    data object Server : AssistantChoice

    /**
     * Another app's assistant. [signer] is the certificate it had when the driver turned it on:
     * a copy signed by someone else has to be turned on again. [label] is its name back then.
     */
    data class App(val component: String, val signer: String, val label: String) : AssistantChoice

    fun encode(): String = when (this) {
        None -> "none"
        Server -> "server"
        is App -> "app|$component|$signer|$label"
    }

    companion object {
        /** Null for a setting never made, or one that can't be read. */
        fun decode(stored: String): AssistantChoice? = when {
            stored == "none" -> None
            stored == "server" -> Server
            stored.startsWith("app|") -> stored.split("|", limit = 4)
                .takeIf { it.size == 4 && it[1].isNotEmpty() && it[2].isNotEmpty() }
                ?.let { App(it[1], it[2], it[3]) }
            else -> null
        }
    }
}

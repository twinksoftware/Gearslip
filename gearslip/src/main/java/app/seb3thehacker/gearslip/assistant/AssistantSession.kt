package app.seb3thehacker.gearslip.assistant
import kotlinx.coroutines.ensureActive

/** In-memory context only. A generation prevents a cancelled request from restoring old history. */
class ConversationSession(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private var generation = 0L
    private var identity: AssistantConfig? = null
    private var id: String? = null
    private var touched = 0L

    @Synchronized fun reset() { generation++; id = null; identity = null }

    suspend fun process(config: AssistantConfig, backend: ConversationBackend, text: String): ConversationReply {
        val ticket: Long
        val previous: String?
        synchronized(this) {
            if (identity != config || now() - touched >= config.sessionMinutes * 60_000L || !config.memory) {
                reset(); identity = config
            }
            ticket = ++generation
            previous = id
        }
        val reply = backend.process(text, previous)
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        synchronized(this) {
            if (ticket != generation) throw kotlinx.coroutines.CancellationException("Outdated conversation")
            id = reply.conversationId.takeIf { config.memory && reply.responseType != "error" }
            touched = now()
        }
        return reply
    }
}

object AssistantSession {
    val conversation = ConversationSession()
    fun reset() = conversation.reset()
}

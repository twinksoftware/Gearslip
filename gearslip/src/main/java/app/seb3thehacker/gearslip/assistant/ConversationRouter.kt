package app.seb3thehacker.gearslip.assistant

/** Routing is independent of recognition. Message dictation never enters this class. */
object ConversationRouter {
    suspend fun process(
        config: AssistantConfig,
        text: String,
        fromApp: Boolean,
        builtIn: suspend () -> ConversationReply,
        local: suspend () -> ConversationReply?,
        remote: suspend (String) -> ConversationReply,
        reset: () -> Unit,
    ): ConversationReply {
        if (fromApp || config.mode == AssistantMode.BUILT_IN) return builtIn()
        val external = HybridRouting.externalText(text, config.prefix)
        if ((external ?: text).trim().lowercase().trimEnd('.', '!', '?') in setOf("reset conversation", "clear conversation history")) {
            reset()
            return ConversationReply("Conversation history cleared.")
        }
        if (config.mode == AssistantMode.HYBRID && external == null) local()?.let { return it }
        return remote(external ?: text)
    }
}

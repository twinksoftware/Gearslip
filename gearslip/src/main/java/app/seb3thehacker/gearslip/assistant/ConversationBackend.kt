package app.seb3thehacker.gearslip.assistant

interface ConversationBackend {
    suspend fun process(text: String, conversationId: String? = null): ConversationReply
}

data class ConversationReply(
    val text: String,
    val conversationId: String? = null,
    val continueConversation: Boolean = false,
    val responseType: String = "action_done",
    val audio: ByteArray? = null,
)

/** Only fixed, credential-free messages cross the transport boundary. */
class AssistantFailure(message: String) : Exception(message)

enum class AssistantMode { BUILT_IN, HOME_ASSISTANT, HYBRID }
enum class AssistantVoice { ANDROID, HOME_ASSISTANT, TEXT_ONLY }

data class AssistantConfig(
    val mode: AssistantMode = AssistantMode.BUILT_IN,
    val url: String = "",
    val agent: String = "conversation.home_assistant",
    val language: String = "en",
    val prefix: String = "GLaDOS",
    val memory: Boolean = true,
    val followUp: Boolean = false,
    val sessionMinutes: Int = 5,
    val voice: AssistantVoice = AssistantVoice.ANDROID,
    val pipeline: String = "",
)

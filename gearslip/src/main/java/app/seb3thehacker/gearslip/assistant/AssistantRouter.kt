package app.seb3thehacker.gearslip.assistant

import android.content.Context
import app.seb3thehacker.gearslip.car.AssistantCommands
import app.seb3thehacker.gearslip.car.CarEnvironment
import app.seb3thehacker.gearslip.car.CarNavigator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object AssistantRouter {
    suspend fun process(context: Context, navigator: CarNavigator, frame: CarEnvironment.Frame, text: String, fromApp: Boolean): ConversationReply {
        val config = AssistantSettings.config.value
        return ConversationRouter.process(config, text, fromApp,
            builtIn = { ConversationReply(AssistantCommands.handle(context, navigator, frame, text, fromApp)) },
            local = {
                when (val result = AssistantCommands.handleLocal(context, navigator, frame, text, strict = true)) {
                    is AssistantCommands.LocalResult.Handled -> ConversationReply(result.text)
                    AssistantCommands.LocalResult.Unrecognized -> null
                }
            },
            remote = { original ->
                withContext(Dispatchers.IO) {
                    val backend = HomeAssistantBackend(config, AssistantSettings.token())
                    AssistantSession.conversation.process(config, backend, original)
                }
            },
            reset = AssistantSession::reset,
        )
    }
}

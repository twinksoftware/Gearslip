package app.seb3thehacker.gearslip.assistant

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ConversationRouterTest {
    private val builtin = ConversationReply("built-in")
    private val native = ConversationReply("native")

    @Test fun backendSelectionAndOriginalText() = runBlocking {
        for (mode in AssistantMode.entries) {
            val calls = mutableListOf<String>()
            val result = ConversationRouter.process(AssistantConfig(mode=mode),"Hello, Zürich!",false,
                builtIn={calls += "built-in"; builtin},local={calls += "local"; null},
                remote={calls += it; ConversationReply("remote")},reset={fail()})
            if (mode == AssistantMode.BUILT_IN) { assertEquals(builtin,result); assertEquals(listOf("built-in"),calls) }
            else { assertEquals("remote",result.text); assertEquals("Hello, Zürich!",calls.last()); assertEquals(mode == AssistantMode.HYBRID,calls.contains("local")) }
        }
    }
    @Test fun explicitPrefixBypassesAllLocalCommands() = runBlocking {
        val result = ConversationRouter.process(AssistantConfig(mode=AssistantMode.HYBRID),"GLaDOS, Stop the fan!",false,
            builtIn={fail();builtin},local={fail();native},remote={assertEquals("Stop the fan!",it);ConversationReply("remote")},reset={fail()})
        assertEquals("remote",result.text)
    }
    @Test fun nativeCommandsWorkWithoutRemoteServer() = runBlocking {
        val result = ConversationRouter.process(AssistantConfig(mode=AssistantMode.HYBRID),"Play an album",false,
            builtIn={fail();builtin},local={native},remote={throw AssistantFailure("offline")},reset={fail()})
        assertEquals(native,result)
    }
    @Test fun appCommandsKeepExistingTrustBoundary() = runBlocking {
        for (mode in AssistantMode.entries) {
            val result = ConversationRouter.process(AssistantConfig(mode=mode),"text",true,
                builtIn={builtin},local={fail();native},remote={fail();native},reset={fail()})
            assertEquals(builtin,result)
        }
    }
    @Test fun resetNeverReachesRemote() = runBlocking {
        var reset = false
        ConversationRouter.process(AssistantConfig(mode=AssistantMode.HYBRID),"GLaDOS, reset conversation.",false,
            builtIn={fail();builtin},local={fail();native},remote={fail();native},reset={reset=true})
        assertTrue(reset)
    }
}

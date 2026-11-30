package app.seb3thehacker.gearslip.assistant

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ConversationSessionTest {
    @Test fun memoryResetExpiryAndIsolation() = runBlocking {
        var time = 0L
        val session = ConversationSession { time }
        val ids = mutableListOf<String?>()
        val backend = object : ConversationBackend {
            override suspend fun process(text: String, conversationId: String?): ConversationReply {
                ids += conversationId; return ConversationReply("answer", "context")
            }
        }
        val config = AssistantConfig(url = "http://one", agent = "one")
        session.process(config, backend, "one"); session.process(config, backend, "two")
        session.reset(); session.process(config, backend, "three")
        time = 300_001; session.process(config, backend, "four")
        session.process(config.copy(agent = "two"), backend, "five")
        session.process(config.copy(url = "http://two"), backend, "six")
        session.process(config.copy(memory = false), backend, "seven")
        session.process(config.copy(memory = false), backend, "eight")
        assertEquals(listOf(null, "context", null, null, null, null, null, null), ids)
    }

    @Test fun oldResponsesCannotOverwriteNewerSession() = runBlocking {
        val session = ConversationSession()
        val gate = CompletableDeferred<Unit>()
        val stale = async {
            session.process(AssistantConfig(), object : ConversationBackend {
                override suspend fun process(text: String, conversationId: String?): ConversationReply {
                    gate.await(); return ConversationReply("stale", "old")
                }
            }, "old")
        }
        yield()
        val fresh = object : ConversationBackend {
            override suspend fun process(text: String, conversationId: String?) = ConversationReply("fresh", "new")
        }
        session.process(AssistantConfig(), fresh, "new"); gate.complete(Unit)
        try { stale.await(); fail() } catch (_: CancellationException) {}
        var observed: String? = null
        session.process(AssistantConfig(), object : ConversationBackend {
            override suspend fun process(text: String, conversationId: String?): ConversationReply { observed = conversationId; return ConversationReply("ok") }
        }, "check")
        assertEquals("new", observed)
    }

    @Test fun resetInvalidatesInFlightResponse() = runBlocking {
        val session = ConversationSession()
        val gate = CompletableDeferred<Unit>()
        val job = async { session.process(AssistantConfig(), object : ConversationBackend {
            override suspend fun process(text: String, conversationId: String?): ConversationReply { gate.await(); return ConversationReply("old", "old") }
        }, "test") }
        yield(); session.reset(); gate.complete(Unit)
        try { job.await(); fail() } catch (_: CancellationException) {}
    }

    @Test fun configRoundTripsAndDefaultsRemainBuiltIn() {
        assertEquals(AssistantMode.BUILT_IN, AssistantSettings.decode(null).mode)
        val config = AssistantConfig(AssistantMode.HYBRID, "https://example.com", "conversation.test", "ro", "My Assistant", false, true, 30, AssistantVoice.HOME_ASSISTANT, "pipeline")
        assertEquals(config, AssistantSettings.decode(AssistantSettings.encode(config)))
        assertFalse(AssistantSettings.encode(config).contains("token"))
        assertEquals(AssistantConfig(), AssistantSettings.decode("bad json"))
    }
}

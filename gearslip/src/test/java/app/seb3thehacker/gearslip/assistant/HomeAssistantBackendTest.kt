package app.seb3thehacker.gearslip.assistant

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test

class HomeAssistantBackendTest {
    private lateinit var server: MockWebServer
    private lateinit var config: AssistantConfig
    @Before fun setup() { server = MockWebServer(); server.start(); config = AssistantConfig(url = server.url("/").toString(), agent = "conversation.test") }
    @After fun teardown() { server.shutdown() }
    private fun backend(c: AssistantConfig = config, client: OkHttpClient = OkHttpClient.Builder().retryOnConnectionFailure(false).readTimeout(1, TimeUnit.SECONDS).build()) = HomeAssistantBackend(c, "private-test-token", client)
    private fun json(text: String = "Hello", type: String = "action_done", id: String = "session", more: Boolean = true) = JSONObject()
        .put("conversation_id", id).put("continue_conversation", more).put("response", JSONObject().put("response_type", type)
            .put("speech", JSONObject().put("plain", JSONObject().put("speech", text)))).toString()
    private fun enqueue(body: String) = server.enqueue(MockResponse().setBody(body))
    private suspend fun failure(block: suspend () -> Unit): String {
        try { block(); fail("Expected failure") } catch (e: AssistantFailure) { return e.message.orEmpty() }
        error("unreachable")
    }

    @Test fun successfulRequestPreservesTextAndContext() = runBlocking {
        enqueue(json())
        val reply = backend().process("Hello, GLaDOS!", "previous")
        val request = server.takeRequest()
        assertEquals("/api/conversation/process", request.path)
        assertEquals("Bearer private-test-token", request.getHeader("Authorization"))
        val body = JSONObject(request.body.readUtf8())
        assertEquals("Hello, GLaDOS!", body.getString("text")); assertEquals("previous", body.getString("conversation_id"))
        assertEquals("conversation.test", body.getString("agent_id")); assertEquals("en", body.getString("language"))
        assertEquals("Hello", reply.text); assertEquals("session", reply.conversationId); assertTrue(reply.continueConversation)
    }

    @Test fun freshRequestOmitsConversationId() = runBlocking {
        enqueue(json()); backend().process("Hi")
        assertFalse(JSONObject(server.takeRequest().body.readUtf8()).has("conversation_id"))
    }

    @Test fun authenticationFailuresHaveSafeActionableMessages() = runBlocking {
        for (code in listOf(401,403)) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("private-test-token"))
            val message = failure { backend().process("Hi") }
            assertTrue(message.contains("authentication")); assertFalse(message.contains("private-test-token"))
        }
    }

    @Test fun invalidUrlsAreRejectedBeforeRequests() {
        for (url in listOf("", "not a url", "file:///test", "https://user:secret@example.com", "https://example.com/?token=secret", "https://example.com/#token")) {
            try { HomeAssistantBackend.validateUrl(url); fail(url) } catch (_: AssistantFailure) { }
        }
        assertEquals("http://192.168.1.10:8123/", HomeAssistantBackend.validateUrl("http://192.168.1.10:8123").toString())
        assertEquals("https://example.com/ha/", HomeAssistantBackend.validateUrl("https://example.com/ha").toString())
    }

    @Test fun malformedAndIncompleteJsonAreHandled() = runBlocking {
        for (body in listOf("<html>bad gateway</html>", "{}", "{\"response\":{}}")) {
            enqueue(body); assertTrue(failure { backend().process("Hi") }.isNotBlank())
        }
    }

    @Test fun errorResponsesRetainSpeechButNeverContinue() = runBlocking {
        enqueue(json("Entity not found", "error"))
        val reply = backend().process("test")
        assertEquals("error", reply.responseType); assertEquals("Entity not found", reply.text); assertFalse(reply.continueConversation)
    }

    @Test fun httpFailuresDoNotExposeBodyOrRetry() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("private-test-token"))
        assertTrue(failure { backend().process("test") }.contains("500")); assertEquals(1, server.requestCount)
    }

    @Test fun timeoutDoesNotRetry() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        assertTrue(failure { backend().process("test") }.contains("timed out")); assertEquals(1, server.requestCount)
    }

    @Test fun networkUnavailableDoesNotRetry() = runBlocking {
        val closed = MockWebServer(); closed.start(); val url = closed.url("/").toString(); closed.shutdown()
        assertTrue(failure { backend(config.copy(url = url)).process("test") }.contains("Cannot reach"))
    }

    @Test fun cancellationStopsWaiting() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val job = async { backend().process("test") }
        withContext(Dispatchers.IO) { server.takeRequest(2, TimeUnit.SECONDS) }
        job.cancelAndJoin(); assertTrue(job.isCancelled); assertEquals(1, server.requestCount)
    }

    @Test fun callerTimeoutRemainsCancellation() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        try {
            withTimeout(100) { backend().process("test") }
            fail("Expected cancellation")
        } catch (_: TimeoutCancellationException) { }
        assertEquals(1, server.requestCount)
    }

    @Test fun redirectsAreNotFollowed() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://example.com/stolen"))
        val client = OkHttpClient.Builder().followRedirects(false).build()
        assertTrue(failure { backend(client = client).process("test") }.contains("302")); assertEquals(1, server.requestCount)
    }

    private fun websocket(events: (WebSocket, JSONObject) -> Unit) {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send("{\"type\":\"auth_required\"}") }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val j = JSONObject(text)
                if (j.optString("type") == "auth") {
                    assertEquals("private-test-token", j.getString("access_token")); webSocket.send("{\"type\":\"auth_ok\"}")
                } else events(webSocket, j)
            }
        }))
    }
    private fun event(ws: WebSocket, name: String, data: JSONObject = JSONObject()) {
        ws.send(JSONObject().put("id", 1).put("type", "event").put("event", JSONObject().put("type", name).put("data", data)).toString())
    }

    @Test fun pipelineExecutesIntentOnceAndDownloadsAudio() = runBlocking {
        websocket { ws, command ->
            assertEquals("assist_pipeline/run", command.getString("type")); assertEquals("intent", command.getString("start_stage"))
            assertEquals("tts", command.getString("end_stage")); assertEquals("chosen", command.getString("pipeline"))
            assertEquals("previous", command.getString("conversation_id")); assertEquals("Hello!", command.getJSONObject("input").getString("text"))
            event(ws, "intent-end", JSONObject().put("intent_output", JSONObject(json())))
            event(ws, "tts-end", JSONObject().put("tts_output", JSONObject().put("url", "/api/tts_proxy/test.wav")))
            event(ws, "run-end")
        }
        server.enqueue(MockResponse().setBody("audio"))
        val reply = backend(config.copy(voice = AssistantVoice.HOME_ASSISTANT, pipeline = "chosen")).process("Hello!", "previous")
        assertEquals("Hello", reply.text); assertArrayEquals("audio".toByteArray(), reply.audio)
        assertEquals(2, server.requestCount)
        server.takeRequest(); assertEquals("/api/tts_proxy/test.wav", server.takeRequest().path)
    }

    @Test fun ttsFailureFallsBackWithoutRepeatingIntent() = runBlocking {
        websocket { ws, _ -> event(ws, "intent-end", JSONObject().put("intent_output", JSONObject(json()))); event(ws, "error") }
        val reply = backend(config.copy(voice = AssistantVoice.HOME_ASSISTANT)).process("test")
        assertEquals("Hello", reply.text); assertNull(reply.audio); assertEquals(1, server.requestCount)
    }

    @Test fun untrustedAudioOriginFallsBackWithoutLeakingCredential() = runBlocking {
        websocket { ws, _ ->
            event(ws, "intent-end", JSONObject().put("intent_output", JSONObject(json())))
            event(ws, "tts-end", JSONObject().put("tts_output", JSONObject().put("url", "https://example.com/steal")))
            event(ws, "run-end")
        }
        val reply = backend(config.copy(voice = AssistantVoice.HOME_ASSISTANT)).process("test")
        assertNull(reply.audio); assertEquals(1, server.requestCount)
    }

    @Test fun discoveryUsesOfficialWebsocketCommands() = runBlocking {
        websocket { ws, j ->
            val key = if (j.getString("type") == "conversation/agent/list") "agents" else "pipelines"
            ws.send(JSONObject().put("id", j.getInt("id")).put("type", "result").put("success", true)
                .put("result", JSONObject().put(key, org.json.JSONArray().put(JSONObject().put("id", "test").put("name", "Test")))).toString())
        }
        val result = backend().discover()
        assertEquals("test", result.agents.single().id); assertEquals("Test", result.pipelines.single().name)
    }
}

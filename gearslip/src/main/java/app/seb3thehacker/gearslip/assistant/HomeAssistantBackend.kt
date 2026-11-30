package app.seb3thehacker.gearslip.assistant

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class HomeAssistantBackend(
    private val config: AssistantConfig,
    private val token: String,
    private val client: OkHttpClient = CLIENT,
) : ConversationBackend {
    private val base = validateUrl(config.url)

    override suspend fun process(text: String, conversationId: String?): ConversationReply = guarded {
        if (token.isBlank()) throw AssistantFailure("Enter a Home Assistant access token in settings.")
        if (config.voice == AssistantVoice.HOME_ASSISTANT) pipeline(text, conversationId) else {
            val body = JSONObject().put("text", text).put("language", config.language).put("agent_id", config.agent)
            conversationId?.let { body.put("conversation_id", it) }
            val request = request("api/conversation/process")
                .post(body.toString().toRequestBody(JSON)).build()
            parseReply(JSONObject(execute(request)))
        }
    }

    /** Authenticated discovery has no conversation side effects. */
    suspend fun discover(): Discovery = guarded {
        socket { ws, messages ->
            ws.send(JSONObject().put("id", 1).put("type", "conversation/agent/list").toString())
            val agents = result(messages, 1).getJSONArray("agents")
            ws.send(JSONObject().put("id", 2).put("type", "assist_pipeline/pipeline/list").toString())
            val pipelines = result(messages, 2).getJSONArray("pipelines")
            Discovery(
                (0 until agents.length()).map { agents.getJSONObject(it).let { j -> Choice(j.getString("id"), j.optString("name", j.getString("id"))) } },
                (0 until pipelines.length()).map { pipelines.getJSONObject(it).let { j -> Choice(j.getString("id"), j.optString("name", j.getString("id"))) } },
            )
        }
    }

    private suspend fun pipeline(text: String, conversationId: String?): ConversationReply {
        var completedIntent: ConversationReply? = null
        return try { socket { ws, messages ->
            val command = JSONObject().put("id", 1).put("type", "assist_pipeline/run")
                .put("start_stage", "intent").put("end_stage", "tts").put("input", JSONObject().put("text", text))
                .put("timeout", 85)
            if (config.pipeline.isNotBlank()) command.put("pipeline", config.pipeline)
            conversationId?.let { command.put("conversation_id", it) }
            ws.send(command.toString())
            var reply: ConversationReply? = null
            var audioUrl: String? = null
            try {
                while (true) {
                    val message = JSONObject(messages.receive())
                    if (message.optInt("id") != 1) continue
                    if (message.optString("type") == "result" && !message.optBoolean("success", true)) {
                        throw AssistantFailure("Home Assistant rejected the Assist pipeline. Check the selected pipeline.")
                    }
                    val event = message.optJSONObject("event") ?: continue
                    when (event.optString("type")) {
                        "intent-end" -> { reply = parseReply(event.getJSONObject("data").getJSONObject("intent_output")); completedIntent = reply }
                        "tts-end" -> audioUrl = event.getJSONObject("data").getJSONObject("tts_output").optString("url")
                        "error" -> {
                            // Intent may already have acted. Return its text; never repeat it to obtain speech.
                            if (reply != null) break
                            throw AssistantFailure("Home Assistant's Assist pipeline failed before returning a response.")
                        }
                        "run-end" -> break
                    }
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { if (reply == null) throw e }
            val answer = reply ?: throw AssistantFailure("Home Assistant returned no conversation response.")
            val audio = try {
                audioUrl?.takeIf { it.isNotBlank() }?.let { downloadAudio(it) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            answer.copy(audio = audio)
        } } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            completedIntent ?: throw e
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { completedIntent ?: throw e }
    }

    private suspend fun downloadAudio(path: String): ByteArray {
        val url = base.resolve(path) ?: throw AssistantFailure("Invalid speech audio URL.")
        // Never send the credential to another host, a downgrade, or userinfo supplied by a response.
        if (url.scheme != base.scheme || url.host != base.host || url.port != base.port || url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw AssistantFailure("Home Assistant returned an audio URL on another server.")
        }
        return response(Request.Builder().url(url).header("Authorization", "Bearer $token").build()) { response ->
            val body = response.body ?: throw AssistantFailure("Home Assistant returned no speech audio.")
            val bytes = body.byteStream().readBounded(MAX_AUDIO)
            if (bytes.size > MAX_AUDIO) throw AssistantFailure("Home Assistant speech audio is too large.")
            bytes
        }
    }

    private suspend fun <T> socket(block: suspend (WebSocket, Channel<String>) -> T): T = withTimeout(95_000) {
        val messages = Channel<String>(64)
        val ws = client.newWebSocket(request("api/websocket").build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.length > MAX_JSON || messages.trySend(text).isFailure) {
                    messages.close(AssistantFailure("Home Assistant sent too much data.")); webSocket.cancel()
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                response?.close()
                messages.close(AssistantFailure("Home Assistant connection was interrupted. Check connectivity before trying again."))
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                messages.close(AssistantFailure("Home Assistant closed the connection."))
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                messages.close(AssistantFailure("Home Assistant closed the connection."))
            }
        })
        try {
            if (JSONObject(messages.receive()).optString("type") != "auth_required") throw AssistantFailure("Unexpected Home Assistant authentication response.")
            ws.send(JSONObject().put("type", "auth").put("access_token", token).toString())
            if (JSONObject(messages.receive()).optString("type") != "auth_ok") throw AssistantFailure("Home Assistant authentication failed. Check your access token.")
            block(ws, messages)
        } finally { ws.cancel(); messages.cancel() }
    }

    private suspend fun result(messages: Channel<String>, id: Int): JSONObject {
        while (true) {
            val j = JSONObject(messages.receive())
            if (j.optInt("id") != id) continue
            if (!j.optBoolean("success")) throw AssistantFailure("Home Assistant discovery failed. You can enter an agent or pipeline ID manually.")
            return j.getJSONObject("result")
        }
    }

    private fun request(path: String): Request.Builder = Request.Builder()
        .url(base.newBuilder().addPathSegments(path).build()).header("Authorization", "Bearer $token")

    private suspend fun execute(request: Request): String = response(request) {
        val bytes = it.body?.byteStream()?.readBounded(MAX_JSON) ?: throw AssistantFailure("Empty Home Assistant response.")
        if (bytes.size > MAX_JSON) throw AssistantFailure("Home Assistant response is too large.")
        String(bytes, Charsets.UTF_8)
    }

    private suspend fun <T> response(request: Request, read: (Response) -> T): T = withContext(Dispatchers.IO) {
        val call = client.newCall(request)
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(if (e is SocketTimeoutException) AssistantFailure("Home Assistant timed out. The request may have executed; check before trying again.")
                    else AssistantFailure("Cannot reach Home Assistant. The request may have executed; check connectivity before trying again."))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val value = response.use {
                            when (it.code) {
                                401, 403 -> throw AssistantFailure("Home Assistant authentication failed. Check your access token.")
                            }
                            if (!it.isSuccessful) throw AssistantFailure("Home Assistant returned HTTP ${it.code}. Check the server and agent settings.")
                            read(it)
                        }
                        continuation.resume(value)
                    } catch (_: org.json.JSONException) { continuation.resumeWithException(AssistantFailure("Home Assistant returned an invalid response."))
                    } catch (e: AssistantFailure) { continuation.resumeWithException(e)
                    } catch (_: Exception) { continuation.resumeWithException(AssistantFailure("Could not read Home Assistant's response. The request may have executed.")) }
                }
            })
        }
    }

    data class Choice(val id: String, val name: String)
    data class Discovery(val agents: List<Choice>, val pipelines: List<Choice>)

    companion object {
        private const val MAX_JSON = 1_048_576
        private const val MAX_AUDIO = 12 * 1_048_576
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val CLIENT = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS).callTimeout(95, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false).build()

        fun validateUrl(raw: String): HttpUrl {
            val url = raw.trim().toHttpUrlOrNull()
                ?: throw AssistantFailure("Enter an http:// or https:// Home Assistant server URL.")
            if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) {
                throw AssistantFailure("The server URL must not contain credentials, a query, or a fragment.")
            }
            return url.newBuilder().encodedPath(url.encodedPath.trimEnd('/') + "/").build()
        }

        private fun java.io.InputStream.readBounded(limit: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (out.size() <= limit) {
                val count = read(buffer, 0, minOf(buffer.size, limit + 1 - out.size()))
                if (count < 0) break
                out.write(buffer, 0, count)
            }
            return out.toByteArray()
        }

        internal fun parseReply(j: JSONObject): ConversationReply {
            val response = j.getJSONObject("response")
            val type = response.getString("response_type")
            val speech = response.optJSONObject("speech")?.optJSONObject("plain")?.optString("speech").orEmpty()
            if (type !in setOf("action_done", "query_answer", "error")) throw AssistantFailure("Home Assistant returned an unsupported response type.")
            val text = if (speech.isNotBlank()) speech else if (type == "error") "Home Assistant could not understand or complete that request." else "Done."
            return ConversationReply(text, j.optString("conversation_id").takeIf { it.isNotBlank() && it != "null" },
                j.optBoolean("continue_conversation", false) && type != "error", type)
        }

        private suspend fun <T> guarded(block: suspend () -> T): T = try { block()
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) { currentCoroutineContext().ensureActive(); throw AssistantFailure("Home Assistant timed out. The request may have executed; check before trying again.")
        } catch (e: CancellationException) { throw e
        } catch (e: AssistantFailure) { throw e
        } catch (_: Exception) { throw AssistantFailure("Home Assistant returned an invalid response or the connection failed.") }
    }
}

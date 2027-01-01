package app.seb3thehacker.gearslip.car

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.SpeechRecognizer
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.api.IAssistantCallback
import app.seb3thehacker.gearslip.api.IGearslipAssistant
import app.seb3thehacker.gearslip.car.Assistant.Answer
import app.seb3thehacker.gearslip.host.GearslipAppCatalog
import app.seb3thehacker.gearslip.host.GearslipAppInfo
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** The version of the assistant protocol Gearslip speaks (docs/BUILDING_APPS.md, "Gearslip assistants"). */
private const val PROTOCOL = 1

/** Installed apps that answer phrases for Gearslip, and the one the driver turned on. */
object AssistantApps {

    const val ACTION = "app.seb3thehacker.gearslip.ASSISTANT"

    fun installed(context: Context): List<GearslipAppInfo> = GearslipAppCatalog.find(context, ACTION)

    /** The choice to save when the driver turns [info] on; null if it was just uninstalled. */
    fun choice(context: Context, info: GearslipAppInfo): AssistantChoice.App? =
        signer(context, info.component.packageName)
            ?.let { AssistantChoice.App(info.component.flattenToString(), it, info.label) }

    /** The SHA-256 of every certificate [packageName] is signed with; null when it isn't installed. */
    private fun signer(context: Context, packageName: String): String? = runCatching {
        context.packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            .signingInfo?.apkContentsSigners
            ?.map { cert ->
                MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).joinToString("") { "%02x".format(it) }
            }
            ?.sorted()?.joinToString(",")?.ifEmpty { null }
    }.getOrNull()

    /** Whether [choice] can still be used. */
    enum class Status { OK, GONE, OTHER_SIGNER }

    fun status(context: Context, choice: AssistantChoice.App): Status {
        val found = installed(context).any { it.component.flattenToString() == choice.component }
        val signer = ComponentName.unflattenFromString(choice.component)?.let { signer(context, it.packageName) }
        return when {
            !found || signer == null -> Status.GONE
            signer != choice.signer -> Status.OTHER_SIGNER
            else -> Status.OK
        }
    }

    /** Kept between phrases, so a reply reaches the conversation it belongs to. */
    private var live: AppAssistant? = null

    /** The assistant for [choice]. One that is gone or was replaced is turned off. */
    suspend fun assistant(context: Context, choice: AssistantChoice.App): Assistant? {
        val app = context.applicationContext
        return when (withContext(Dispatchers.IO) { status(app, choice) }) {
            Status.OK -> live?.takeIf { it.choice == choice } ?: AppAssistant(app, choice).also { live = it }
            Status.GONE -> {
                CarSettings.setVoiceAssistant(AssistantChoice.None)
                null
            }
            Status.OTHER_SIGNER -> {
                CarSettings.setVoiceAssistant(AssistantChoice.None)
                Replaced(choice.label)
            }
        }
    }

    /** Stands in once for an app whose signing key changed, to say why it no longer answers. */
    private class Replaced(private val label: String) : Assistant {
        override suspend fun ask(heard: String, isReply: Boolean) =
            Answer.Say("$label was replaced by a different copy, so it's off now. You can turn it on again in Gearslip's settings on your phone.")
    }
}

/**
 * Another app's assistant. It gets the text, its language and a conversation id, and nothing else.
 * The phrase and the answer never go in the log. Main thread only.
 */
class AppAssistant(private val context: Context, val choice: AssistantChoice.App) : Assistant {

    private val main = Handler(Looper.getMainLooper())
    private var connection: Connection? = null
    private var conversation: String? = null
    private val closeIdle = Runnable { close() }

    override suspend fun ask(heard: String, isReply: Boolean): Answer {
        val request = JSONObject()
            .put("protocol", PROTOCOL)
            .put("text", heard)
            .put("language", language())
            .put("canRunCommands", true)
        if (isReply) conversation?.let { request.put("conversationId", it) }
        conversation = null

        main.removeCallbacks(closeIdle)
        val link = connection?.takeIf { it.alive } ?: Connection(context, choice.component).also {
            connection?.close()
            connection = it
        }
        var json: String? = null
        try {
            json = withTimeoutOrNull(ANSWER_MS) { link.ask(request.toString()) }
        } finally {
            // One that failed or got stuck is let go at once, and the next phrase starts it afresh.
            if (json == null) close() else main.postDelayed(closeIdle, IDLE_MS)
        }
        val answer = AssistantAnswer.parse(json)
        if (answer == null) GearslipLog.w("assistant: ${choice.component} gave no answer")
        conversation = answer?.conversationId
        return answer?.answer ?: Answer.Say("${choice.label} didn't answer.")
    }

    private fun close() {
        main.removeCallbacks(closeIdle)
        connection?.close()
        connection = null
    }

    /** Gearslip's own speech models and the speech server hear English; the phone's hears its own language. */
    private fun language(): String =
        if (CarSettings.systemSpeech.value && SpeechRecognizer.isRecognitionAvailable(context)) {
            Locale.getDefault().toLanguageTag()
        } else {
            "en"
        }

    private companion object {
        /** From the phrase to the answer, starting the app included. */
        const val ANSWER_MS = 20_000L

        /** How long the app stays bound after an answer, in case the driver goes on talking. */
        const val IDLE_MS = 30_000L
    }
}

/** One binding to an assistant's service. Once it fails it stays failed. */
private class Connection(private val context: Context, private val component: String) {

    private class Asked(val id: String) { val answer = CompletableDeferred<String?>() }

    private val service = CompletableDeferred<IGearslipAssistant?>()

    // negotiate waits for the app, so it can't run on the main thread.
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "gearslip-assistant").apply { isDaemon = true } }
    private var bound = false
    @Volatile private var asked: Asked? = null
    @Volatile var alive = true
        private set

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (!alive) return
            val remote = IGearslipAssistant.Stub.asInterface(binder)
            runCatching { binder.linkToDeath({ fail() }, 0) }.onFailure { return fail() }
            worker.execute {
                val version = runCatching { remote.negotiate(PROTOCOL) }
                    .onFailure { GearslipLog.w("assistant: $component refused Gearslip: ${it.javaClass.simpleName}") }
                    .getOrNull()
                if (version == PROTOCOL) service.complete(remote) else fail()
            }
        }

        override fun onServiceDisconnected(name: ComponentName) = fail()
        override fun onBindingDied(name: ComponentName) = fail()
        override fun onNullBinding(name: ComponentName) = fail()
    }

    init {
        val intent = Intent(AssistantApps.ACTION).setComponent(ComponentName.unflattenFromString(component))
        // Android wants an unbind even when the bind is turned down.
        bound = true
        if (!runCatching { context.bindService(intent, connection, Context.BIND_AUTO_CREATE) }.getOrDefault(false)) fail()
    }

    /** The answer's JSON, or null when the app failed. Cancelling tells the app to stop. */
    suspend fun ask(requestJson: String): String? {
        val remote = service.await() ?: return null
        val mine = Asked(UUID.randomUUID().toString())
        asked = mine
        // It may have died before there was anything to fail.
        if (!alive) return null
        var finished = false
        return try {
            runCatching { remote.ask(mine.id, requestJson, callback) }.onFailure { return null }
            mine.answer.await().also { finished = true }
        } finally {
            asked = null
            if (!finished) runCatching { remote.cancel(mine.id) }
        }
    }

    /** An answer to a request that timed out or was cancelled finds nobody waiting. */
    private val callback = object : IAssistantCallback.Stub() {
        override fun onAnswer(requestId: String?, answerJson: String?) {
            asked?.takeIf { it.id == requestId }?.answer?.complete(answerJson)
        }

        override fun onError(requestId: String?) {
            asked?.takeIf { it.id == requestId }?.answer?.complete(null)
        }
    }

    private fun fail() {
        alive = false
        service.complete(null)
        asked?.answer?.complete(null)
    }

    /** Main thread. Safe to call twice. */
    fun close() {
        fail()
        if (bound) runCatching { context.unbindService(connection) }
        bound = false
        worker.shutdownNow()
    }
}

/** An app's answer, within Gearslip's limits. The SDK has its own, but an app needn't use it. */
internal data class AssistantAnswer(val answer: Answer, val conversationId: String?) {

    companion object {
        const val MAX_SAY = 1_000
        const val MAX_COMMAND = 200
        private const val MAX_ID = 200
        private const val MAX_JSON = 32_000

        /** Null for an answer Gearslip can't use: unreadable, empty, or both words and a command. */
        fun parse(json: String?): AssistantAnswer? {
            if (json == null || json.length > MAX_JSON) return null
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
            // As strings only: optString would turn a JSON null into the word "null".
            val say = (o.opt("say") as? String)?.trim().orEmpty()
            val run = (o.opt("run") as? String)?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            val id = (o.opt("conversationId") as? String)?.takeIf { it.isNotEmpty() && it.length <= MAX_ID }
            return when {
                say.isEmpty() == run.isEmpty() -> null
                run.isNotEmpty() -> if (run.length > MAX_COMMAND) null else AssistantAnswer(Answer.Run(run), null)
                else -> {
                    val expectsReply = o.opt("expectsReply") == true
                    AssistantAnswer(Answer.Say(cut(say), expectsReply), id.takeIf { expectsReply })
                }
            }
        }

        /** At the end of a word, unless the text has none, as Japanese may not. */
        private fun cut(text: String): String {
            if (text.length <= MAX_SAY) return text
            val head = text.take(MAX_SAY)
            val end = head.indexOfLast { it.isWhitespace() }
            return if (end > MAX_SAY / 2) head.take(end).trimEnd() else head
        }
    }
}

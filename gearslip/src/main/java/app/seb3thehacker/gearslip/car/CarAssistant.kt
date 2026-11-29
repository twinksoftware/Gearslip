package app.seb3thehacker.gearslip.car

import app.seb3thehacker.gearslip.assistant.AssistantSettings
import app.seb3thehacker.gearslip.assistant.AssistantSession
import app.seb3thehacker.gearslip.assistant.AssistantMode
import app.seb3thehacker.gearslip.assistant.AssistantVoice
import app.seb3thehacker.gearslip.assistant.ConversationReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.media.AudioAttributes
import android.media.MediaPlayer
import java.io.File
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import app.seb3thehacker.gearslip.call.CallUiState
import app.seb3thehacker.gearslip.call.CarCalls
import app.seb3thehacker.gearslip.speech.SpeechEngine
import app.seb3thehacker.gearslip.speech.VoiceFocus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A voice assistant: Gearslip's own [SpeechEngine] (sherpa-onnx) to listen, the system's
 * [TextToSpeech] to answer. Listening used to go through the system's [SpeechRecognizer] alone,
 * but many phones have no recognizer at all (GrapheneOS ships only text-to-speech), so the
 * system one is now just the fallback for when the bundled engine can't run.
 *
 * Listening and speaking live here; deciding what a command *means* is [AssistantCommands], kept
 * separate because it needs a [CarNavigator] and a frame to act on, neither of which this object
 * has - see [pendingCommand].
 */
object CarAssistant {

    enum class Phase { IDLE, LISTENING, THINKING, SPEAKING, RESPONSE, ERROR }

    data class State(
        val phase: Phase = Phase.IDLE,
        val heard: String = "",
        val reply: String = "",
        val missingPermission: Boolean = false,
        /** False from the press until the microphone is actually open, so the overlay doesn't claim to listen early. */
        val ready: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** A command to act on; [fromApp] when another app sent it rather than the driver saying it. */
    data class Pending(val text: String, val fromApp: Boolean = false, val id: Long = ++pendingId)

    /** Set once a recognition result comes in; [reply] clears it once handled. */
    private val _pendingCommand = MutableStateFlow<Pending?>(null)
    val pendingCommand: StateFlow<Pending?> = _pendingCommand

    /** How many car screens are acting on [pendingCommand]: none means no car to do anything on. */
    @Volatile var carScreens = 0

    /**
     * A command another app sent ([AssistantLink]), run as if the driver had said it, answer and
     * all. False when there's no car screen up to act on it.
     */
    fun runCommand(text: String): Boolean {
        if (carScreens <= 0 || text.isBlank() || VoiceReply.active) return false
        mainHandler.post {
            if (VoiceReply.active) return@post
            cancel()
            _state.value = State(Phase.THINKING, heard = text.trim(), ready = true)
            _pendingCommand.value = Pending(text.trim(), fromApp = true)
        }
        return true
    }

    private var claimedId = -1L
    @Synchronized fun claim(pending: Pending): Boolean {
        if (_pendingCommand.value !== pending || pending.id == claimedId) return false
        claimedId = pending.id
        return true
    }

    private var pendingId = 0L
    private var generation = 0L
    private var followUps = 0
    private var player: MediaPlayer? = null
    private var audioFile: File? = null
    private var playback: Job? = null
    private var playbackTimeout: Runnable? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var speakingFocus = false

    private fun releaseSpeakingFocus() {
        if (speakingFocus) { speakingFocus = false; VoiceFocus.release() }
    }

    private fun stopPlayback() {
        playbackTimeout?.let { mainHandler.removeCallbacks(it) }; playbackTimeout = null
        playback?.cancel(); playback = null
        player?.release(); player = null
        audioFile?.delete(); audioFile = null
        releaseSpeakingFocus()
    }

    private var appContext: Context? = null
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    fun init(context: Context) {
        appContext = context.applicationContext
        if (tts != null) return
        tts = app.seb3thehacker.gearslip.speech.Voices.create(context.applicationContext) { status -> ttsReady = status == TextToSpeech.SUCCESS }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Starts listening, or does nothing if the assistant is already busy with the last request.
     * [SpeechRecognizer] must be driven from a thread with a Looper, but this is also called from
     * the raw wire-protocol worker thread ([GearslipRunner]'s key-event handling for the head
     * unit's own PTT button) which has none - so this always hops to the main thread itself
     * rather than asking every caller to remember to.
     */
    fun start() {
        if (Looper.myLooper() == Looper.getMainLooper()) startOnMainThread() else mainHandler.post { startOnMainThread() }
    }

    private fun startOnMainThread(automatic: Boolean = false) {
        val context = appContext ?: return
        if (VoiceReply.active) return
        if (_state.value.phase == Phase.LISTENING || _state.value.phase == Phase.THINKING) return

        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            _state.value = State(Phase.ERROR, reply = "Needs the microphone permission.", missingPermission = true)
            return
        }
        // Android hands every app but the dialer a silent microphone during a call.
        if (CarCalls.state.value is CallUiState.Active || CarCalls.state.value is CallUiState.Ringing) {
            _state.value = State(Phase.ERROR, reply = "Voice commands work once the call ends.")
            return
        }
        if (!automatic) followUps = 0
        generation++
        val listeningGeneration = generation
        tts?.stop()
        stopPlayback()
        _state.value = State(Phase.LISTENING)
        listenOnce(
            onListening = { if (generation == listeningGeneration) _state.value = _state.value.copy(ready = true) },
            onPartial = { text -> if (generation == listeningGeneration) _state.value = _state.value.copy(heard = text) },
            onHeard = { if (generation == listeningGeneration) _state.value = _state.value.copy(phase = Phase.THINKING) },
            onResult = { text ->
                if (generation != listeningGeneration) return@listenOnce
                _state.value = _state.value.copy(phase = Phase.THINKING, heard = text)
                _pendingCommand.value = Pending(text)
            },
            onError = { message -> if (generation == listeningGeneration) _state.value = State(Phase.ERROR, reply = message) },
        )
    }

    /** Closes the overlay from wherever it's showing: mid-listen, mid-think, or after speaking. */
    fun cancel() {
        if (Looper.myLooper() != Looper.getMainLooper()) { mainHandler.post { cancel() }; return }
        generation++
        followUps = 0
        stopPlayback()
        AssistantSession.reset()
        releaseRecognizer()
        tts?.stop()
        _pendingCommand.value = null
        _state.value = State(Phase.IDLE)
    }

    /**
     * Called once [pendingCommand] has been turned into an answer - from [CarUi], the one place
     * that actually has a [CarNavigator] to have acted on it with.
     */
    fun fail(message: String) {
        _pendingCommand.value = null
        _state.value = _state.value.copy(phase = Phase.ERROR, reply = message)
    }

    fun reply(answer: ConversationReply) {
        _pendingCommand.value = null
        val ticket = ++generation
        val text = answer.text
        val wantsFollowUp = answer.continueConversation
        _state.value = _state.value.copy(phase = Phase.SPEAKING, reply = text)
        val config = AssistantSettings.config.value
        if (config.mode != AssistantMode.BUILT_IN && config.voice == AssistantVoice.TEXT_ONLY) {
            _state.value = _state.value.copy(phase = Phase.RESPONSE)
            return
        }
        fun finished(success: Boolean) {
            if (ticket != generation) return
            releaseSpeakingFocus()
            _state.value = _state.value.copy(phase = if (success || config.mode == AssistantMode.BUILT_IN) Phase.IDLE else Phase.RESPONSE)
            // At most three automatic turns per button press. Never reopen after failed playback.
            if (success && wantsFollowUp && config.followUp && followUps < 3) {
                mainHandler.postDelayed({
                    if (ticket == generation && carScreens > 0 && CarCalls.state.value !is CallUiState.Active &&
                        VoiceReply.state.value.phase == VoiceReply.Phase.IDLE) {
                        followUps++
                        startOnMainThread(automatic = true)
                    }
                }, 700)
            }
        }
        fun localSpeech() {
            val engine = tts
            if (engine == null || !ttsReady || text.isBlank()) {
                finished(false)
                return
            }
            if (!speakingFocus) { appContext?.let(VoiceFocus::acquire); speakingFocus = true }
            val utterance = "gearslip-assistant-$ticket"
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { if (utteranceId == utterance) mainHandler.post { finished(true) } }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { if (utteranceId == utterance) mainHandler.post { finished(false) } }
            })
            if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utterance) == TextToSpeech.ERROR) finished(false)
        }
        val audio = answer.audio
        if (audio == null) { localSpeech(); return }
        playback = scope.launch {
            var file: File? = null
            try {
                withContext(Dispatchers.IO) {
                    file = File.createTempFile("assistant-", ".audio", appContext!!.cacheDir).also { it.writeBytes(audio) }
                }
                ensureActive()
                audioFile = file
                if (ticket != generation) return@launch
                appContext?.let(VoiceFocus::acquire); speakingFocus = true
                val media = MediaPlayer()
                player = media
                // MEDIA is capturable by Gearslip's existing CarAudio route; ASSISTANT is not.
                media.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL).build())
                media.setDataSource(file!!.absolutePath)
                media.setOnPreparedListener { if (ticket == generation) it.start() }
                media.setOnCompletionListener { if (ticket == generation) { stopPlayback(); finished(true) } }
                media.setOnErrorListener { _, _, _ ->
                    if (ticket == generation) { stopPlayback(); localSpeech() }
                    true
                }
                media.prepareAsync()
                playbackTimeout = Runnable {
                    if (ticket == generation && player === media) { stopPlayback(); localSpeech() }
                }.also { mainHandler.postDelayed(it, 120_000) }
            } catch (e: CancellationException) { file?.delete(); throw e
            } catch (_: Exception) { file?.delete(); if (ticket == generation) { stopPlayback(); localSpeech() } }
        }
    }

    /**
     * Speaks [text] for someone other than the assistant (a message read aloud), then runs
     * [onDone] on the main thread - straight away if speech isn't available.
     */
    fun say(text: String, onDone: () -> Unit) {
        val engine = tts
        val context = appContext
        if (engine == null || context == null || !ttsReady || text.isBlank()) {
            mainHandler.post(onDone)
            return
        }
        VoiceFocus.acquire(context)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { VoiceFocus.release(); mainHandler.post(onDone) }
            @Deprecated("Deprecated in Java, no replacement on this API level")
            override fun onError(utteranceId: String?) { VoiceFocus.release(); mainHandler.post(onDone) }
            // Stopped part way: whoever stopped it has already moved on.
            override fun onStop(utteranceId: String?, interrupted: Boolean) { VoiceFocus.release() }
        })
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "gearslip-say")
    }

    fun stopSpeaking() { generation++; tts?.stop(); stopPlayback() }

    /**
     * Listens once, the same way the assistant does, and hands back what was said without acting
     * on it. Callbacks arrive on the main thread; [onError] gets a sentence fit to show.
     */
    fun dictate(
        onPartial: (String) -> Unit,
        onResult: (String) -> Unit,
        onError: (String) -> Unit,
        cue: Boolean = true,
        onSpeaking: () -> Unit = {},
    ) {
        cancel()
        listenOnce(onPartial, onHeard = {}, onResult = onResult, onError = onError, cue = cue, onSpeaking = onSpeaking)
    }

    /**
     * One phrase, through Gearslip's own [SpeechEngine], or the phone's recognizer when the driver
     * chose it in settings. Never the phone's on its own: on most phones that's Google's.
     */
    private fun listenOnce(
        onPartial: (String) -> Unit,
        onListening: () -> Unit = {},
        onHeard: () -> Unit,
        onResult: (String) -> Unit,
        onError: (String) -> Unit,
        cue: Boolean = true,
        onSpeaking: () -> Unit = {},
    ) {
        val context = appContext ?: return onError("Speech isn't ready yet.")
        if (CarSettings.systemSpeech.value && SpeechRecognizer.isRecognitionAvailable(context)) {
            return systemListen(context, onListening, onPartial, onHeard, onResult, onError)
        }
        SpeechEngine.listen(
            context,
            cue = cue,
            onSpeaking = onSpeaking,
            onPartial = onPartial,
            onListening = onListening,
            onHeard = onHeard,
            onResult = onResult,
            onError = onError,
        )
    }

    private fun systemListen(
        context: Context,
        onListening: () -> Unit,
        onPartial: (String) -> Unit,
        onHeard: () -> Unit,
        onResult: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = onListening()
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() = onHeard()
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
                releaseRecognizer()
                onError(errorMessage(error))
            }

            override fun onResults(results: Bundle?) {
                releaseRecognizer()
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isBlank()) onError("Didn't catch that.") else onResult(text)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial)
            }
        })
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            },
        )
    }

    fun stopListening() = releaseRecognizer()

    private fun releaseRecognizer() {
        SpeechEngine.cancel()
        recognizer?.let { runCatching { it.cancel() }; it.destroy() }
        recognizer = null
    }

    private fun errorMessage(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Needs the microphone permission."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The speech recognizer is busy."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "The speech recognizer needs a network it doesn't have."
        else -> "Speech recognition failed."
    }

    fun shutdown() {
        cancel()
        releaseRecognizer()
        tts?.shutdown()
        tts = null
        ttsReady = false
    }
}

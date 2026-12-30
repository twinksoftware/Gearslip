package app.seb3thehacker.gearslip.car

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.car.app.navigation.model.NavigationTemplate
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.call.CallUiState
import app.seb3thehacker.gearslip.call.CarCalls
import app.seb3thehacker.gearslip.host.clockTime
import app.seb3thehacker.gearslip.host.remainingTime
import app.seb3thehacker.gearslip.notify.CarNotification
import app.seb3thehacker.gearslip.notify.CarNotifications
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Messages by voice, the way Android Auto does it: a message is read aloud, "Do you want to
 * reply?", a yes gets "Go ahead", and the reply is read back. Then Gearslip asks whether to send,
 * change or cancel it, and sends nothing without an answer. With [CarSettings.autoSendReplies] on
 * it sends after a few seconds instead, unless the driver says "cancel" or "change it". Reply does
 * the same; only once the message has just been read does it skip straight to "What's your
 * reply?". A quick reply sends a ready-made answer with no voice at all. Listening and speaking
 * go through [CarAssistant], so this hears through the same microphone and recognizer.
 *
 * Every step runs on the main thread. Each run gets a new [run] number, and callbacks from an
 * older run are dropped, so a cancel can never be undone by a late recognizer result.
 */
object VoiceReply {

    enum class Phase {
        IDLE,
        /** Reading the message aloud. */
        READING,
        /** Read; the Reply button stays up for a moment in case the driver wants it. */
        READ,
        /** Asking "Do you want to reply?" and listening for a yes. */
        OFFERING,
        /** Saying "What's your reply?". */
        ASKING,
        LISTENING,
        /**
         * Reading the reply back, then listening for "send", "change it" or "cancel" until
         * [State.until]. When that runs out the reply is dropped, or sent if [State.autoSend].
         */
        CONFIRMING,
        SENT,
        ERROR,
    }

    data class State(
        val phase: Phase = Phase.IDLE,
        val target: CarNotification? = null,
        val heard: String = "",
        val error: String = "",
        /**
         * Uptime at which this step ends on its own (the card goes, or the reply sends), and how
         * long the step was given, for the card's bar. 0 when nothing is timed.
         */
        val until: Long = 0L,
        val span: Long = 0L,
        /** While a countdown is held, how much of its bar was left, so the bar stays put. */
        val held: Float = 0f,
        /** While confirming: the reply sends by itself when the time runs out. */
        val autoSend: Boolean = false,
    )

    /** How long an automatic reply waits, for a "cancel" or "change it". */
    private const val SEND_DELAY_MS = 10_000L
    /** How long "send, change, or cancel?" waits for an answer before giving up unsent. */
    private const val ANSWER_MS = 30_000L
    private const val LINGER_MS = 5_000L
    private const val SENT_MS = 2_000L

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var run = 0

    fun init(context: Context) { appContext = context.applicationContext }

    val active: Boolean get() = _state.value.phase != Phase.IDLE

    /** Reads [n]'s newest messages aloud. */
    fun read(n: CarNotification) {
        val id = begin(State(Phase.READING, n))
        CarAssistant.say(spoken(n)) {
            if (id != run) return@say
            when {
                n.reply == null -> finish()
                // The microphone is silent during a call, so there's no point asking.
                CarCalls.state.value is CallUiState.Active -> idleAfterRead(id)
                else -> offer(id)
            }
        }
    }

    /**
     * "Do you want to reply?" A yes goes on to the reply; anything else ends quietly. The bar runs
     * while it listens, so the card never looks stuck, and holds once the driver starts talking.
     */
    private fun offer(id: Int) {
        _state.value = _state.value.copy(phase = Phase.OFFERING, heard = "", until = 0L, span = 0L, held = 0f)
        CarAssistant.say("Do you want to reply?") {
            if (id != run) return@say
            val until = SystemClock.uptimeMillis() + OFFER_MS
            _state.value = _state.value.copy(until = until, span = OFFER_MS)
            // The recognizer gives up on its own; this only covers one that doesn't.
            main.postAtTime({ if (id == run && _state.value.until != 0L) { CarAssistant.stopListening(); close() } }, until + OFFER_GRACE_MS)
            CarAssistant.dictate(
                onPartial = { text -> if (id == run) _state.value = _state.value.copy(heard = text) },
                onSpeaking = {
                    if (id != run) return@dictate
                    val s = _state.value
                    val left = ((s.until - SystemClock.uptimeMillis()).toFloat() / s.span).coerceIn(0.05f, 1f)
                    _state.value = s.copy(until = 0L, span = 0L, held = left)
                },
                onResult = { text ->
                    if (id != run) return@dictate
                    if (isYes(text)) {
                        _state.value = _state.value.copy(phase = Phase.ASKING, heard = "", until = 0L, span = 0L, held = 0f)
                        CarAssistant.say("Go ahead.") { if (id == run) listen(id) }
                    } else {
                        close()
                    }
                },
                // No answer counts as no: the message has been heard, so the card goes.
                onError = { if (id == run) close() },
            )
        }
    }

    private fun idleAfterRead(id: Int) {
        _state.value = _state.value.copy(phase = Phase.READ, heard = "")
        lingerThenIdle(id)
    }

    private fun isYes(text: String): Boolean {
        val words = replyWords(text)
        if (words.any { it in NO_WORDS }) return false
        return words.any { it in YES_WORDS }
    }

    /**
     * Reads [n] aloud and asks whether to reply, or, when the driver has just heard it, asks for
     * the reply straight away. Then listens, reads the reply back and sends it.
     */
    fun reply(n: CarNotification, readFirst: Boolean = true) {
        if (n.reply == null) {
            val id = begin(State(Phase.ERROR, n, error = "${n.appLabel} doesn't allow replies from the car."))
            lingerThenIdle(id)
            return
        }
        // Android hands every app but the dialer a silent microphone during a call.
        if (CarCalls.state.value is CallUiState.Active) {
            val id = begin(State(Phase.ERROR, n, error = "Voice reply works once the call ends."))
            lingerThenIdle(id)
            return
        }
        if (!readFirst) {
            val id = begin(State(Phase.ASKING, n))
            ask(id)
            return
        }
        // Read it, then "Do you want to reply?", the same as Read.
        read(n)
    }

    private fun ask(id: Int) {
        CarAssistant.say("What's your reply?") {
            if (id == run) listen(id)
        }
    }

    private fun listen(id: Int) {
        _state.value = _state.value.copy(phase = Phase.LISTENING, heard = "")
        CarAssistant.dictate(
            long = true,
            onPartial = { text -> if (id == run) _state.value = _state.value.copy(heard = text) },
            onResult = { text -> if (id == run) confirm(id, text) },
            onError = { message ->
                if (id != run) return@dictate
                _state.value = _state.value.copy(phase = Phase.ERROR, error = message)
                lingerThenIdle(id)
            },
        )
    }

    private fun confirm(id: Int, text: String) {
        val autoSend = CarSettings.autoSendReplies.value
        _state.value = _state.value.copy(phase = Phase.CONFIRMING, heard = text, until = 0L, span = 0L, held = 0f, autoSend = autoSend)
        // The question ends in words that aren't commands, in case the microphone catches its tail.
        val prompt = if (autoSend) "Sending: $text" else "You said: $text. Should I send, change, or cancel this reply?"
        // The time starts once the driver has heard the whole reply, not while it's read out.
        CarAssistant.say(prompt) {
            if (id != run) return@say
            startCountdown(id, if (autoSend) SEND_DELAY_MS else ANSWER_MS)
            // A moment for the read-back to finish playing in the car before the microphone opens.
            main.postDelayed({ if (id == run) listenForCommand(id, cue = !autoSend) }, ECHO_MS)
        }
    }

    /** In [ms], sends the reply, or drops it when the driver was asked and never answered. */
    private fun startCountdown(id: Int, ms: Long) {
        val sendAt = SystemClock.uptimeMillis() + ms
        _state.value = _state.value.copy(until = sendAt, span = ms, held = 0f)
        main.removeCallbacksAndMessages(SEND_TOKEN)
        main.postAtTime({ if (id == run) { if (_state.value.autoSend) send() else drop() } }, SEND_TOKEN, sendAt)
    }

    /**
     * Listens until the time runs out for "cancel", "change it" or "send". The time never
     * pauses: in a noisy car it held for road noise and the radio, and the reply never went.
     * [cue] beeps first, when the driver was asked a question.
     */
    private fun listenForCommand(id: Int, cue: Boolean = false) {
        CarAssistant.dictate(
            onPartial = {},
            cue = cue,
            onResult = { text ->
                if (id != run) return@dictate
                when (ReplyCommand.of(text)) {
                    ReplyCommand.CANCEL -> drop()
                    ReplyCommand.CHANGE -> change()
                    ReplyCommand.SEND -> send()
                    // Talk that wasn't meant for us, a passenger or the radio: keep listening, so a
                    // real answer after it still lands before the time runs out.
                    null -> listenForCommand(id)
                }
            },
            // Silence ends the recognizer before the time is up: listen again until it is.
            onError = {
                if (id != run) return@dictate
                // A short gap, so a recognizer that fails at once can't spin.
                main.postDelayed({ if (id == run) listenForCommand(id) }, RELISTEN_MS)
            },
        )
    }

    /**
     * Ready-made replies for a tap instead of a voice reply. The first gives the arrival time when
     * the map is following a route.
     */
    fun quickReplies(): List<String> = listOfNotNull(etaReply(), "Driving, I'll reply soon.", "On my way.")

    private fun etaReply(): String? {
        val estimate = (CarServices.nav.template.value as? NavigationTemplate)?.destinationTravelEstimate ?: return null
        val at = estimate.arrivalTimeAtDestination.clockTime(appContext)
        val left = remainingTime(estimate.remainingTimeSeconds)
        return when {
            at.isNotEmpty() -> "Driving, I'll be there around $at."
            left.isNotEmpty() -> "Driving, I'll be there in about $left."
            else -> null
        }
    }

    /** Sends [text] to [n] straight away, as if it had been said and confirmed. */
    fun quickReply(n: CarNotification, text: String) {
        if (n.reply == null) return
        begin(State(Phase.CONFIRMING, n, heard = text))
        send()
    }

    /** Closes without sending and says so, so the driver doesn't think it went. */
    private fun drop() {
        CarAssistant.stopListening()
        close()
        CarAssistant.say("Not sent.") {}
    }

    /** Throws the reply away and asks for a new one. */
    fun change() {
        val s = _state.value
        if (s.phase == Phase.CONFIRMING) s.target?.let { reply(it, readFirst = false) }
    }

    /** Sends the reply that was read back, without waiting for an answer or the countdown. */
    fun sendNow() {
        if (_state.value.phase == Phase.CONFIRMING) send()
    }

    private fun send() {
        val s = _state.value
        val n = s.target ?: return finish()
        val context = appContext ?: return finish()
        val id = ++run
        CarAssistant.stopListening()
        CarAssistant.stopSpeaking()
        if (CarNotifications.reply(context, n, s.heard.trim())) {
            GearslipLog.i("voice reply: sent to ${n.appLabel}")
            CarAssistant.say("Message sent.") {}
            CarNotifications.dismissPopup(n.id)
            _state.value = s.copy(phase = Phase.SENT, until = SystemClock.uptimeMillis() + SENT_MS, span = SENT_MS, held = 0f)
            main.postDelayed({ if (id == run) finish() }, SENT_MS)
        } else {
            _state.value = s.copy(phase = Phase.ERROR, error = "${n.appLabel} withdrew the reply. Open the app on the phone to answer.")
            lingerThenIdle(id)
        }
    }

    /** Stops wherever it is. Nothing is sent, and the message card closes. */
    fun cancel() {
        if (!active) return
        CarAssistant.stopListening()
        CarAssistant.stopSpeaking()
        close()
    }

    /**
     * Ends without sending and takes the message card with it. Without this the card's own popup
     * came back with a fresh bar, as if the message had just arrived.
     */
    private fun close() {
        _state.value.target?.let { CarNotifications.dismissPopup(it.id) }
        finish()
    }

    /**
     * The steering wheel's voice key. With a message on screen it answers that message, and
     * once a reply has been read back it sends it. Returns false when there's nothing to answer, so
     * the key can start the assistant instead.
     */
    fun onVoiceKey(): Boolean {
        val s = _state.value
        when (s.phase) {
            // Already heard, so straight to the reply.
            Phase.READ, Phase.READING, Phase.OFFERING, Phase.ERROR -> s.target?.let { reply(it, readFirst = false); return true }
            Phase.CONFIRMING -> { sendNow(); return true }
            Phase.ASKING, Phase.LISTENING, Phase.SENT -> return true
            Phase.IDLE -> Unit
        }
        val popup = CarNotifications.popup.value ?: return false
        if (popup.reply == null) return false
        reply(popup)
        return true
    }

    private fun begin(state: State): Int {
        CarAssistant.stopListening()
        CarAssistant.stopSpeaking()
        main.removeCallbacksAndMessages(null)
        _state.value = state
        return ++run
    }

    private fun lingerThenIdle(id: Int) {
        _state.value = _state.value.copy(until = SystemClock.uptimeMillis() + LINGER_MS, span = LINGER_MS, held = 0f)
        main.postDelayed({ if (id == run) finish() }, LINGER_MS)
    }

    private fun finish() {
        run++
        main.removeCallbacksAndMessages(null)
        _state.value = State()
    }

    /** "Alex says: ..." or, in a group, "Sam in Climbing says: ...", for the newest messages. */
    private fun spoken(n: CarNotification): String {
        val from = n.title.ifBlank { n.appLabel }
        val lines = n.lines.filter { it.sender != null }.takeLast(n.burst.coerceIn(1, MAX_READ))
        if (lines.isEmpty()) return "$from says: ${n.text}"
        return lines.joinToString(". ") { line ->
            val who = if (n.isGroup) "${line.sender} in $from" else from
            "$who says: ${line.text}"
        }
    }

    private const val MAX_READ = 3
    private val YES_WORDS = setOf("yes", "yeah", "yep", "yup", "sure", "ok", "okay", "reply", "please")
    private val NO_WORDS = setOf("no", "nope", "nah", "cancel", "don't", "stop")

    private val SEND_TOKEN = Any()
    private const val ECHO_MS = 300L
    /** How long "Do you want to reply?" waits for an answer: the start beep, then the engine's silence limit. */
    private const val OFFER_MS = 6_500L
    private const val OFFER_GRACE_MS = 1_500L
    private const val RELISTEN_MS = 400L
}

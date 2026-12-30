package app.seb3thehacker.gearslip.audio

import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.Protobuf
import app.seb3thehacker.gearslip.ServiceDiscovery
import app.seb3thehacker.gearslip.Wire
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The phone end of the head unit's media audio sink, the audio twin of the video channel:
 *
 *   -> CHANNEL_OPEN_REQUEST   <- CHANNEL_OPEN_RESPONSE
 *   -> Setup { PCM }          <- Config { status, max_unacked, configuration_indices }
 *   -> AudioFocusRequest      <- AudioFocusResponse           (control channel)
 *   -> Start { session_id, configuration_index }
 *   -> Data { 8-byte timestamp, PCM }...   <- Ack { session_id, ack }
 *   -> Stop
 *
 * Inverted from aasdk's AudioMediaSinkService. Bench-verified only as far as capture goes:
 * nothing on this side of the wire has met a head unit yet.
 */
class AudioLink(
    private val service: ServiceDiscovery.AudioService,
    private val sendOnChannel: (messageId: Int, body: ByteArray) -> Unit,
    private val sendControl: (messageId: Int, body: ByteArray) -> Unit,
    /** Log name: "audio" for the media sink, "guidance" for the directions sink. */
    private val tag: String = "audio",
    private val sessionId: Int = SESSION_ID,
    /**
     * Media asks the car for focus when it starts. Directions ask only around each announcement,
     * through [askForSpeakers], and only when the music isn't already ours.
     */
    private val asksFocus: Boolean = true,
    /**
     * Whether the car shows Gearslip's screen. A head unit answered LOSS within 2 ms to every ask
     * that came before it did, and GAIN to every one after, so the ask waits; see [mayAskForSpeakers].
     */
    private val screenUp: () -> Boolean = { true },
    private val onReady: (AudioLink) -> Unit = { CarAudio.attach(it) },
    private val onClose: (AudioLink) -> Unit = { CarAudio.detach(it) },
    /** The car took the sound back after giving it, as when the driver switches to the radio. */
    private val onTakenBack: () -> Unit = {},
    /** The car wants the speakers for a moment (a call, its own voice), and then [onGivenBack]. */
    private val onPausedForNow: () -> Unit = {},
    private val onGivenBack: () -> Unit = {},
) : CarAudio.Link {

    private var configIndex = 0
    @Volatile private var ready = false
    @Volatile private var started = false
    @Volatile private var focusGranted = false
    @Volatile private var focusRequested = false
    /** The car took the speakers for a moment, and we paused the phone's music until it's done. */
    @Volatile private var pausedForNow = false
    @Volatile private var inFlight = 0
    // The Uconnect asks for 4 on its video channel; assume the same until its Config says otherwise.
    @Volatile private var maxUnacked = 4
    @Volatile private var lastAckAt = 0L
    /**
     * Bytes of PCM per Data message, or 0 to send each capture read as it comes. Raised by
     * [adaptChunkSize] for a car that acks fewer chunks than it plays.
     */
    @Volatile private var chunkBytes = 0
    /** Capture reads gathered until they fill [chunkBytes]. Only the capture thread touches it. */
    private val pending = java.io.ByteArrayOutputStream()
    /** Set by a new stream, so the capture thread drops what an older one left in [pending]. */
    @Volatile private var pendingStale = false
    /** The size of the last chunk sent, for [adaptChunkSize] to know what each one holds. */
    @Volatile private var lastPayloadBytes = 0
    /** Acks that came while the window was full, and the time they took: the car's own pace. */
    private var slowAcks = 0
    private var slowAckMs = 0L
    private var lastAckFull = false
    private var stalls = 0
    /** Acks this stream has had: a car that sends any is slow when they stop, not deaf. */
    private var acksSeen = 0
    /**
     * Chunks a reopened window gave up on. Their acks still come, late, and free no room:
     * counted as fresh room, each reopen could leave a car that plays what it holds a whole
     * window, two seconds on a SOOEMAKA, further behind for the rest of the drive. Acks come in
     * order, so by the next reopen any still owed were lost: a reopen forgets the ones before it.
     * Owed acks that were in fact lost take the acks of the chunks sent after, so a reopen with
     * no room freed since the one before owes nothing, or the stream would stall every time.
     */
    private var unackedAtReset = 0
    /** Whether an ack has freed room since the last reopen: see [unackedAtReset]. */
    private var freedSinceReset = true
    /**
     * The car acks many chunks at once, more than [MAX_HELD_MS] would let be in flight: a head
     * unit that says Jetta and Desktop Head Unit acks 4096 chunks every 90 seconds. Capped, it
     * got 23 chunks after each ack and then 10 seconds of silence. Such a car gets its own window.
     * Kept for the whole connection, since a new stream starts out not knowing.
     */
    @Volatile private var batchAcks = false
    /**
     * The car stopped acking with all [heldWindow] let through in hand: a 2023 Honda plays nothing,
     * at the start or after running dry, until it holds about half a second, and 23 chunks of
     * 21 ms never got there. It gets its whole window from then on, in chunks big enough for the
     * window to hold [MIN_START_MS]; see [liftHold]. Kept for the whole connection, like [batchAcks].
     */
    @Volatile private var holdLifted = false
    /**
     * The car switched to another source (LOSS). Music that starts again after a quiet spell asks
     * for the speakers back, as Android Auto does when play is pressed; see [soundAgain].
     */
    @Volatile private var takenBack = false
    private var chunks = 0
    private var bytes = 0L
    private var dropped = 0
    @Volatile private var configTimer: Thread? = null
    /** Underflows the car reported this drive, and the silence still to slip in ahead of the next chunk. */
    private var underflows = 0
    @Volatile private var padMs = 0
    @Volatile private var pendingPadMs = 0
    /**
     * Chunks count as played once their play time has passed by [PLAYED_SLACK_MS], acked or not,
     * on a car that has shown it [acksLate]. One directions channel acked 10 s late while it
     * played on, which left the sender waiting with a full window, and the car ran dry mid-word.
     * Any other car keeps its window: one that buffers before it plays would be sent more than it
     * can hold. Set for the directions sink, whose prompts are short and must not stall.
     */
    @Volatile var releaseByTime = false
    /** The car acked a chunk [LATE_ACK_MS] or more after its play time. Kept for the whole connection. */
    private var acksLate = false
    /** A chunk was let go by time this connection: logged once. */
    private var releasedByTimeOnce = false
    /** When [releaseByTime] last let a chunk go: progress, like an ack, for the lost-ack timer. */
    private var lastReleaseAt = 0L
    /** When each chunk in flight should have finished playing, oldest first. With [ackLock] held. */
    private val playEnds = ArrayDeque<Long>()
    private var playClock = 0L
    /** Chunks [releaseByTime] let go before their ack came; those acks free nothing more. */
    private var releasedEarly = 0
    private val ackLock = Object()
    /** Only for a sink that takes AAC and nothing else; PCM sinks get the capture as it is. */
    @Volatile private var aac: AacEncoder? = null
    private val aacSink get() = service.codecType == ServiceDiscovery.CODEC_AAC_LC || service.codecType == ServiceDiscovery.CODEC_AAC_LC_ADTS

    private val config get() = service.configs.getOrNull(configIndex) ?: service.configs.firstOrNull()
    override val sampleRate get() = config?.sampleRate ?: 48_000
    override val channels get() = config?.channels ?: 2

    val channelId get() = service.serviceId

    /** Sending audio now, which for media means the car has handed us the speakers. */
    val streaming get() = started

    /** The car has set the sink up, so a stream can start. */
    val isReady get() = ready

    @Volatile private var holdsSpeakers = false
    @Volatile private var focusAnswer: CountDownLatch? = null
    @Volatile private var answerDueBy = 0L

    /** True just after [askForSpeakers] or [handBackSpeakers], when the car's next focus answer is ours. */
    fun expectsFocusAnswer() = System.currentTimeMillis() < answerDueBy

    /**
     * For directions when nothing of ours is playing, so the car's speakers belong to the radio
     * or a Bluetooth phone. Android Auto asks for them before each announcement, letting the
     * other source duck, and hands them back afterwards. Speaking without asking left a 2025
     * Nissan's Bosch head unit rebooting mid-drive (issue #35).
     *
     * Waits briefly for the car's answer and speaks anyway without one, as some cars never answer.
     */
    fun askForSpeakers() {
        if (holdsSpeakers) return
        val answer = CountDownLatch(1)
        focusAnswer = answer
        answerDueBy = System.currentTimeMillis() + FOCUS_WAIT_MS
        holdsSpeakers = true
        sendControl(MSG_FOCUS_REQUEST, Protobuf.varintField(1, FOCUS_GAIN_TRANSIENT_MAY_DUCK.toLong()))
        GearslipLog.i("$tag: -> AudioFocusRequest(GAIN_TRANSIENT_MAY_DUCK)")
        if (!answer.await(FOCUS_WAIT_MS, TimeUnit.MILLISECONDS)) {
            GearslipLog.i("$tag: no focus answer after ${FOCUS_WAIT_MS}ms - speaking anyway")
        }
        focusAnswer = null
    }

    /** Gives back what [askForSpeakers] took, so the other source comes back to full volume. */
    fun handBackSpeakers() {
        if (!holdsSpeakers) return
        holdsSpeakers = false
        answerDueBy = System.currentTimeMillis() + FOCUS_WAIT_MS
        runCatching { sendControl(MSG_FOCUS_REQUEST, Protobuf.varintField(1, FOCUS_RELEASE.toLong())) }
        GearslipLog.i("$tag: -> AudioFocusRequest(RELEASE)")
    }

    /**
     * A spoken turn on the music channel while no music plays (see DirectionsVoice): the stream
     * runs for the turn only, under ducking focus like the directions channel's, so the radio
     * comes back after it rather than giving way to Android Auto for good.
     */
    fun startForTurn() {
        askForSpeakers()
        startStream()
    }

    fun stopForTurn() {
        synchronized(startLock) { stopLocked(release = false) }
        handBackSpeakers()
    }

    fun opened(status: Int) {
        GearslipLog.i("$tag: <- ChannelOpenResponse: status=$status")
        if (status != 0) {
            GearslipLog.w("$tag: the head unit refused the $tag channel (status $status)")
            return
        }
        // Setup { required MediaCodecType type = 1 }: the codec the car advertised for this sink
        // (aasdk's current protos, and LIVI reads it as the codec). Gearslip used to send 0 here,
        // read from an older proto as a config index; 0 is no codec at all, and the 2024 VW
        // answered UNEXPECTED_MESSAGE (id 255), never acked a chunk and played nothing.
        sendOnChannel(MSG_SETUP, Protobuf.varintField(1, service.codecType.toLong()))
        GearslipLog.i("$tag: -> Setup(codec=${service.codecName}) on channel ${service.serviceId}")
        armConfigFallback()
    }

    /**
     * The 2018 Uconnect, a Dacia ULC 4.5 and the 2024 VW answered the old Setup (codec 0) with
     * UNEXPECTED_MESSAGE (id 255, no body) rather than a Config, so the sink never reached READY.
     * [MSG_SETUP_ANSWER] still takes that as the go-ahead, in case a car rejects the real codec too.
     *
     * Service discovery already told us everything a Config would have: the sink's rate, channels
     * and its one configuration. So for a car that answers nothing at all, wait a moment and then
     * assume the advertised configuration. If that guess is wrong the head unit simply will not
     * ack, which the write path already reports.
     */
    private fun armConfigFallback() {
        val timer = Thread({
            try {
                Thread.sleep(CONFIG_WAIT_MS)
            } catch (e: InterruptedException) {
                return@Thread
            }
            useAdvertisedSink("no usable Config after ${CONFIG_WAIT_MS}ms")
        }, "gearslip-audio-config").apply { isDaemon = true }
        configTimer = timer
        timer.start()
    }

    @Synchronized
    private fun useAdvertisedSink(why: String) {
        if (ready) return
        configTimer?.interrupt()
        GearslipLog.i(
            "$tag: $why - using the sink the head unit advertised " +
                "(${sampleRate}Hz x$channels, config_index=0, max_unacked=$maxUnacked)",
        )
        configIndex = 0
        ready = true
        onReady(this)
    }

    fun onMessage(messageId: Int, body: ByteArray) {
        when (messageId) {
            MSG_CHANNEL_OPEN_RESPONSE -> opened(Protobuf.readInt32Field(body, 1) ?: 0)

            MSG_CONFIG -> {
                val fields = Wire.fields(body)
                val status = Wire.varint(fields, 1)?.toInt()
                val window = Wire.varint(fields, 2)?.toInt()
                val indices = fields.filter { it.number == 3 && it.wireType == 0 }.map { it.varint.toInt() }
                GearslipLog.i("$tag: <- Config status=$status max_unacked=$window indices=$indices")
                if (window != null) maxUnacked = maxOf(1, window)
                configIndex = indices.firstOrNull() ?: 0
                if (status == STATUS_READY) {
                    configTimer?.interrupt()
                    ready = true
                    GearslipLog.i("$tag: sink ready - ${sampleRate}Hz x$channels ${config?.bits}bit")
                    onReady(this)
                } else {
                    GearslipLog.w(
                        "$tag: the sink is not ready (status=$status, 1=WAIT 2=READY) - " +
                            "nothing will be sent until it is",
                    )
                }
            }

            MSG_UNDERFLOW -> onUnderflow()

            MSG_ACK -> {
                val acked = Wire.varint(Wire.fields(body), 2)?.toInt() ?: 1
                val now = System.currentTimeMillis()
                synchronized(ackLock) {
                    // A full window means the sender is waiting on this ack. When it was waiting on
                    // the one before too, the gap between them is the car's own pace.
                    val full = inFlight >= window()
                    if (full && lastAckFull) {
                        slowAcks++
                        slowAckMs += now - lastAckAt
                    }
                    lastAckFull = full
                    val count = maxOf(1, acked)
                    if (!batchAcks && count > heldWindow()) {
                        batchAcks = true
                        GearslipLog.i("$tag: the car acks $count chunks at once - keeping its whole window of $maxUnacked")
                    }
                    val late = minOf(unackedAtReset, count)
                    unackedAtReset -= late
                    val early = minOf(releasedEarly, count - late)
                    releasedEarly -= early
                    val freed = count - late - early
                    if (releaseByTime && !acksLate && freed > 0) {
                        acksLate = playEnds.firstOrNull()?.let { now - it >= LATE_ACK_MS } == true
                    }
                    inFlight = maxOf(0, inFlight - freed)
                    repeat(minOf(freed, playEnds.size)) { playEnds.removeFirst() }
                    if (count > late) freedSinceReset = true
                    acksSeen++
                    lastAckAt = now
                    ackLock.notifyAll()
                }
                adaptChunkSize()
            }

            // Whatever else the head unit answers Setup with, we need its bytes to identify it.
            else -> if (messageId == MSG_SETUP_ANSWER && body.isEmpty()) {
                useAdvertisedSink("<- empty Setup answer (id $messageId)")
            } else {
                GearslipLog.i("$tag: <- unhandled message id=$messageId (${body.size} bytes)")
                GearslipLog.hex("   audio msg", body, limit = 64)
            }
        }
    }

    /**
     * The head unit's answer to our AudioFocusRequest. Until it grants focus the sink is wired to
     * whatever else the car is playing - the radio, usually - and anything we send is discarded,
     * so [start] waits here rather than streaming into nothing.
     */
    fun onFocus(state: Int) {
        val name = FOCUS_STATES[state] ?: "unknown($state)"
        GearslipLog.i("$tag: <- AudioFocusResponse state=$name")
        if (!asksFocus || expectsFocusAnswer()) {
            // Directions speak whatever the answer: a lost turn is worse than a loud one.
            answerDueBy = 0L
            focusAnswer?.countDown()
            return
        }
        val had = focusGranted
        focusGranted = state == FOCUS_STATE_GAIN || state == FOCUS_STATE_GAIN_TRANSIENT ||
            state == FOCUS_STATE_GAIN_MEDIA_ONLY
        if (focusGranted) takenBack = false
        when {
            focusGranted -> {
                startStream()
                if (pausedForNow) {
                    pausedForNow = false
                    onGivenBack()
                }
            }
            // A call or the car's own voice. Releasing focus here meant the car never handed it
            // back, so the music stayed paused after the call: keep the claim and wait for GAIN.
            state == FOCUS_STATE_LOSS_TRANSIENT -> {
                synchronized(startLock) { stopLocked(release = false) }
                if (had) {
                    pausedForNow = true
                    onPausedForNow()
                }
            }
            else -> {
                stop()
                if (state == FOCUS_STATE_LOSS) takenBack = true
                // A ducking request leaves the music playing; a loss means another source has the speakers.
                if (state == FOCUS_STATE_LOSS && (had || pausedForNow)) {
                    pausedForNow = false
                    onTakenBack()
                }
            }
        }
    }

    /**
     * The car ran out of sound to play (AudioUnderflowNotification, no body): its buffer emptied
     * before the next chunk arrived, which the driver hears as a gap. Capture runs in real time, so
     * the car's buffer only ever holds what the window lets through. A little silence slipped in
     * ahead of the next chunk puts it that far ahead, so the next slow patch is soaked up rather
     * than heard. Capped, as each step adds a little delay to the music.
     */
    private fun onUnderflow() {
        underflows++
        val step = if (started && padMs < MAX_PAD_MS) PAD_STEP_MS else 0
        padMs += step
        pendingPadMs += step
        if (underflows <= 3 || underflows % 20 == 0) {
            GearslipLog.w("$tag: <- AudioUnderflow ($underflows this drive) - running ${padMs}ms ahead now")
        }
    }

    /**
     * A 2020 Civic acks a chunk about every 83 ms whatever the chunk holds, so 21 ms chunks
     * reached it at a quarter of real time: a second of music, then silence, over and over
     * (issue #43). When the car keeps the sender waiting and its acks come much further apart
     * than the audio in each chunk, gather the capture into chunks that last at least that gap,
     * rounded up to a power of two in frames: 83 ms is about 4096 frames at 48 kHz, which looks
     * like the car's own buffer. A car that keeps up never fills the window, so it never gets here.
     */
    private fun adaptChunkSize() {
        // One ack for a whole batch says nothing of how fast the car plays each chunk.
        if (aac != null || batchAcks) return
        val interval = synchronized(ackLock) {
            if (slowAcks < ADAPT_ACKS) return
            (slowAckMs.toDouble() / slowAcks).also {
                slowAcks = 0
                slowAckMs = 0
            }
        }
        val frame = channels * 2
        val bytesPerMs = sampleRate * frame / 1000.0
        val current = if (chunkBytes > 0) chunkBytes else lastPayloadBytes
        if (current <= 0 || current >= MAX_CHUNK_BYTES) return
        val heldMs = current / bytesPerMs
        if (interval < heldMs * SLOW_ACK_RATIO) return
        val gapFrames = Math.ceil(interval * sampleRate / 1000.0).toInt().coerceAtLeast(1)
        val frames = Integer.highestOneBit(gapFrames).let { if (it < gapFrames) it shl 1 else it }
        val target = minOf(MAX_CHUNK_BYTES / frame * frame, frames * frame)
        if (target <= current) return
        chunkBytes = target
        GearslipLog.i(
            "$tag: the car acks a chunk every ${interval.toInt()}ms, but each holds ${heldMs.toInt()}ms - " +
                "sending $target-byte chunks (${(target / bytesPerMs).toInt()}ms) from now on",
        )
    }

    /**
     * Chunks the car may hold at once: its own window, and for a car that acks, no more than
     * [MAX_HELD_MS] of audio. A car that acks as it plays holds all that is in flight, so a
     * stall that filled the window left a SOOEMAKA's music seconds behind for the rest of the
     * drive. Past this the sender waits, and a long wait overflows the capture buffer behind
     * it: a short skip, once, instead of lag from then on. Call with [ackLock] held.
     */
    private fun window(): Int {
        // AAC chunks are compressed, so their bytes say nothing of how long they play.
        if (acksSeen == 0 || aac != null || batchAcks || holdLifted) return maxUnacked
        return heldWindow()
    }

    /** The chunks that hold [MAX_HELD_MS] of audio, no more than the car's window. */
    private fun heldWindow(): Int {
        if (aac != null) return maxUnacked
        // What is in flight, not what is planned: bigger chunks wait for their turn.
        val chunk = if (lastPayloadBytes > 0) lastPayloadBytes else chunkBytes
        if (chunk <= 0) return maxUnacked
        val chunkMs = chunk * 1000.0 / (sampleRate * channels * 2)
        return (MAX_HELD_MS / chunkMs).toInt().coerceIn(1, maxUnacked)
    }

    /**
     * Whether a car that stopped acking may be waiting for more than it was let have: it has
     * acked before, holds under [MIN_START_MS], and the window was never lifted. A car that acks
     * as it plays never leaves a full window unanswered for [HOLDBACK_MS]. Call with [ackLock] held.
     */
    private fun mayLiftHold(): Boolean {
        if (holdLifted || aac != null || acksSeen == 0 || lastPayloadBytes <= 0) return false
        val heldMs = inFlight.toLong() * lastPayloadBytes * 1000 / (sampleRate * channels * 2)
        return heldMs < MIN_START_MS
    }

    /** Frees the chunks whose play time has passed ([releaseByTime]); true if any. With [ackLock] held. */
    private fun releasePlayed(): Boolean {
        val now = System.currentTimeMillis()
        var freed = 0
        while (inFlight > 0 && playEnds.isNotEmpty() && playEnds.first() + PLAYED_SLACK_MS <= now) {
            playEnds.removeFirst()
            inFlight--
            releasedEarly++
            freed++
        }
        if (freed > 0) {
            lastReleaseAt = now
            if (!releasedByTimeOnce) {
                releasedByTimeOnce = true
                GearslipLog.i("$tag: the car acks late - counting chunks as played once their time has passed")
            }
        }
        return freed > 0
    }

    /** See [holdLifted]. Call with [ackLock] held. */
    private fun liftHold() {
        holdLifted = true
        val frame = channels * 2
        val heldMs = inFlight.toLong() * lastPayloadBytes * 1000 / (sampleRate * frame)
        val wantFrames = Math.ceil(MIN_START_MS.toDouble() / maxUnacked * sampleRate / 1000).toInt().coerceAtLeast(1)
        val frames = Integer.highestOneBit(wantFrames).let { if (it < wantFrames) it shl 1 else it }
        val target = minOf(MAX_CHUNK_BYTES / frame * frame, frames * frame)
        val current = if (chunkBytes > 0) chunkBytes else lastPayloadBytes
        if (target > current) chunkBytes = target
        val chunkMs = maxOf(current, chunkBytes) * 1000 / (sampleRate * frame)
        GearslipLog.w(
            "$tag: no ack for ${HOLDBACK_MS}ms with ${heldMs}ms in the car - it waits for more before it plays: " +
                "sending its whole window of $maxUnacked, ${chunkMs}ms chunks, from now on",
        )
    }

    /**
     * Sound after [quietMs] of none, while the car had switched to another source: the driver
     * pressed play, so ask for the speakers again. Before, nothing asked until the next connection
     * or screen-share consent, and the music played to no one (a 2023 SEAT). The quiet spell
     * keeps the tail of the music the car interrupted from grabbing the speakers straight back.
     */
    fun soundAgain(quietMs: Long) {
        if (!takenBack || started || !ready || quietMs < REASK_QUIET_MS) return
        takenBack = false
        GearslipLog.i("$tag: music again after ${quietMs / 1000}s of quiet, and the car had switched to another source - asking for the speakers back")
        start()
    }

    /**
     * When the last chunk sent should have finished playing, by the pace it was sent at (wall
     * clock ms; 0 before anything was sent this stream). Kept for a [releaseByTime] sink only.
     */
    fun playedBy(): Long = synchronized(ackLock) { playClock }

    /**
     * Waits up to [maxMs] for the car to ack what it was sent, so Stop doesn't cut off what it
     * still holds. Only for a car whose window was lifted: it may hold a second of sound.
     */
    fun awaitPlayed(maxMs: Long) {
        if (!holdLifted) return
        val until = System.currentTimeMillis() + maxMs
        synchronized(ackLock) {
            while (started && inFlight > 0) {
                val left = until - System.currentTimeMillis()
                if (left <= 0) return
                ackLock.wait(left)
            }
        }
    }

    /** Silence for [ms], whole frames of this sink's format. */
    private fun silence(ms: Int): ByteArray = ByteArray(sampleRate * ms / 1000 * channels * 2)

    /** The capture wants to play, but the car isn't showing Gearslip yet; the ask waits for it. */
    @Volatile private var waitingForScreen = false

    /**
     * The car shows Gearslip's screen now ([screenOrNot] false), or has kept its own for so long
     * that the music shouldn't wait any more (true): a music start that was held goes ahead.
     */
    fun mayAskForSpeakers(screenOrNot: Boolean = false) {
        if (!waitingForScreen) return
        if (!screenOrNot && !screenUp()) return
        waitingForScreen = false
        GearslipLog.i("$tag: ${if (screenOrNot) "the car is keeping its own screen" else "the car shows Gearslip"} - asking for the speakers now")
        askAndStart()
    }

    override fun start() {
        if (!ready || started) return
        if (asksFocus && !focusRequested && !screenUp()) {
            // Asked now, the car says LOSS at once and the music never plays: wait for the screen.
            if (!waitingForScreen) GearslipLog.i("$tag: the car isn't showing Gearslip yet - holding the music until it does")
            waitingForScreen = true
            return
        }
        askAndStart()
    }

    private fun askAndStart() {
        if (!ready || started) return
        if (asksFocus && !focusRequested) {
            focusRequested = true
            sendControl(MSG_FOCUS_REQUEST, Protobuf.varintField(1, FOCUS_GAIN.toLong()))
            GearslipLog.i("$tag: -> AudioFocusRequest(GAIN); waiting for the head unit to hand the sink over")
        }
        // Some head units grant the sink silently and never answer. Do not let that be the end of
        // it: start anyway, and let the acks say whether anything is being taken.
        startStream()
    }

    /**
     * Guards starting and stopping. [start] starts the stream at once for head units that never
     * answer the focus request, and the car's answer arrives on another thread and starts it
     * too: without this both got through, so the car got Start twice and two AAC encoders, and a
     * 2014 head unit dropped the connection on the first audio.
     */
    private val startLock = Any()

    private fun startStream() {
        synchronized(startLock) { startStreamLocked() }
    }

    private fun startStreamLocked() {
        if (!ready || started) return
        sendOnChannel(
            MSG_START,
            Protobuf.varintField(1, sessionId.toLong()) + Protobuf.varintField(2, configIndex.toLong()),
        )
        // Raw AAC-LC has no header of its own: the car needs the codec config before the first frame.
        if (service.codecType == ServiceDiscovery.CODEC_AAC_LC) {
            val asc = AacEncoder.audioSpecificConfig(sampleRate, channels)
            sendOnChannel(MSG_CODEC_CONFIG, asc)
            GearslipLog.hex("$tag: -> CodecConfig (AudioSpecificConfig)", asc)
        }
        inFlight = 0
        lastAckAt = System.currentTimeMillis()
        pendingStale = true
        synchronized(ackLock) {
            acksSeen = 0
            unackedAtReset = 0
            playEnds.clear()
            playClock = 0L
            releasedEarly = 0
            lastReleaseAt = 0L
            freedSinceReset = true
            slowAcks = 0
            slowAckMs = 0
            lastAckFull = false
        }
        if (aacSink && aac == null) {
            aac = runCatching { AacEncoder(sampleRate, channels, adts = service.codecType == ServiceDiscovery.CODEC_AAC_LC_ADTS) }
                .onSuccess { GearslipLog.i("$tag: the car takes ${service.codecName} only - encoding to AAC") }
                .onFailure { GearslipLog.e("$tag: couldn't start the AAC encoder", it) }
                .getOrNull()
        }
        started = true
        GearslipLog.i("$tag: -> Start(session=$sessionId, config=$configIndex) - streaming ${sampleRate}Hz x$channels")
    }

    /**
     * True while the stream is stopped through a stretch of silence (music paused). Sending the
     * car silence kept the link, the encoder and the car's decoder busy for nothing; Android Auto
     * stops the stream too. The speakers stay ours, so the music picks up without asking again.
     */
    @Volatile var silenced = false
        private set

    fun pauseForSilence() = synchronized(startLock) {
        if (!started) return@synchronized
        stopLocked(release = false)
        silenced = true
        GearslipLog.i("$tag: only silence for a while - stream stopped, speakers kept")
    }

    fun resumeAfterSilence() {
        if (!silenced) return
        silenced = false
        GearslipLog.i("$tag: sound again - streaming")
        startStream()
    }

    override fun stop() {
        // A held start is dropped too: the capture stopped before the screen came.
        waitingForScreen = false
        silenced = false
        synchronized(startLock) {
            if (started) {
                stopLocked()
            } else if (focusRequested) {
                // Stopped for silence, the stream had ended but the claim on the speakers had not.
                // Left standing, a car that then took them back was never asked again: the next
                // start skipped the ask, and only switching the car's source back brought sound.
                focusRequested = false
                focusGranted = false
                runCatching { sendControl(MSG_FOCUS_REQUEST, Protobuf.varintField(1, FOCUS_RELEASE.toLong())) }
                GearslipLog.i("$tag: -> AudioFocusRequest(RELEASE)")
            }
        }
    }

    /** [release] false keeps our claim on the speakers, so the car hands them back on its own. */
    private fun stopLocked(release: Boolean = true) {
        if (!started) return
        started = false
        synchronized(ackLock) { ackLock.notifyAll() }
        runCatching {
            sendOnChannel(MSG_STOP, Protobuf.varintField(1, sessionId.toLong()))
            if (release && focusRequested) sendControl(MSG_FOCUS_REQUEST, Protobuf.varintField(1, FOCUS_RELEASE.toLong()))
        }
        // A pause for silence keeps the speakers, so the grant stands; a loss has already cleared it.
        if (release) {
            focusRequested = false
            focusGranted = false
        }
        aac?.release()
        aac = null
        GearslipLog.i("$tag: -> Stop${if (release) ", AudioFocusRequest(RELEASE)" else ""} after $chunks chunks / $bytes bytes")
        chunks = 0
        bytes = 0
        // A new stream starts with the car's buffer empty again: earn the lead back if it's needed.
        padMs = 0
        pendingPadMs = 0
    }

    override fun write(pcm: ByteArray, size: Int) {
        if (!started) return
        val pad = pendingPadMs
        if (pad > 0) {
            pendingPadMs = 0
            val quiet = silence(pad)
            writeNow(quiet, quiet.size)
        }
        writeNow(pcm, size)
    }

    private fun writeNow(pcm: ByteArray, size: Int) {
        val encoder = aac
        if (encoder == null) {
            if (pendingStale) {
                pendingStale = false
                pending.reset()
            }
            val want = chunkBytes
            if (want <= 0 && pending.size() == 0) {
                send(pcm.copyOf(size))
                return
            }
            pending.write(pcm, 0, size)
            if (pending.size() >= want) {
                send(pending.toByteArray())
                pending.reset()
            }
            return
        }
        if (releaseByTime) synchronized(ackLock) {
            // AAC frames say nothing of how long they play: count the sound going in.
            playClock = maxOf(playClock, System.currentTimeMillis()) + size * 1000L / (sampleRate * channels * 2)
        }
        val frames = try {
            encoder.encode(pcm, size)
        } catch (e: Exception) {
            // A codec that dies mid-drive leaves the car silent, as it was before AAC; log it once.
            GearslipLog.e("$tag: AAC encoding failed - no more audio this drive", e)
            aac = null
            started = false
            return
        }
        frames.forEach(::send)
    }

    /** One Data message, once the car has room for it. */
    private fun send(payload: ByteArray) {
        // Wait for the car to catch up rather than throw the chunk away: a dropped chunk is a gap
        // the driver hears, while a short wait is soaked up by the capture buffer behind us.
        synchronized(ackLock) {
            while (started && inFlight >= window()) {
                val byTime = releaseByTime && acksLate
                if (byTime && releasePlayed()) continue
                val waited = System.currentTimeMillis() - maxOf(lastAckAt, lastReleaseAt)
                // A car that acks gets longer before its acks count as lost; see unackedAtReset.
                // One that may be waiting for more than it was let have gets less; see holdLifted.
                val lift = mayLiftHold()
                val stallMs = when {
                    acksSeen == 0 -> STALL_MS
                    lift -> HOLDBACK_MS
                    else -> LOST_ACK_MS
                }
                if (waited > stallMs) {
                    // A lost ack must not silence the stream for good; after a stall assume the window cleared.
                    // A car that never acks (the 2024 VW, the Bolt) hits this every chunk: say so
                    // once, then now and then, so the rest of the log stays readable.
                    if (lift) {
                        liftHold()
                    } else if (stalls++ % 500 == 0) {
                        GearslipLog.w("$tag: no ack for ${stallMs}ms with $inFlight in flight - reopening the window ($stalls times)")
                    }
                    unackedAtReset = if (freedSinceReset) inFlight else 0
                    freedSinceReset = false
                    inFlight = 0
                    playEnds.clear()
                    break
                }
                val untilPlayed = if (byTime) playEnds.firstOrNull()?.let { it + PLAYED_SLACK_MS - System.currentTimeMillis() } else null
                ackLock.wait(maxOf(1L, minOf(stallMs - waited + 1, untilPlayed ?: Long.MAX_VALUE)))
            }
        }
        if (!started) {
            dropped++
            return
        }
        val timestamp = ByteArray(8)
        val micros = System.nanoTime() / 1_000
        for (i in 0 until 8) timestamp[i] = ((micros shr ((7 - i) * 8)) and 0xFF).toByte()
        try {
            sendOnChannel(MSG_DATA, timestamp + payload)
        } catch (e: java.io.IOException) {
            GearslipLog.e("$tag: the link died mid-stream", e)
            started = false
            return
        }
        synchronized(ackLock) {
            inFlight++
            if (releaseByTime && aac == null) {
                val now = System.currentTimeMillis()
                playClock = maxOf(playClock, now) + payload.size * 1000L / (sampleRate * channels * 2)
                playEnds.addLast(playClock)
            }
        }
        lastPayloadBytes = payload.size
        chunks++
        bytes += payload.size
        // The first chunk proves the whole path; after that, an occasional line is enough to show
        // the car is still taking audio and to catch a window that has quietly closed.
        if (chunks == 1 || chunks % CHUNK_LOG_EVERY == 0) {
            GearslipLog.i(
                "$tag: -> $chunks chunks / $bytes bytes, inFlight=$inFlight/$maxUnacked, " +
                    "dropped=$dropped, focus=${if (focusGranted) "granted" else "not granted"}",
            )
        }
    }

    fun close() {
        configTimer?.interrupt()
        configTimer = null
        stop()
        handBackSpeakers()
        ready = false
        onClose(this)
    }

    companion object {
        const val MSG_FOCUS_REQUEST = 18
        const val MSG_FOCUS_RESPONSE = 19
        private const val MSG_CHANNEL_OPEN_RESPONSE = 8
        private const val MSG_DATA = 0
        private const val MSG_CODEC_CONFIG = 1
        private const val MSG_SETUP = 32768
        private const val MSG_START = 32769
        private const val MSG_STOP = 32770
        private const val MSG_CONFIG = 32771
        private const val MSG_ACK = 32772
        private const val MSG_SETUP_ANSWER = 255
        private const val MSG_UNDERFLOW = 32779 // 0x800B, car to phone, no body
        private const val PAD_STEP_MS = 60
        private const val MAX_PAD_MS = 240
        private const val STATUS_READY = 2
        private const val FOCUS_GAIN = 1
        private const val FOCUS_GAIN_TRANSIENT_MAY_DUCK = 3
        private const val FOCUS_RELEASE = 4
        private const val FOCUS_WAIT_MS = 500L
        private const val FOCUS_STATE_GAIN = 1
        private const val FOCUS_STATE_GAIN_TRANSIENT = 2
        private const val FOCUS_STATE_GAIN_MEDIA_ONLY = 6
        private const val FOCUS_STATE_LOSS = 3
        private const val FOCUS_STATE_LOSS_TRANSIENT = 5
        private const val SESSION_ID = 2
        private const val STALL_MS = 2_000L
        private const val LOST_ACK_MS = 10_000L
        /**
         * How long past its play time a chunk counts as played without its ack ([releaseByTime]).
         * Well under [MAX_HELD_MS]: a slot is held for its chunk's length plus this, so a slack
         * near the held window's length lets the car play faster than it is fed.
         */
        private const val PLAYED_SLACK_MS = 200L
        /** An ack this long past its chunk's play time is late, not a car's buffer: see [acksLate]. */
        private const val LATE_ACK_MS = 1_000L
        /** A full window this long unanswered, holding under [MIN_START_MS]: see [holdLifted]. */
        private const val HOLDBACK_MS = 1_000L
        /** Sound a lifted window holds: twice what the Honda waits for before it plays. */
        private const val MIN_START_MS = 1_000L
        /** Quiet before music may ask for speakers the car took back: longer than the re-pause check. */
        private const val REASK_QUIET_MS = 3_000L
        private const val MAX_HELD_MS = 500
        /** Acks measured with the window full before the chunk size is judged. */
        private const val ADAPT_ACKS = 20
        /** Acks this much further apart than a chunk lasts mean the car is the one holding back. */
        private const val SLOW_ACK_RATIO = 1.5
        /** About 170 ms at 48 kHz stereo: the most delay a bigger chunk may add. */
        private const val MAX_CHUNK_BYTES = 32_768
        private const val CHUNK_LOG_EVERY = 200 // about every four seconds
        private const val CONFIG_WAIT_MS = 1_000L

        // AudioFocusStateNotification.AudioFocusState in aasdk.
        private val FOCUS_STATES = mapOf(
            1 to "GAIN", 2 to "GAIN_TRANSIENT", 3 to "LOSS", 4 to "LOSS_TRANSIENT_CAN_DUCK",
            5 to "LOSS_TRANSIENT", 6 to "GAIN_MEDIA_ONLY", 7 to "GAIN_TRANSIENT_GUIDANCE_ONLY",
        )
    }
}

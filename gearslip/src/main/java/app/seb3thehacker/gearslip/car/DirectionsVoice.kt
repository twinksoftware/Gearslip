package app.seb3thehacker.gearslip.car

import app.seb3thehacker.gearslip.R
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.car.app.model.CarText
import androidx.car.app.model.Distance
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.Step
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.audio.AudioLink
import app.seb3thehacker.gearslip.audio.CarAudio
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Spoken turn-by-turn on the car's directions channel (the GUIDANCE audio sink).
 *
 * A map app on the phone speaks its own prompts as navigation audio, which Android can't hand to
 * Gearslip without root, and which the phone mutes while USB audio runs. So Gearslip reads the
 * same turn the instrument cluster gets ([NavTurn]) and says it itself: once when the turn comes
 * up, again a kilometre or so out on a long stretch, and once more just before it. The words are
 * rendered with the phone's text-to-speech to a file, never played on the phone, and streamed to
 * the car, which ducks the music under them the way it does for real Android Auto. When the music
 * isn't Gearslip's, each announcement first asks the car for its speakers, as Android Auto does.
 *
 * A map app that hands over its own voice ([MapVoiceService]) is heard instead, and so is one
 * whose voice Shizuku records ([app.seb3thehacker.gearslip.audio.ShellAudio.startGuidance]).
 *
 * Nothing spoken is logged: road names are where the driver is going.
 */
object DirectionsVoice {

    private enum class Stage { FAR, PREPARED, DONE }

    private var appContext: Context? = null
    private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    /** When the engine was last started; one not ready by [RESTART_MS] later gets another try. */
    @Volatile private var ttsStartedAt = 0L
    private val pending = ConcurrentHashMap<String, CountDownLatch>()
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var link: AudioLink? = null
    @Volatile private var running = false
    @Volatile private var musicIsOurs: () -> Boolean = { false }
    /** The car's music sink once it's set up, for [CarSettings.directionsOverMusic]. */
    @Volatile private var musicSink: () -> AudioLink? = { null }
    private val speaker = Executors.newSingleThreadScheduledExecutor { Thread(it, "gearslip-directions").apply { isDaemon = true } }
    /** Counts announcements, so a hand-back scheduled after one is dropped if another has begun. */
    @Volatile private var spoken = 0
    @Volatile private var latest = 0

    private var turnKey: String? = null
    private var stage = Stage.DONE

    fun init(context: Context) {
        if (tts != null) return
        appContext = context.applicationContext
        start()
    }

    private fun start() {
        val context = appContext ?: return
        ttsReady = false
        ttsStartedAt = SystemClock.elapsedRealtime()
        tts = app.seb3thehacker.gearslip.speech.Voices.create(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (!ttsReady) GearslipLog.w("guidance: text-to-speech didn't start (status $status)")
            // The turns are worded in Gearslip's language; the engine's default voice may be
            // another one, and read German words with an English voice (issue #70).
            else speakIn(appContext?.resources?.configuration?.locales?.get(0))
        }.apply {
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { pending.remove(utteranceId)?.countDown() }
                @Deprecated("Deprecated in Java, no replacement on this API level")
                override fun onError(utteranceId: String?) { pending.remove(utteranceId)?.countDown() }
            })
        }
    }

    /** Keeps the engine's own voice when it has none for [locale]. */
    private fun speakIn(locale: java.util.Locale?) {
        val engine = tts ?: return
        locale ?: return
        val result = engine.setLanguage(locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            GearslipLog.w("guidance: the speech engine has no ${locale.displayLanguage} voice - using its default")
        }
    }

    /** The car opened its directions sink: start following the map app's turns. */
    fun attach(link: AudioLink, musicIsOurs: () -> Boolean, musicSink: () -> AudioLink? = { null }) {
        this.link = link
        // Prompts are short: a car found to ack late must not leave one stalled mid-word.
        link.releaseByTime = true
        mapAppClaimed = false
        claimedBy = null
        heardThroughShizuku = false
        this.musicIsOurs = musicIsOurs
        this.musicSink = musicSink
        appVoiceHeard = false
        GearslipLog.i("guidance: the car offered a directions sink at ${link.sampleRate}Hz x${link.channels}")
        // Music already coming through Shizuku: the map app's own voice can come with it now.
        if (app.seb3thehacker.gearslip.audio.ShellAudio.running) {
            appContext?.let { app.seb3thehacker.gearslip.audio.ShellAudio.startGuidance(it) }
        }
        if (running) return
        running = true
        turnKey = null
        Thread({
            while (running) {
                runCatching { forgetClaimIfMapChanged() }
                runCatching { tick() }.onFailure { GearslipLog.w("guidance: ${it.message}") }
                runCatching { closeQuietVoice() }
                Thread.sleep(TICK_MS)
            }
        }, "gearslip-directions-watch").apply { isDaemon = true }.start()
    }

    fun detach(link: AudioLink) {
        if (this.link !== link) return
        this.link = null
        running = false
        voiceOn = false
        handedOver = false
        mapAppClaimed = false
        claimedBy = null
    }

    /** The directions sink's rate and channels, for recording the map app's voice to fit it. */
    fun sinkFormat(): Pair<Int, Int>? = link?.let { it.sampleRate to it.channels }

    /**
     * The map app has spoken its own directions this connection (through Shizuku, see
     * [app.seb3thehacker.gearslip.audio.ShellAudio.startGuidance], or handed over by the map app
     * itself, see [MapVoiceService]), so Gearslip's spoken turns stay quiet: the two would say
     * every turn twice.
     */
    @Volatile private var appVoiceHeard = false
    /** The map app's voice is on its way to the car now, in a stream of its own. */
    private var voiceOn = false
    private var lastVoiceAt = 0L

    /**
     * A piece of the map app's own voice, as the phone played it. Sound opens the directions
     * stream, asking the car for its speakers when the music isn't Gearslip's, as a spoken turn
     * does; a moment of silence closes it again, so the car's music comes back to full volume.
     * Called on the thread reading the voice, in the sink's own format.
     */
    fun appVoice(buffer: ByteArray, n: Int): Unit = synchronized(voiceLock) {
        val sink = link ?: return
        if (!CarSettings.speakDirections.value) return
        // The Nissan that drops the link over a directions stream (see speakOverMusic) keeps
        // Gearslip's own turns, which can ride in the music.
        if (CarSettings.directionsOverMusic.value) return
        // A map app that hands its voice over sends it through mapVoice; the capture would only
        // interleave its own copy, or silence, with it. A prompt still playing after the driver
        // opened another map app is left to finish.
        if (mapAppClaimed || handedOver) return
        var peak = 0
        var i = 0
        while (i + 1 < n) {
            val sample = ((buffer[i].toInt() and 0xFF) or (buffer[i + 1].toInt() shl 8)).toShort().toInt()
            peak = maxOf(peak, kotlin.math.abs(sample))
            i += 2
        }
        val now = SystemClock.elapsedRealtime()
        if (peak > VOICE_FLOOR) lastVoiceAt = now
        if (!voiceOn) {
            if (peak <= VOICE_FLOOR) return
            voiceOn = true
            ++spoken // a hand-back still scheduled from the last stream leaves the speakers to this one
            heardThroughShizuku = true
            if (!appVoiceHeard) {
                appVoiceHeard = true
                GearslipLog.i("guidance: the map app speaks its own directions - Gearslip's spoken turns stay quiet this drive")
            }
            latest++ // a spoken turn still waiting would only repeat it
            GearslipLog.i("guidance: passing on the map app's voice")
            if (!musicIsOurs()) sink.askForSpeakers()
            sink.start()
        }
        sink.write(buffer.copyOf(n), n)
        if (now - lastVoiceAt > VOICE_TAIL_MS) endVoice(sink)
    }

    /** The recording of the map app's voice ended: close a stream it left open, but not a handed-over prompt's. */
    fun appVoiceEnded(): Unit = synchronized(voiceLock) {
        if (!voiceOn || handedOver) return
        link?.let(::endVoice) ?: run { voiceOn = false }
    }

    /**
     * The map app will hand over its own voice ([MapVoiceService]): the directions channel's
     * rate and channels, or null when its voice can't reach the car now. From here Gearslip's
     * own spoken turns stay quiet while [app] is the map app shown ([forgetClaimIfMapChanged]).
     */
    fun mapAppSpeaks(app: String): Pair<Int, Int>? = synchronized(claimLock) {
        // Not voiceLock: a prompt being written to a car that acks slowly holds that for seconds,
        // and this answers the map app's binder call.
        val sink = link ?: return null
        if (!CarSettings.speakDirections.value) return null
        if (CarSettings.directionsOverMusic.value) return null
        if (!appVoiceHeard) {
            appVoiceHeard = true
            latest++ // a spoken turn still waiting would only repeat it
            GearslipLog.i("guidance: the map app hands over its own voice - Gearslip's spoken turns stay quiet while it is shown")
        }
        claimedBy = app
        mapAppClaimed = true
        sink.sampleRate to sink.channels
    }

    private val claimLock = Object()
    /** The map app claimed its voice ([mapAppSpeaks]) and is still the one shown. */
    @Volatile private var mapAppClaimed = false
    /** The map app that claimed its voice ([mapAppSpeaks]). */
    @Volatile private var claimedBy: String? = null
    /** Shizuku heard a map app speak this connection ([appVoice]). */
    @Volatile private var heardThroughShizuku = false

    /**
     * From the watch loop: the driver opened another map app than the one that claimed its
     * voice. Gearslip's own spoken turns come back for it, unless Shizuku heard a map app speak.
     */
    private fun forgetClaimIfMapChanged() {
        val claimer = claimedBy ?: return
        val shown = CarServices.navOrNull()?.appPackage
        if (shown == claimer) return
        synchronized(claimLock) {
            if (claimedBy != claimer) return
            claimedBy = null
            mapAppClaimed = false
            appVoiceHeard = heardThroughShizuku
        }
        GearslipLog.i("guidance: another map app is shown - Gearslip's spoken turns are back unless it speaks")
    }

    /** A prompt the map app handed over is open: it ends when the map app says so, not on silence. */
    @Volatile private var handedOver = false

    /**
     * A piece of a prompt the map app handed over ([MapVoiceService]), in the sink's format. The
     * first piece opens the directions stream, as the map app's voice does in [appVoice]. A car
     * that is slow to ack holds up [AudioLink.write]; that wait is not silence, so the stream stays
     * open until [mapVoiceFinished].
     */
    fun mapVoice(buffer: ByteArray, n: Int): Unit = synchronized(voiceLock) {
        val sink = link ?: return
        if (!voiceOn) {
            voiceOn = true
            ++spoken // a hand-back still scheduled from the last prompt leaves the speakers to this one
            latest++ // a spoken turn still waiting would only repeat it
            GearslipLog.i("guidance: passing on the map app's voice")
            if (!musicIsOurs()) sink.askForSpeakers()
            sink.start()
        } else {
            keepStreaming(sink)
        }
        handedOver = true
        sink.write(buffer.copyOf(n), n)
        lastVoiceAt = SystemClock.elapsedRealtime()
    }

    /**
     * A prompt the map app handed over has ended: the car plays what it holds, then the stream
     * closes, unless [stillLast] says another prompt began meanwhile. Without a handed-over
     * prompt open, a stream that is running belongs to the voice Shizuku records.
     */
    fun mapVoiceFinished(stillLast: () -> Boolean) {
        if (!handedOver) return
        val sink = link
        if (sink != null) {
            // The car plays behind the pipe by the lead-in and the prefill: Stop now would cut
            // the end of the prompt, so wait out what it was sent, and a little more.
            val left = sink.playedBy() + END_PAD_MS - System.currentTimeMillis()
            if (left > 0) Thread.sleep(minOf(left, MAX_END_WAIT_MS))
            sink.awaitPlayed(DRAIN_MS)
        }
        synchronized(voiceLock) {
            if (!handedOver || !stillLast()) return
            handedOver = false
            if (voiceOn) link?.let(::endVoice) ?: run { voiceOn = false }
        }
    }

    /** From the watch loop: a recording that stops sending in silence still closes the stream. */
    private fun closeQuietVoice(): Unit = synchronized(voiceLock) {
        if (voiceOn && !handedOver && SystemClock.elapsedRealtime() - lastVoiceAt > VOICE_TAIL_MS + TICK_MS) {
            link?.let(::endVoice) ?: run { voiceOn = false }
        }
    }

    private val voiceLock = Object()

    /**
     * The map app's stream is open but the sink stopped under it (a write that failed, or a turn
     * of Gearslip's own that ended as the map app began): start it again, or everything written
     * from here is dropped. With [voiceLock] held.
     */
    private fun keepStreaming(sink: AudioLink) {
        if (!voiceOn || sink.streaming) return
        // A sink that won't start (not ready yet) is tried again once a second, not every piece.
        val now = SystemClock.elapsedRealtime()
        if (now - restartTriedAt < RESTART_TRY_MS) return
        restartTriedAt = now
        GearslipLog.w("guidance: the directions stream stopped under the map app's voice - starting it again")
        sink.start()
    }

    private var restartTriedAt = 0L

    private fun endVoice(sink: AudioLink) {
        voiceOn = false
        sink.stop()
        val turn = ++spoken
        speaker.schedule({ if (turn == spoken) sink.handBackSpeakers() }, HOLD_MS, TimeUnit.MILLISECONDS)
        GearslipLog.i("guidance: the map app finished speaking")
    }

    /** Why the last turn wasn't spoken, so the log says it once rather than every tick. */
    private var silentBecause: String? = null

    private fun quiet(reason: String) {
        if (silentBecause == reason) return
        silentBecause = reason
        GearslipLog.i("guidance: not speaking - $reason")
    }

    private fun tick() {
        val turn = NavTurn.current()
        if (turn == null) {
            turnKey = null
            return
        }
        logLanes(turn.step)
        // The side chime has its own switch, and plays whoever speaks the turn, or nobody.
        // Only for a route that's running, as the edge glow: a leftover routing card doesn't chime.
        val routed = if (CarSettings.turnChime.value && CarSettings.experimentalFeaturesEnabled.value) NavTurn.current(routeOnly = true) else null
        if (routed != null && !routed.rerouting) {
            val side = turnSide(routed.step.maneuver?.type)
            val m = routed.distance?.let(NavTurn::toMeters)
            val near = (routed.seconds != null && routed.seconds <= NEAR_SECONDS) || (m != null && m <= NEAR_METERS)
            val key = "${routed.step.road.text()}|${routed.step.maneuver?.type}"
            if (side != 0 && near && key != chimedKey) {
                chimedKey = key
                turnChime(side)
            }
        }
        if (!CarSettings.speakDirections.value) return quiet("Spoken directions is off in the car's Settings")
        if (appVoiceHeard) return quiet("the map app speaks its own directions")
        if (turn.rerouting) return quiet("the map app is rerouting")
        val step = turn.step
        val instruction = instruction(step) ?: return quiet("the map app gave this turn no words")
        silentBecause = null
        val meters = turn.distance?.let(NavTurn::toMeters)
        val close = (turn.seconds != null && turn.seconds <= NEAR_SECONDS) || (meters != null && meters <= NEAR_METERS)

        val key = "${step.road.text()}|${step.maneuver?.type}|${step.maneuver?.roundaboutExitNumber}|${step.cue.text()}"
        if (key != turnKey) {
            turnKey = key
            // Distances only, never road names: a log of a turn spoken with no distance (issue
            // #185) shows whether the map app sent none, zero, or a real number.
            GearslipLog.i("guidance: new turn type=${step.maneuver?.type} distance=${turn.distance?.let { "${it.displayDistance} unit ${it.displayUnit}" } ?: "none"} seconds=${turn.seconds ?: "none"} close=$close")
            if (step.maneuver?.type == Maneuver.TYPE_DEPART) {
                stage = Stage.DONE
                return
            }
            if (close || turn.distance == null) {
                say(instruction)
                stage = Stage.DONE
            } else {
                say(ahead(turn.distance, instruction))
                stage = if (meters != null && meters > PREPARE_FROM_METERS) Stage.FAR else Stage.PREPARED
            }
            return
        }
        when {
            stage != Stage.DONE && close -> {
                say(instruction)
                stage = Stage.DONE
            }
            stage == Stage.FAR && meters != null && meters <= PREPARE_AT_METERS -> {
                say(ahead(turn.distance, instruction))
                stage = Stage.PREPARED
            }
        }
    }

    /** What to do, in words: built from the manoeuvre when the app names one, else the app's own text. */
    private fun instruction(step: Step): String? {
        val res = appContext?.resources ?: return null
        val road = step.road.text()
        // Each manoeuvre is a whole sentence, with and without the road, so a translation can
        // put the road wherever its language wants it.
        fun say(plain: Int, withRoad: Int) =
            if (road.isBlank() || withRoad == 0) res.getString(plain) else res.getString(withRoad, road)
        val maneuver = step.maneuver
        val built = when (maneuver?.type) {
            Maneuver.TYPE_TURN_SLIGHT_LEFT -> say(R.string.dir_slight_left, R.string.dir_slight_left_onto)
            Maneuver.TYPE_TURN_SLIGHT_RIGHT -> say(R.string.dir_slight_right, R.string.dir_slight_right_onto)
            Maneuver.TYPE_TURN_NORMAL_LEFT -> say(R.string.dir_left, R.string.dir_left_onto)
            Maneuver.TYPE_TURN_NORMAL_RIGHT -> say(R.string.dir_right, R.string.dir_right_onto)
            Maneuver.TYPE_TURN_SHARP_LEFT -> say(R.string.dir_sharp_left, R.string.dir_sharp_left_onto)
            Maneuver.TYPE_TURN_SHARP_RIGHT -> say(R.string.dir_sharp_right, R.string.dir_sharp_right_onto)
            Maneuver.TYPE_U_TURN_LEFT, Maneuver.TYPE_U_TURN_RIGHT -> say(R.string.dir_u_turn, 0)
            Maneuver.TYPE_KEEP_LEFT -> say(R.string.dir_keep_left, R.string.dir_keep_left_toward)
            Maneuver.TYPE_KEEP_RIGHT -> say(R.string.dir_keep_right, R.string.dir_keep_right_toward)
            Maneuver.TYPE_FORK_LEFT -> say(R.string.dir_fork_left, R.string.dir_fork_left_toward)
            Maneuver.TYPE_FORK_RIGHT -> say(R.string.dir_fork_right, R.string.dir_fork_right_toward)
            Maneuver.TYPE_ON_RAMP_SLIGHT_LEFT, Maneuver.TYPE_ON_RAMP_NORMAL_LEFT, Maneuver.TYPE_ON_RAMP_SHARP_LEFT,
            Maneuver.TYPE_ON_RAMP_U_TURN_LEFT -> say(R.string.dir_ramp_left, R.string.dir_ramp_left_onto)
            Maneuver.TYPE_ON_RAMP_SLIGHT_RIGHT, Maneuver.TYPE_ON_RAMP_NORMAL_RIGHT, Maneuver.TYPE_ON_RAMP_SHARP_RIGHT,
            Maneuver.TYPE_ON_RAMP_U_TURN_RIGHT -> say(R.string.dir_ramp_right, R.string.dir_ramp_right_onto)
            Maneuver.TYPE_OFF_RAMP_SLIGHT_LEFT, Maneuver.TYPE_OFF_RAMP_NORMAL_LEFT -> say(R.string.dir_exit_left, R.string.dir_exit_left_toward)
            Maneuver.TYPE_OFF_RAMP_SLIGHT_RIGHT, Maneuver.TYPE_OFF_RAMP_NORMAL_RIGHT -> say(R.string.dir_exit_right, R.string.dir_exit_right_toward)
            Maneuver.TYPE_MERGE_LEFT -> say(R.string.dir_merge_left, R.string.dir_merge_left_onto)
            Maneuver.TYPE_MERGE_RIGHT -> say(R.string.dir_merge_right, R.string.dir_merge_right_onto)
            Maneuver.TYPE_MERGE_SIDE_UNSPECIFIED -> say(R.string.dir_merge, R.string.dir_merge_onto)
            Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW, Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW_WITH_ANGLE,
            Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW, Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW_WITH_ANGLE ->
                maneuver.roundaboutExitNumber.takeIf { it in 1..ORDINALS.size }
                    ?.let { res.getString(ORDINALS[it - 1]) }
                    ?.let { exit ->
                        if (road.isBlank()) res.getString(R.string.dir_roundabout_take, exit)
                        else res.getString(R.string.dir_roundabout_take_onto, exit, road)
                    }
                    ?: say(R.string.dir_roundabout_through, R.string.dir_roundabout_through_onto)
            Maneuver.TYPE_ROUNDABOUT_ENTER_CW, Maneuver.TYPE_ROUNDABOUT_ENTER_CCW -> say(R.string.dir_roundabout_enter, 0)
            Maneuver.TYPE_ROUNDABOUT_EXIT_CW, Maneuver.TYPE_ROUNDABOUT_EXIT_CCW -> say(R.string.dir_roundabout_exit, R.string.dir_roundabout_exit_onto)
            Maneuver.TYPE_STRAIGHT -> say(R.string.dir_straight, R.string.dir_straight_onto)
            Maneuver.TYPE_NAME_CHANGE -> say(R.string.dir_continue, R.string.dir_continue_onto)
            Maneuver.TYPE_FERRY_BOAT, Maneuver.TYPE_FERRY_BOAT_LEFT, Maneuver.TYPE_FERRY_BOAT_RIGHT -> say(R.string.dir_ferry, 0)
            Maneuver.TYPE_FERRY_TRAIN, Maneuver.TYPE_FERRY_TRAIN_LEFT, Maneuver.TYPE_FERRY_TRAIN_RIGHT -> say(R.string.dir_train, 0)
            Maneuver.TYPE_DESTINATION, Maneuver.TYPE_DESTINATION_STRAIGHT -> say(R.string.dir_destination, 0)
            Maneuver.TYPE_DESTINATION_LEFT -> say(R.string.dir_destination_left, 0)
            Maneuver.TYPE_DESTINATION_RIGHT -> say(R.string.dir_destination_right, 0)
            else -> null
        }
        return built ?: step.cue.text().ifBlank { null }
    }

    /** "In 300 meters, turn left": the distance ahead of a turn that isn't close yet. */
    private fun ahead(d: Distance, instruction: String): String =
        appContext?.getString(R.string.dir_in_distance, spoken(d), instruction) ?: instruction

    /** The app's own rounded distance, read the way a person would say it. */
    private fun spoken(d: Distance): String {
        val res = appContext?.resources ?: return ""
        val n = d.displayDistance
        val whole = n % 1.0 == 0.0
        val number = if (whole) n.toInt().toString() else "%.1f".format(n)
        return when (d.displayUnit) {
            Distance.UNIT_KILOMETERS, Distance.UNIT_KILOMETERS_P1 ->
                if (whole) res.getQuantityString(R.plurals.dir_km, n.toInt(), number) else res.getString(R.string.dir_km_decimal, number)
            Distance.UNIT_MILES, Distance.UNIT_MILES_P1 -> when (n) {
                0.25 -> res.getString(R.string.dir_quarter_mile)
                0.5 -> res.getString(R.string.dir_half_mile)
                0.75 -> res.getString(R.string.dir_three_quarter_mile)
                else -> if (whole) res.getQuantityString(R.plurals.dir_miles, n.toInt(), number) else res.getString(R.string.dir_miles_decimal, number)
            }
            Distance.UNIT_FEET -> res.getQuantityString(R.plurals.dir_feet, n.toInt(), number)
            Distance.UNIT_YARDS -> res.getQuantityString(R.plurals.dir_yards, n.toInt(), number)
            else -> res.getQuantityString(R.plurals.dir_meters, n.roundToInt(), n.roundToInt())
        }
    }

    /** Newest wins: a prompt still waiting when the next one arrives is already out of date. */
    private fun say(text: String) {
        val id = ++latest
        speaker.execute {
            if (id != latest) return@execute
            runCatching { play(text, id) }.onFailure { GearslipLog.w("guidance: could not speak a turn: ${it.message}") }
        }
    }

    private fun play(text: String, id: Int) {
        val engine = tts ?: return
        val context = appContext ?: return
        val sink = link ?: return
        if (!ttsReady) {
            GearslipLog.w("guidance: text-to-speech isn't ready, a turn went unspoken")
            // A failed or unanswered start was final, so one bad start silenced a whole drive
            // (issue #35). Try again, once the last try has had its time.
            if (SystemClock.elapsedRealtime() - ttsStartedAt > RESTART_MS) {
                ttsStartedAt = SystemClock.elapsedRealtime()
                GearslipLog.i("guidance: starting text-to-speech again")
                main.post {
                    runCatching { engine.shutdown() }
                    start()
                }
            }
            return
        }
        val file = File(context.cacheDir, "directions.wav")
        val utterance = "gearslip-directions-$id"
        val done = CountDownLatch(1)
        pending[utterance] = done
        if (engine.synthesizeToFile(text, Bundle(), file, utterance) != TextToSpeech.SUCCESS) {
            pending.remove(utterance)
            return
        }
        if (!done.await(SYNTH_TIMEOUT_S, TimeUnit.SECONDS)) {
            pending.remove(utterance)
            GearslipLog.w("guidance: text-to-speech took too long, a turn went unspoken")
            return
        }
        val wav = Wav.read(file) ?: run {
            GearslipLog.w("guidance: text-to-speech gave audio Gearslip can't read")
            return
        }
        speakWav(sink, wav, "a turn")
    }

    /**
     * A short two-note chime in the car, going out the way a spoken turn does (the phone's own
     * speaker is muted while it drives, so a tone played on the phone is never heard). False with
     * no car audio to play it on.
     */
    fun chime(): Boolean {
        val sink = link ?: return false
        speaker.execute {
            runCatching {
                val rate = 16_000
                val half = rate * 150 / 1000
                val tone = ShortArray(half * 2) { i ->
                    val pos = i % half
                    val f = if (i < half) 880.0 else 1318.5
                    // A quick fade in and a longer one out, so each note starts and ends without a click.
                    val env = minOf(pos / (rate * 0.008), 1.0) * (1.0 - 0.7 * pos / half)
                    (kotlin.math.sin(2 * Math.PI * f * i / rate) * 9_000 * env).toInt().toShort()
                }
                val silence = ShortArray(rate / 10)
                speakWav(sink, Wav.Pcm(tone + silence, rate, 1), "the green light chime")
            }.onFailure { GearslipLog.w("guidance: could not play the chime: ${it.message}") }
        }
        return true
    }

    /** The lanes last written to the log, so each set is written once. */
    private var loggedLanes: String? = null

    /**
     * The lanes as the map app sends them, left to right, each direction's shape with a * on the
     * ones it says to use: a log then shows whether a lane the card lights was the app's choice
     * (issue #172, where the card said "Any lane" for a left turn).
     */
    private fun logLanes(step: androidx.car.app.navigation.model.Step) {
        val lanes = step.lanes.orEmpty()
        val text = if (lanes.isEmpty()) "" else lanes.joinToString(" ") { lane ->
            lane.directions.orEmpty().joinToString(",", "[", "]") { d -> "${d.shape}${if (d.isRecommended) "*" else ""}" }
        }
        if (text == loggedLanes) return
        loggedLanes = text
        if (text.isNotEmpty()) GearslipLog.i("guidance: lanes $text (shape per LaneDirection, * = use)")
    }

    /** The turn the side chime last played for, so each turn chimes once. */
    private var chimedKey: String? = null

    /**
     * Just before a turn, a two-note chime that says which way without words. Over the car's
     * stereo music channel it comes from that side's speakers; on a mono channel (the
     * directions channel nearly always is) it rises for right and falls for left.
     */
    private fun turnChime(side: Int) {
        speaker.execute {
            runCatching {
                val music = musicSink()
                if (music != null && music.channels == 2) {
                    GearslipLog.i("guidance: turn chime from the ${if (side < 0) "left" else "right"}")
                    speakOverMusic(music, chimePcm(music.sampleRate, 2, side))
                    return@runCatching
                }
                val sink = link ?: return@runCatching
                val pcm = chimePcm(16_000, 1, side)
                val samples = ShortArray(pcm.size / 2) { i -> ((pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)).toShort() }
                speakWav(sink, Wav.Pcm(samples, 16_000, 1), "the turn chime (${if (side < 0) "falling" else "rising"})")
            }.onFailure { GearslipLog.w("guidance: could not play the turn chime: ${it.message}") }
        }
    }

    /**
     * Two short notes, rising for right and falling for left, then a little silence. In stereo
     * the turn's side gets them at full level and the other side faintly, so the sound comes
     * from where the car is going rather than from one speaker alone.
     */
    private fun chimePcm(rate: Int, channels: Int, side: Int): ByteArray {
        val note = rate * 120 / 1000
        val (first, second) = if (side > 0) 660.0 to 990.0 else 990.0 to 660.0
        val frames = note * 2 + rate / 10
        val out = ByteBuffer.allocate(frames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val v = if (i >= note * 2) 0.0 else {
                val pos = i % note
                val f = if (i < note) first else second
                // A quick fade in and a longer one out, so each note starts and ends without a click.
                val env = minOf(pos / (rate * 0.008), 1.0) * (1.0 - 0.7 * pos / note)
                kotlin.math.sin(2 * Math.PI * f * i / rate) * 9_000 * env
            }
            if (channels == 1) {
                out.putShort(v.roundToInt().toShort())
            } else {
                val left = if (side < 0) 1.0 else 0.15
                val right = if (side > 0) 1.0 else 0.15
                out.putShort((v * left).roundToInt().toShort())
                out.putShort((v * right).roundToInt().toShort())
            }
        }
        return out.array()
    }

    private fun speakWav(sink: AudioLink, wav: Wav.Pcm, what: String) {
        val music = musicSink()
        if (CarSettings.directionsOverMusic.value && music != null) {
            speakOverMusic(music, Wav.convert(wav, music.sampleRate, music.channels))
            return
        }
        val pcm = Wav.convert(wav, sink.sampleRate, sink.channels)
        // A prompt the map app handed over is playing on this sink: the sound would only garble
        // it, and the Stop after it would close the map app's stream.
        synchronized(voiceLock) {
            if (voiceOn && handedOver && link === sink) {
                GearslipLog.i("guidance: $what skipped - the map app is speaking")
                return
            }
        }
        // Logged before speaking too, so a car that dies mid-announcement shows what it was doing.
        GearslipLog.i("guidance: speaking $what")
        // Held through back-to-back prompts rather than asked for and given back each time.
        if (!musicIsOurs()) sink.askForSpeakers()
        val turn = ++spoken
        try {
            // A prompt handed over meanwhile takes the stream from here.
            stream(sink, pcm, alive = { link === sink && !handedOver })
        } finally {
            speaker.schedule({ if (turn == spoken) sink.handBackSpeakers() }, HOLD_MS, TimeUnit.MILLISECONDS)
        }
        GearslipLog.i("guidance: spoke $what (${pcm.size / (2 * sink.channels) * 1000 / sink.sampleRate} ms)")
    }

    /**
     * A 2025 Nissan's Bosch unit drops the link about a second after any turn on its directions
     * channel while its music channel is open, and plays music through nothing else (issue #35).
     * So the directions channel is left alone: the turn rides in the music, or, with no music
     * playing, goes out on the music channel by itself.
     */
    private fun speakOverMusic(music: AudioLink, pcm: ByteArray) {
        GearslipLog.i("guidance: speaking a turn over the music channel")
        if (!CarAudio.speakOverMusic(pcm)) {
            music.startForTurn()
            try {
                stream(music, pcm, alive = { musicSink() === music }, startAndStop = false)
            } finally {
                music.stopForTurn()
                // Music that started during the turn found the stream running and didn't start its own.
                if (CarAudio.capture.value == CarAudio.Capture.ON) music.start()
            }
        }
        GearslipLog.i("guidance: spoke a turn over the music channel (${pcm.size / (2 * music.channels) * 1000 / music.sampleRate} ms)")
    }

    /** Start, the words in 20 ms chunks at about real time, a little silence, Stop. */
    private fun stream(
        sink: AudioLink,
        pcm: ByteArray,
        alive: () -> Boolean = { link === sink },
        startAndStop: Boolean = true,
    ) {
        val frame = 2 * sink.channels
        val chunk = sink.sampleRate / 50 * frame
        val chunkMs = 20L
        val padded = pcm + ByteArray(sink.sampleRate / 5 * frame) // 200 ms tail so the last word isn't clipped
        if (startAndStop) sink.start()
        try {
            val began = System.currentTimeMillis()
            var offset = 0
            var sent = 0
            while (offset < padded.size && alive()) {
                val size = minOf(chunk, padded.size - offset)
                sink.write(padded.copyOfRange(offset, offset + size), size)
                offset += size
                sent++
                val ahead = sent * chunkMs - (System.currentTimeMillis() - began)
                if (ahead > LEAD_MS) Thread.sleep(ahead - LEAD_MS)
            }
            // Let the car play what it has before closing the stream on it.
            Thread.sleep(LEAD_MS)
            sink.awaitPlayed(DRAIN_MS)
        } finally {
            if (startAndStop) synchronized(voiceLock) { if (!handedOver) sink.stop() }
        }
    }

    private fun CarText?.text() = this?.toString().orEmpty()

    /** 16-bit PCM from the WAV text-to-speech writes, reshaped for the car's sink. */
    private object Wav {
        class Pcm(val samples: ShortArray, val rate: Int, val channels: Int)

        fun read(file: File): Pcm? {
            val bytes = file.readBytes()
            if (bytes.size < 12 || String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return null
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var pos = 12
            var rate = 0
            var channels = 0
            var bits = 0
            while (pos + 8 <= bytes.size) {
                val name = String(bytes, pos, 4)
                val size = buf.getInt(pos + 4)
                val body = pos + 8
                // Some engines write a streaming WAV with a zero or oversized data length.
                val end = if (size <= 0 || body + size > bytes.size) bytes.size else body + size
                when (name) {
                    "fmt " -> {
                        channels = buf.getShort(body + 2).toInt()
                        rate = buf.getInt(body + 4)
                        bits = buf.getShort(body + 14).toInt()
                    }
                    "data" -> {
                        if (bits != 16 || rate <= 0 || channels <= 0) return null
                        val samples = ShortArray((end - body) / 2)
                        buf.position(body)
                        buf.asShortBuffer().get(samples, 0, samples.size)
                        return Pcm(samples, rate, channels)
                    }
                }
                pos = end + (end and 1)
            }
            return null
        }

        /** Mixes to mono, resamples linearly, then copies to each of the car's channels. */
        fun convert(pcm: Pcm, rate: Int, channels: Int): ByteArray {
            val frames = pcm.samples.size / pcm.channels
            val mono = FloatArray(frames) { f ->
                var sum = 0f
                for (c in 0 until pcm.channels) sum += pcm.samples[f * pcm.channels + c]
                sum / pcm.channels
            }
            val outFrames = (frames.toLong() * rate / pcm.rate).toInt()
            val out = ByteBuffer.allocate(outFrames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
            val step = pcm.rate.toDouble() / rate
            for (i in 0 until outFrames) {
                val at = i * step
                val j = at.toInt().coerceAtMost(frames - 1)
                val next = (j + 1).coerceAtMost(frames - 1)
                val v = mono[j] + (mono[next] - mono[j]) * (at - j).toFloat()
                val s = v.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                repeat(channels) { out.putShort(s) }
            }
            return out.array()
        }
    }

    private const val TICK_MS = 500L
    /** Peaks at or under this are silence: about -50 dB, under the hiss of a quiet recording. */
    private const val VOICE_FLOOR = 100
    /** Silence this long ends one prompt from the map app; pauses between its words are shorter. */
    private const val VOICE_TAIL_MS = 800L
    private const val NEAR_SECONDS = 12L
    private const val NEAR_METERS = 120
    private const val PREPARE_FROM_METERS = 2_500
    private const val PREPARE_AT_METERS = 1_000
    private const val LEAD_MS = 100L
    /** The longest a turn waits for a car that buffers a second of sound to play it out. */
    private const val DRAIN_MS = 1_500L
    /** How often a directions stream that stopped under the map app's voice is started again. */
    private const val RESTART_TRY_MS = 1_000L
    /** After a handed-over prompt's last chunk should have played, before its stream stops. */
    private const val END_PAD_MS = 200L
    /** The most a handed-over prompt's end waits for the car to catch up. */
    private const val MAX_END_WAIT_MS = 3_000L
    private const val HOLD_MS = 2_000L
    private const val SYNTH_TIMEOUT_S = 10L
    private const val RESTART_MS = 30_000L
    private val ORDINALS = listOf(
        R.string.dir_ordinal_1, R.string.dir_ordinal_2, R.string.dir_ordinal_3, R.string.dir_ordinal_4,
        R.string.dir_ordinal_5, R.string.dir_ordinal_6, R.string.dir_ordinal_7, R.string.dir_ordinal_8,
    )
}

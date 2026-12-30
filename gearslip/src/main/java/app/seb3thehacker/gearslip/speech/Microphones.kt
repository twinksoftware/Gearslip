package app.seb3thehacker.gearslip.speech

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.audio.CarMic
import kotlin.math.max

/** Somewhere to hear the driver from: [read] fills a frame and returns how many samples it got, -1 at the end. */
internal interface Mic {
    fun read(frame: ShortArray): Int
    fun close()
}

/**
 * The microphones Gearslip can hear the driver through, both 16 kHz mono: for its own voice
 * ([SpeechEngine]) and for car apps that ask for one ([AppMic]).
 */
internal object Microphones {

    const val RATE = CarMic.RATE
    /** 100 ms, the most a [Mic.read] is asked for. */
    const val CHUNK = RATE / 10

    /** How long the car gets to start sending once asked, before the phone's microphone takes over. */
    private const val CAR_FIRST_AUDIO_MS = 1_500L
    private const val CAR_GAP_MS = 1_000L
    /** How often a wait for the car looks at whether anyone still wants the audio. */
    private const val CAR_POLL_MS = 100L

    /**
     * The car's microphone, or the phone's when the car has none. [live] turns false when the
     * audio is no longer wanted, which ends a wait for a silent car. Null if that happens before
     * a microphone is open. Throws when the phone's can't be opened.
     */
    fun open(live: () -> Boolean): Mic? = car(live) ?: if (live()) phone() else null

    @SuppressLint("MissingPermission") // callers check it
    private fun phone(): Mic {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, CHUNK * 4),
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            error("AudioRecord didn't initialize")
        }
        recorder.startRecording()
        GearslipLog.i("speech: listening through the phone's microphone")
        return object : Mic {
            private var checked = false

            override fun read(frame: ShortArray): Int {
                val n = recorder.read(frame, 0, frame.size)
                if (!checked) {
                    checked = true
                    // Android doesn't refuse an app it won't let listen; it hands back silence.
                    if (recorder.activeRecordingConfiguration?.isClientSilenced == true) {
                        GearslipLog.w("speech: Android is silencing the phone's microphone for Gearslip")
                    }
                }
                return n
            }

            override fun close() {
                runCatching { recorder.stop() }
                recorder.release()
            }
        }
    }

    /**
     * The car's microphone, which hears the driver better than a phone in a cup holder. The car
     * sends audio in its own sized pieces; they're cut to whole frames here. Null when there's no car
     * microphone, or it sends nothing at first, so the phone's is used instead.
     */
    private fun car(live: () -> Boolean): Mic? {
        val car = CarMic.current ?: return null
        if (!car.start()) return null
        val first = car.next(CAR_FIRST_AUDIO_MS, live)
        if (first == null) {
            car.stop()
            if (live()) GearslipLog.w("speech: the car's microphone sent nothing - using the phone's")
            return null
        }
        GearslipLog.i("speech: listening through the car's microphone")
        return object : Mic {
            var pending: ShortArray? = first
            var at = 0
            override fun read(frame: ShortArray): Int {
                var filled = 0
                while (filled < frame.size) {
                    val chunk = pending ?: car.next(CAR_GAP_MS, live) ?: break
                    pending = chunk
                    val n = minOf(frame.size - filled, chunk.size - at)
                    System.arraycopy(chunk, at, frame, filled, n)
                    filled += n
                    at += n
                    if (at == chunk.size) { pending = null; at = 0 }
                }
                // The car stopped sending mid-phrase: end the phrase rather than wait forever.
                return if (filled == 0) -1 else filled
            }
            override fun close() = car.stop()
        }
    }

    /** The car's next piece of audio; null after [timeoutMs] with none, or soon after [live] ends. */
    private fun CarMic.next(timeoutMs: Long, live: () -> Boolean): ShortArray? {
        var left = timeoutMs
        while (left > 0 && live()) {
            read(minOf(left, CAR_POLL_MS))?.let { return it }
            left -= CAR_POLL_MS
        }
        return null
    }
}

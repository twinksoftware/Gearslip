package app.seb3thehacker.gearslip.speech

import android.content.Context
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.car.app.media.CarAudioCallback
import androidx.car.app.media.OpenMicrophoneRequest
import androidx.car.app.media.OpenMicrophoneResponse
import app.seb3thehacker.gearslip.GearslipLog
import java.io.FileDescriptor
import java.util.concurrent.Executors

/**
 * Lends the driver's voice to a car app that asks for it through the Car App Library: 16 kHz mono
 * 16-bit audio down a pipe, from the car's microphone or the phone's. [MicDesk] says who may
 * listen. Audio only passes through; it is never kept or logged.
 */
internal object AppMic {

    /** How long Gearslip's own voice waits for an app's microphone to close before opening it. */
    private const val CLOSE_WAIT_MS = 1_000L

    private val desk = MicDesk()

    /** One thread, so an app's microphone is always closed before the next app's opens. */
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "gearslip-app-mic") }

    /** The answer for the app, and its end of the pipe: close that copy once the answer is on its way. */
    class Lent(val response: OpenMicrophoneResponse, val theirs: ParcelFileDescriptor)

    /**
     * Answers an app's request, or null to refuse it. [allowed] is asked now and for every tenth of
     * a second of audio after, from any thread; the first no closes the microphone.
     */
    fun open(context: Context, request: OpenMicrophoneRequest, app: String, allowed: () -> Boolean): Lent? {
        val turn = desk.lend(allowed) ?: return null
        val (theirs, ours) = try {
            ParcelFileDescriptor.createPipe()
        } catch (e: java.io.IOException) {
            GearslipLog.w("mic: no pipe for $app: ${e.message}")
            turn.closed()
            return null
        }
        val stopped = object : CarAudioCallback {
            override fun onStopRecording() = turn.endByApp()
        }
        val appContext = context.applicationContext
        worker.execute { run(appContext, turn, ours, app, request) }
        return Lent(OpenMicrophoneResponse.Builder(stopped).setCarMicrophoneDescriptor(theirs).build(), theirs)
    }

    private fun run(context: Context, turn: MicDesk.Turn, pipe: ParcelFileDescriptor, app: String, request: OpenMicrophoneRequest) {
        try {
            if (!turn.live()) return
            VoiceFocus.acquire(context)
            try {
                GearslipLog.i("mic: $app is listening")
                pump(turn, pipe.fileDescriptor)
            } finally {
                VoiceFocus.release()
                GearslipLog.i("mic: $app stopped listening")
            }
        } catch (t: Throwable) {
            GearslipLog.w("mic: couldn't listen for $app: ${t.message}")
        } finally {
            turn.closed()
            // The end of the pipe is what an app waiting in read() sees.
            runCatching { pipe.close() }
            // Not told of its own stop: by now it may be recording again, and this would end that.
            if (!turn.endedByApp) runCatching { request.carAudioCallbackDelegate.onStopRecording() }
        }
    }

    private fun pump(turn: MicDesk.Turn, out: FileDescriptor) {
        // An app that stops reading must not hold the microphone open by filling the pipe.
        Os.fcntlInt(out, OsConstants.F_SETFL, OsConstants.O_NONBLOCK)
        val mic = Microphones.open(turn::live) ?: return
        val frame = ShortArray(Microphones.CHUNK)
        try {
            while (turn.live()) {
                val n = mic.read(frame)
                if (n < 0) return
                // Looked at again: the driver may have left the app while this was being recorded.
                if (n == 0 || !turn.live()) continue
                if (!write(out, pcmBytes(frame, n))) return turn.endByApp()
            }
        } finally {
            frame.fill(0)
            mic.close()
        }
    }

    /**
     * False once the app has closed its end, which a crash does too. A full pipe drops the piece:
     * at 3,200 bytes it's under the 4,096 a pipe takes whole or not at all, so samples stay aligned.
     */
    private fun write(out: FileDescriptor, bytes: ByteArray): Boolean = try {
        Os.write(out, bytes, 0, bytes.size)
        true
    } catch (e: ErrnoException) {
        e.errno == OsConstants.EAGAIN
    }

    /**
     * Gearslip's own voice is about to listen as [voice]: takes the microphone from an app, and
     * keeps apps off it until [voiceEnds]. With [wait], returns once the app's is closed, so not
     * for the main thread.
     */
    fun voiceStarts(voice: Any, wait: Boolean) {
        val turn = desk.voiceStarts(voice) ?: return
        if (wait && !turn.awaitClosed(CLOSE_WAIT_MS)) GearslipLog.w("mic: a car app's microphone was slow to close")
    }

    fun voiceEnds(voice: Any) = desk.voiceEnds(voice)
}

/** The first [count] samples as little-endian 16-bit PCM, as the Car App Library's reader expects. */
internal fun pcmBytes(samples: ShortArray, count: Int): ByteArray {
    val out = ByteArray(count * 2)
    for (i in 0 until count) {
        val s = samples[i].toInt()
        out[2 * i] = s.toByte()
        out[2 * i + 1] = (s shr 8).toByte()
    }
    return out
}

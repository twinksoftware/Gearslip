package app.seb3thehacker.gearslip.car

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.api.IMapVoice
import java.util.concurrent.atomic.AtomicInteger

/**
 * The map app's own voice, handed over by the map app itself: its spoken directions reach the
 * car's directions channel with no Shizuku, and Gearslip's own spoken turns stay quiet. The map
 * app writes each prompt to a pipe in the channel's format; [DirectionsVoice.mapVoice] takes it
 * from there.
 *
 * Only the map app Gearslip is showing in the car may speak through it.
 */
class MapVoiceService : Service() {

    private val log = GearslipLog.tagged("guidance")

    override fun onBind(intent: Intent): IBinder = binder

    /** The map app let go: a prompt it left open ends, rather than holding the stream and the music. */
    override fun onUnbind(intent: Intent): Boolean {
        val mine = latest.incrementAndGet()
        Thread({ DirectionsVoice.mapVoiceFinished { mine == latest.get() } }, "gearslip-map-voice-end")
            .apply { isDaemon = true }.start()
        return false
    }

    private val binder = object : IMapVoice.Stub() {
        override fun version(): Int = VERSION

        override fun claim(): IntArray {
            val app = shownMapCaller() ?: return IntArray(0)
            val (rate, channels) = DirectionsVoice.mapAppSpeaks(app) ?: return IntArray(0)
            return intArrayOf(rate, channels)
        }

        override fun speak(pcm: ParcelFileDescriptor?): Boolean {
            if (pcm == null) return false
            // The same answer claim() gives: spoken directions off, or over the music channel,
            // refuse here too, and a prompt sent without a claim claims.
            val app = shownMapCaller()
            if (app == null || DirectionsVoice.mapAppSpeaks(app) == null) {
                pcm.close()
                return false
            }
            val mine = latest.incrementAndGet()
            Thread({ pump(pcm, mine) }, "gearslip-map-voice").apply { isDaemon = true }.start()
            return true
        }
    }

    /** The calling app's package when it is the map app in the car, else null. */
    private fun shownMapCaller(): String? {
        val shown = CarServices.navOrNull()?.appPackage ?: return null
        val callers = packageManager.getPackagesForUid(Binder.getCallingUid()) ?: return null
        if (shown in callers) return shown
        val now = SystemClock.elapsedRealtime()
        if (now - lastRefusalLog > REFUSAL_LOG_MS) {
            lastRefusalLog = now
            log.w("a voice from another app than the map app in the car was refused")
        }
        return null
    }

    @Volatile private var lastRefusalLog = 0L

    /**
     * Feeds one prompt to the car. [LEAD_IN_MS] of silence and the first [PREFILL_MS] go out
     * back to back, so a car that waits for a buffer before it plays has one and does not run
     * dry a moment later; the rest goes on at the pace it plays, whatever pace it comes at. Ends
     * when the map app closes its end, a newer prompt starts, the car goes, or nothing comes for
     * [IDLE_END_MS].
     */
    private fun pump(pcm: ParcelFileDescriptor, mine: Int) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val (rate, channels) = DirectionsVoice.sinkFormat() ?: run { pcm.close(); return }
        val frame = channels * 2
        val bytesPerMs = rate * frame / 1000.0
        val piece = rate / 50 * frame
        val buffer = ByteArray(piece)
        val pending = java.io.ByteArrayOutputStream()
        pending.write(ByteArray(rate * LEAD_IN_MS / 1000 * frame))
        val prefillBytes = pending.size() + (rate * PREFILL_MS / 1000) * frame
        var firstAt = 0L
        var sentBytes = 0L
        var lastDataAt = SystemClock.elapsedRealtime()
        val poll = arrayOf(StructPollfd().apply { fd = pcm.fileDescriptor; events = OsConstants.POLLIN.toShort() })

        /** Whole frames from [pending], 20 ms at a time, paced after the prefill. */
        fun send(all: Boolean) {
            val bytes = pending.toByteArray()
            val whole = bytes.size / frame * frame
            val upTo = if (all) whole else whole / piece * piece
            var at = 0
            while (at < upTo && mine == latest.get()) {
                val size = minOf(piece, upTo - at)
                if (firstAt == 0L) firstAt = SystemClock.elapsedRealtime()
                // Past the prefill, no further ahead of the car than the prefill put it.
                val ahead = (sentBytes / bytesPerMs) - (SystemClock.elapsedRealtime() - firstAt) - (prefillBytes / bytesPerMs) - PACE_SLACK_MS
                if (sentBytes >= prefillBytes && ahead > 0) Thread.sleep(ahead.toLong())
                DirectionsVoice.mapVoice(bytes.copyOfRange(at, at + size), size)
                sentBytes += size
                at += size
            }
            pending.reset()
            if (at < bytes.size) pending.write(bytes, at, bytes.size - at)
        }

        try {
            ParcelFileDescriptor.AutoCloseInputStream(pcm).use { input ->
                while (mine == latest.get() && DirectionsVoice.sinkFormat() != null) {
                    poll[0].revents = 0
                    if (Os.poll(poll, POLL_MS) == 0) {
                        if (SystemClock.elapsedRealtime() - lastDataAt > IDLE_END_MS) {
                            log.w("the map app stopped sending its voice without closing it - ending the prompt")
                            break
                        }
                        continue
                    }
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0) continue
                    lastDataAt = SystemClock.elapsedRealtime()
                    pending.write(buffer, 0, n)
                    if (sentBytes > 0 || pending.size() >= prefillBytes) send(all = false)
                }
                // What is left, a prompt shorter than the prefill included, goes out whole.
                if (mine == latest.get() && pending.size() > 0 && (sentBytes > 0 || pending.size() > prefillBytes - (rate * PREFILL_MS / 1000) * frame)) {
                    send(all = true)
                }
            }
        } catch (t: Throwable) {
            log.w("the map app's voice stopped coming: ${t.message}")
        } finally {
            // A prompt the next one cut off leaves the stream to it. The latest closes it even
            // when it sent nothing, or the one it cut off would hold the stream open.
            if (mine == latest.get()) DirectionsVoice.mapVoiceFinished { mine == latest.get() }
        }
    }

    private companion object {
        /** The version of [IMapVoice] spoken here; the SDK's file says what is in each. */
        const val VERSION = 1

        /**
         * Counts prompts, so one cut off by the next stops feeding the car. Shared by every
         * instance: a map app that binds again gets a new one while the old one still ends.
         */
        val latest = AtomicInteger()

        /** Sent back to back at the start of a prompt: a car that holds about half a second before it plays gets it. */
        const val PREFILL_MS = 600
        /** Silence ahead of each prompt, while the car switches to the directions channel. */
        const val LEAD_IN_MS = 300
        /** How far past the prefill's lead the feed may run ahead of the car. */
        const val PACE_SLACK_MS = 100.0
        /** A pipe with nothing in it this long ends its prompt. */
        const val IDLE_END_MS = 2_000L
        const val POLL_MS = 200
        const val REFUSAL_LOG_MS = 60_000L
    }
}

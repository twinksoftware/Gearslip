package app.seb3thehacker.gearslip.car

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.api.IMapVoice

/**
 * The map app's own voice, handed over by the map app itself: its spoken directions reach the
 * car's directions channel with no Shizuku, and Gearslip's own spoken turns stay quiet. The map
 * app writes each prompt to a pipe in the channel's format; [DirectionsVoice.appVoice] takes it
 * from there, as it does the voice Shizuku records.
 *
 * Only the map app Gearslip is showing in the car may speak through it.
 */
class MapVoiceService : Service() {

    private val log = GearslipLog.tagged("guidance")

    /** Counts prompts, so one cut off by the next stops feeding the car. */
    @Volatile private var latest = 0

    override fun onBind(intent: Intent): IBinder = binder

    private val binder = object : IMapVoice.Stub() {
        override fun claim(): IntArray {
            if (!fromShownMap()) return IntArray(0)
            val (rate, channels) = DirectionsVoice.mapAppSpeaks() ?: return IntArray(0)
            return intArrayOf(rate, channels)
        }

        override fun speak(pcm: ParcelFileDescriptor?): Boolean {
            if (pcm == null) return false
            if (!fromShownMap() || DirectionsVoice.sinkFormat() == null) {
                pcm.close()
                return false
            }
            val mine = ++latest
            Thread({ pump(pcm, mine) }, "gearslip-map-voice").apply { isDaemon = true }.start()
            return true
        }
    }

    /** True when the caller is the map app in the car. */
    private fun fromShownMap(): Boolean {
        val shown = CarServices.navOrNull()?.appPackage ?: return false
        val callers = packageManager.getPackagesForUid(Binder.getCallingUid()) ?: return false
        if (shown in callers) return true
        log.w("a voice from ${callers.joinToString()} was refused: only the map app in the car may speak")
        return false
    }

    /**
     * Feeds one prompt to the car. The first [PREFILL_MS] are gathered and sent at once, so a car
     * that waits for a buffer before it plays has one, and does not run dry a moment later; the
     * rest goes on as it comes.
     */
    private fun pump(pcm: ParcelFileDescriptor, mine: Int) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val (rate, channels) = DirectionsVoice.sinkFormat() ?: run { pcm.close(); return }
        val buffer = ByteArray(rate / 50 * channels * 2)
        val prefill = java.io.ByteArrayOutputStream()
        // Silence first: the car switches to the directions channel and ducks its source while
        // the stream starts, and words sent the instant it opens lose their first syllables.
        val lead = rate * channels * 2 * LEAD_IN_MS / 1000
        prefill.write(ByteArray(lead), 0, lead)
        val prefillBytes = lead + rate * channels * 2 * PREFILL_MS / 1000
        try {
            ParcelFileDescriptor.AutoCloseInputStream(pcm).use { input ->
                while (mine == latest) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0 || mine != latest) continue
                    if (prefill.size() < prefillBytes) {
                        prefill.write(buffer, 0, n)
                        if (prefill.size() >= prefillBytes) {
                            val first = prefill.toByteArray()
                            DirectionsVoice.mapVoice(first, first.size)
                        }
                    } else {
                        DirectionsVoice.mapVoice(buffer, n)
                    }
                }
                // A prompt shorter than the prefill goes out whole.
                if (mine == latest && prefill.size() in (lead + 1) until prefillBytes) {
                    val all = prefill.toByteArray()
                    DirectionsVoice.mapVoice(all, all.size)
                }
            }
        } catch (t: Throwable) {
            log.w("the map app's voice stopped coming: ${t.message}")
        } finally {
            // A prompt the next one cut off leaves the stream to it.
            if (mine == latest) DirectionsVoice.mapVoiceFinished { mine == latest }
        }
    }

    private companion object {
        /** Sent at once at the start of a prompt: a car that holds about half a second before it plays gets it. */
        const val PREFILL_MS = 600
        /** Silence ahead of each prompt, while the car switches to the directions channel. */
        const val LEAD_IN_MS = 300
    }
}

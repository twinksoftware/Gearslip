package app.seb3thehacker.gearslip.audio

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.car.CarSettings
import app.seb3thehacker.gearslip.car.DirectionsVoice
import app.seb3thehacker.gearslip.shizuku.ShellBridge
import app.seb3thehacker.gearslip.shizuku.ShizukuSetup
import kotlin.math.abs

/**
 * Music for the car recorded through Shizuku, as adb records it, instead of through
 * [AudioCaptureService]. The shell may record the phone's whole output: there's no consent
 * dialog, apps that refuse playback capture (Spotify) are heard anyway, and the phone goes quiet
 * by itself while it runs. Optional, and only with Shizuku running and allowed; anything that
 * goes wrong falls back to the usual capture.
 */
internal object ShellAudio {

    private val log = GearslipLog.tagged("audio")
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var reading = false
    @Volatile private var acquired = false

    /** The driver wants it and Shizuku can do it now. */
    fun available(context: Context): Boolean {
        if (!CarSettings.shizukuAudio.value) return false
        ShizukuSetup.init(context)
        ShizukuSetup.refresh()
        return ShizukuSetup.state.value == ShizukuSetup.State.READY
    }

    /** Starts recording; [onFailed] runs on the main thread if the shell can't. */
    fun start(context: Context, onFailed: () -> Unit) {
        if (reading) return
        reading = true
        acquired = true
        ShellBridge.acquire(context)
        val rate = CarAudio.sampleRate
        val channels = CarAudio.channels
        ShellBridge.call { shell ->
            val started = runCatching { shell.startAudio(rate, channels) }
            val pipe = started.getOrNull()
            if (pipe == null || !reading) {
                pipe?.close()
                if (reading) {
                    // A Pixel 8 Pro on Android 17 failed here every drive, and the log never said why.
                    val why = started.exceptionOrNull()?.toString()
                        ?: runCatching { shell.audioError() }.getOrElse { "can't ask the shell: $it" }
                        ?: "no reason given"
                    log.w("Shizuku couldn't record the phone's sound ($why) - asking for the usual capture instead")
                    stop()
                    main.post(onFailed)
                }
                return@call
            }
            pump(pipe, rate, channels)
            // The directions channel may be open already; if it opens later, it asks then.
            startGuidance(context)
        }
    }

    /** When the recording was last started over because it heard nothing; see [pump]. */
    @Volatile private var restartedAt = 0L

    /**
     * Start-overs since the recording last heard sound or the player last stopped. Each one lets
     * the music out of the phone for a moment, and where the first few don't help, more only
     * repeat that every minute of the drive (issue #261).
     */
    @Volatile private var fruitlessRestarts = 0

    private fun pump(pipe: ParcelFileDescriptor, rate: Int, channels: Int, restarted: Boolean = false) {
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buffer = ByteArray(CHUNK_BYTES)
            var peak = 0
            var loggedAt = System.currentTimeMillis()
            var silentSince = System.currentTimeMillis()
            var restart = false
            try {
                ParcelFileDescriptor.AutoCloseInputStream(pipe).use { input ->
                    if (!restarted) {
                        log.i("recording the phone's sound through Shizuku at ${rate}Hz x$channels")
                        CarAudio.captureStarted()
                    }
                    while (reading) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (n == 0) continue
                        var i = 0
                        var chunkPeak = 0
                        while (i + 1 < n) {
                            val sample = (buffer[i].toInt() and 0xFF) or (buffer[i + 1].toInt() shl 8)
                            chunkPeak = maxOf(chunkPeak, abs(sample.toShort().toInt()))
                            i += 2
                        }
                        peak = maxOf(peak, chunkPeak)
                        CarAudio.deliver(buffer, n, peak / 32768f, sound = chunkPeak > 0)
                        val now = System.currentTimeMillis()
                        // A player can end up outside what the shell records: Qobuz played on
                        // after a reconnect while every sample read was zero, until the driver
                        // switched the sound setting away and back (issue #209). Starting the
                        // recording over does the same.
                        if (chunkPeak > 0 || !mediaPlaying()) {
                            silentSince = now
                            fruitlessRestarts = 0
                        }
                        if (fruitlessRestarts < MAX_FRUITLESS_RESTARTS &&
                            now - silentSince >= SILENT_RESTART_MS && now - restartedAt >= RESTART_GAP_MS
                        ) {
                            fruitlessRestarts++
                            log.w(
                                "music is playing but the Shizuku recording hears nothing - starting it over " +
                                    "($fruitlessRestarts of $MAX_FRUITLESS_RESTARTS)",
                            )
                            restartedAt = now
                            restart = true
                            break
                        }
                        if (now - loggedAt >= LEVEL_LOG_MS) {
                            log.i("peak %.3f".format(peak / 32768f))
                            loggedAt = now
                            peak = 0
                        }
                    }
                }
            } catch (t: Throwable) {
                log.e("the Shizuku recording ended", t)
            } finally {
                if (restart && reading) {
                    restartRecording(rate, channels)
                    return@Thread
                }
                CarAudio.captureStopped()
                if (reading) {
                    log.w("the Shizuku recording stopped by itself")
                    stop()
                }
            }
        }, "gearslip-shell-audio").apply { isDaemon = true; start() }
    }

    private fun mediaPlaying() =
        app.seb3thehacker.gearslip.car.CarServices.mediaOrNull()?.now?.value?.playing == true

    /** A fresh recording from the shell, read on without telling the car the stream stopped. */
    private fun restartRecording(rate: Int, channels: Int) {
        ShellBridge.call { shell ->
            val pipe = runCatching { shell.startAudio(rate, channels) }.getOrNull()
            if (pipe == null || !reading) {
                pipe?.close()
                CarAudio.captureStopped()
                if (reading) {
                    log.w("the Shizuku recording couldn't start over")
                    stop()
                }
                return@call
            }
            pump(pipe, rate, channels, restarted = true)
        }
    }

    fun stop() {
        reading = false
        stopGuidance()
        if (!acquired) return
        acquired = false
        ShellBridge.call { runCatching { it.stopAudio() } }
        ShellBridge.release()
    }

    @Volatile private var guiding = false
    @Volatile private var guidanceAcquired = false

    /**
     * The map app's own voice, taken off the phone's speaker by the shell and handed to
     * [DirectionsVoice] for the car's directions channel, as Android Auto does. Only while music
     * goes through Shizuku and the car has a directions channel; if it can't, nothing changes and
     * Gearslip speaks the turns itself.
     */
    fun startGuidance(context: Context) {
        if (guiding || !reading) return
        val (rate, channels) = DirectionsVoice.sinkFormat() ?: return
        guiding = true
        guidanceAcquired = true
        ShellBridge.acquire(context)
        ShellBridge.call { shell ->
            val started = runCatching { shell.startGuidance(rate, channels) }
            val pipe = started.getOrNull()
            if (pipe == null || !guiding) {
                pipe?.close()
                if (guiding) {
                    val why = started.exceptionOrNull()?.toString()
                        ?: runCatching { shell.guidanceError() }.getOrElse { "can't ask the shell: $it" }
                        ?: "no reason given"
                    log.w("Shizuku couldn't take the map app's voice ($why) - Gearslip speaks the turns itself")
                    stopGuidance()
                }
                return@call
            }
            log.i("the map app's own voice goes to the car's directions channel at ${rate}Hz x$channels")
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
                val buffer = ByteArray(rate / 50 * channels * 2)
                try {
                    ParcelFileDescriptor.AutoCloseInputStream(pipe).use { input ->
                        while (guiding) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (n > 0) DirectionsVoice.appVoice(buffer, n)
                        }
                    }
                } catch (t: Throwable) {
                    log.e("the map app's voice stopped coming", t)
                } finally {
                    DirectionsVoice.appVoiceEnded()
                    if (guiding) stopGuidance()
                }
            }, "gearslip-shell-guidance").apply { isDaemon = true; start() }
        }
    }

    fun stopGuidance() {
        guiding = false
        if (!guidanceAcquired) return
        guidanceAcquired = false
        // Unregistered, the map app's voice plays on the phone again.
        ShellBridge.call { runCatching { it.stopGuidance() } }
        ShellBridge.release()
    }

    /** Whether music is recorded through Shizuku now, so the directions can be too. */
    val running: Boolean get() = reading

    private const val CHUNK_BYTES = 4096
    private const val LEVEL_LOG_MS = 3_000L
/** Silence while the player says it's playing, before the recording starts over. */
private const val SILENT_RESTART_MS = 6_000L
/** At most one start-over in this long, so music that is truly silent isn't restarted forever. */
private const val RESTART_GAP_MS = 60_000L
private const val MAX_FRUITLESS_RESTARTS = 2
}

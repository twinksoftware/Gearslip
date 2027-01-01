package app.seb3thehacker.gearslip.shizuku

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.os.ParcelFileDescriptor
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import androidx.annotation.Keep
import kotlin.system.exitProcess

/**
 * Runs in a process Shizuku starts as the shell user, so a command here has the same powers it
 * would have typed over adb. Nothing in this class may touch the rest of Gearslip: it lives in a
 * different process, with a different user, and only sees what it's handed.
 *
 * Besides commands, it puts phone apps on the car screen (issue #124). An ordinary app may only
 * show its own activities on a display it creates; the shell may create a trusted display that
 * any app can be started on, the way scrcpy's new-display mode works. The app then draws at the
 * car's own size instead of being a copy of the phone's screen.
 */
@Keep
class ShellService() : IShellService.Stub() {

    private var context: Context? = null

    /** Shizuku 13 passes a context when the class has this constructor. */
    @Keep
    constructor(context: Context) : this() {
        this.context = context
    }

    private val displays = mutableMapOf<Int, VirtualDisplay>()

    @Volatile private var record: AudioRecord? = null

    override fun destroy() {
        stopAudio()
        stopGuidance()
        displays.values.forEach { runCatching { it.release() } }
        exitProcess(0)
    }

    override fun run(command: String): Int = exec(command).first

    override fun bluetoothAddress(): String? = ownIdentity { exec("settings get secure bluetooth_address").second.trim() }

    @SuppressLint("WrongConstant")
    override fun createDisplay(surface: Surface, width: Int, height: Int, densityDpi: Int): Int {
        val base = context ?: return -1
        return runCatching {
            // The display service checks the caller's package against its uid, which is the shell's.
            val manager = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
                .apply { isAccessible = true }
                .newInstance(ShellContext(base))
            val display = manager.createVirtualDisplay("gearslip-phone-app", width, height, densityDpi, surface, DISPLAY_FLAGS)
            synchronized(displays) { displays[display.display.displayId] = display }
            display.display.displayId
        }.getOrElse {
            System.err.println("gearslip shell: createDisplay failed: $it")
            -1
        }
    }

    override fun launch(component: String, displayId: Int): Int =
        exec("am start --display $displayId -f 0x10000000 -n ${quote(component)}").first

    override fun topPackage(displayId: Int): String? {
        // Each display's block starts "Display #N"; its resumed activity names the package.
        var inDisplay = false
        for (line in exec("dumpsys activity activities").second.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("Display #")) {
                inDisplay = trimmed.startsWith("Display #$displayId ") || trimmed == "Display #$displayId"
                continue
            }
            if (!inDisplay) continue
            if (trimmed.startsWith("mResumedActivity") || trimmed.startsWith("topResumedActivity") || trimmed.startsWith("ResumedActivity")) {
                return Regex("""\s([\w.]+)/""").find(trimmed)?.groupValues?.get(1)
            }
        }
        return null
    }

    override fun injectMotion(event: MotionEvent, displayId: Int) {
        inject(event, displayId)
        event.recycle()
    }

    override fun injectKey(event: KeyEvent, displayId: Int) {
        inject(event, displayId)
    }

    override fun releaseDisplay(displayId: Int) {
        synchronized(displays) { displays.remove(displayId) }?.let { runCatching { it.release() } }
    }

    /**
     * The phone's whole output, through the "remote submix" source that only the shell and the
     * system may record, the way scrcpy captures sound. Android stops playing it on the phone
     * while it's recorded, as it does for Android Auto. Unlike playback capture, no app can opt
     * out of it, so music from Spotify reaches the car too.
     */
    @SuppressLint("MissingPermission", "WrongConstant")
    override fun startAudio(sampleRate: Int, channels: Int): ParcelFileDescriptor? {
        stopAudio()
        audioError = null
        val base = context ?: return null.also { audioError = "the shell service has no context" }
        return runCatching {
            val mask = if (channels == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(mask)
                .build()
            val chunk = sampleRate / 50 * channels * 2
            val minimum = AudioRecord.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
            val r = ownIdentity {
                AudioRecord.Builder()
                    // Recorded as the shell, whose uid holds the right to record the phone's output.
                    .setContext(ShellContext(base))
                    .setAudioSource(REMOTE_SUBMIX)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(maxOf(minimum, chunk * 8))
                    .build()
            }
            check(r.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord didn't initialize" }
            ownIdentity { r.startRecording() }
            record = r
            val (read, write) = ParcelFileDescriptor.createPipe()
            Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                val buffer = ByteArray(chunk)
                ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                    runCatching {
                        while (record === r) {
                            val n = r.read(buffer, 0, buffer.size)
                            if (n < 0) break
                            if (n > 0) out.write(buffer, 0, n)
                        }
                    }
                }
                if (record === r) stopAudio()
            }, "gearslip-shell-audio").apply { isDaemon = true; start() }
            read
        }.getOrElse {
            System.err.println("gearslip shell: startAudio failed: $it")
            // The app's log can't see the shell's stderr: keep the reason for it to ask.
            audioError = it.toString()
            stopAudio()
            null
        }
    }

    @Volatile private var audioError: String? = null

    override fun audioError(): String? = audioError

    override fun stopAudio() {
        val r = record ?: return
        record = null
        runCatching { r.stop() }
        r.release()
    }

    @Volatile private var guidance: AudioRecord? = null
    @Volatile private var guidancePolicy: Any? = null
    @Volatile private var guidanceError: String? = null

    override fun guidanceError(): String? = guidanceError

    /**
     * Navigation voice on its own, the way Android Auto takes it: an audio policy whose one mix
     * matches the navigation-guidance usage and loops it back to be recorded instead of played.
     * Only a caller with MODIFY_AUDIO_ROUTING may register one, which the shell holds. Every
     * class involved is a system API, so it's all reached by reflection. Matching sound leaves
     * the phone's speaker while the policy is registered; anything else plays as before.
     */
    @SuppressLint("MissingPermission", "PrivateApi", "WrongConstant")
    override fun startGuidance(sampleRate: Int, channels: Int): ParcelFileDescriptor? {
        stopGuidance()
        guidanceError = null
        val base = context ?: return null.also { guidanceError = "the shell service has no context" }
        return runCatching {
            val shell = ShellContext(base)
            val mask = if (channels == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(mask)
                .build()
            val navigation = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).build()

            val ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule")
            val ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
            val ruleBuilder = ruleBuilderClass.getConstructor().newInstance()
            ruleBuilderClass.getMethod("addRule", AudioAttributes::class.java, Int::class.javaPrimitiveType)
                .invoke(ruleBuilder, navigation, ruleClass.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null))
            val rule = ruleBuilderClass.getMethod("build").invoke(ruleBuilder)

            val mixClass = Class.forName("android.media.audiopolicy.AudioMix")
            val mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
            val mixBuilder = mixBuilderClass.getConstructor(ruleClass).newInstance(rule)
            mixBuilderClass.getMethod("setFormat", AudioFormat::class.java).invoke(mixBuilder, format)
            mixBuilderClass.getMethod("setRouteFlags", Int::class.javaPrimitiveType)
                .invoke(mixBuilder, mixClass.getField("ROUTE_FLAG_LOOP_BACK").getInt(null))
            val mix = mixBuilderClass.getMethod("build").invoke(mixBuilder)

            val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
            val policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
            val policyBuilder = policyBuilderClass.getConstructor(Context::class.java).newInstance(shell)
            policyBuilderClass.getMethod("addMix", mixClass).invoke(policyBuilder, mix)
            val policy = policyBuilderClass.getMethod("build").invoke(policyBuilder)

            val audio = shell.getSystemService(AudioManager::class.java)
            val result = AudioManager::class.java.getMethod("registerAudioPolicy", policyClass).invoke(audio, policy) as Int
            check(result == 0) { "registerAudioPolicy returned $result" }
            guidancePolicy = policy

            val r = ownIdentity { guidanceRecord(shell, mixClass, mix, policyClass, policy, format, sampleRate, mask) }
            check(r.state == AudioRecord.STATE_INITIALIZED) { "the navigation AudioRecord didn't initialize" }
            ownIdentity { r.startRecording() }
            guidance = r
            val chunk = sampleRate / 50 * channels * 2
            val (read, write) = ParcelFileDescriptor.createPipe()
            Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                val buffer = ByteArray(chunk)
                ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                    runCatching {
                        while (guidance === r) {
                            val n = r.read(buffer, 0, buffer.size)
                            if (n < 0) break
                            if (n > 0) out.write(buffer, 0, n)
                        }
                    }
                }
                if (guidance === r) stopGuidance()
            }, "gearslip-shell-guidance").apply { isDaemon = true; start() }
            read
        }.getOrElse {
            val cause = (it as? java.lang.reflect.InvocationTargetException)?.targetException ?: it
            System.err.println("gearslip shell: startGuidance failed: $cause")
            guidanceError = cause.toString()
            stopGuidance()
            null
        }
    }

    /**
     * The recorder for the mix, made the way AudioPolicy.createAudioRecordSink makes it, but with
     * the shell's own context, as the music recorder needs (an app_process has no application for
     * the default attribution). Falls back to createAudioRecordSink if a hidden method is missing.
     */
    @SuppressLint("MissingPermission", "WrongConstant")
    private fun guidanceRecord(
        shell: Context,
        mixClass: Class<*>,
        mix: Any?,
        policyClass: Class<*>,
        policy: Any?,
        format: AudioFormat,
        sampleRate: Int,
        mask: Int,
    ): AudioRecord = runCatching {
        val address = mixClass.getMethod("getRegistration").invoke(mix) as String
        val attributes = AudioAttributes.Builder()
        AudioAttributes.Builder::class.java.getMethod("setInternalCapturePreset", Int::class.javaPrimitiveType)
            .invoke(attributes, REMOTE_SUBMIX)
        val addTag = AudioAttributes.Builder::class.java.getMethod("addTag", String::class.java)
        addTag.invoke(attributes, "addr=$address")
        addTag.invoke(attributes, "fixedVolume")
        val builder = AudioRecord.Builder()
            .setContext(shell)
            .setAudioFormat(format)
            .setBufferSizeInBytes(AudioRecord.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT) * 2)
        AudioRecord.Builder::class.java.getMethod("setAudioAttributes", AudioAttributes::class.java)
            .invoke(builder, attributes.build())
        builder.build()
    }.getOrElse {
        System.err.println("gearslip shell: own navigation recorder failed ($it), using the policy's")
        policyClass.getMethod("createAudioRecordSink", mixClass).invoke(policy, mix) as AudioRecord
    }

    override fun stopGuidance() {
        guidance?.let { r ->
            guidance = null
            runCatching { r.stop() }
            r.release()
        }
        guidancePolicy?.let { policy ->
            guidancePolicy = null
            // Unregistered, the navigation voice plays on the phone again.
            runCatching {
                val audio = (context ?: return@runCatching).getSystemService(AudioManager::class.java)
                AudioManager::class.java.getMethod("unregisterAudioPolicy", policy.javaClass).invoke(audio, policy)
            }.onFailure { System.err.println("gearslip shell: unregisterAudioPolicy failed: $it") }
        }
    }

    private fun inject(event: InputEvent, displayId: Int) {
        runCatching {
            InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType).invoke(event, displayId)
            val input = inputManager
            input.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
                .invoke(input, event, INJECT_ASYNC)
        }.onFailure { System.err.println("gearslip shell: inject failed: $it") }
    }

    /** InputManagerGlobal from Android 14, InputManager before it. */
    private val inputManager: Any by lazy {
        runCatching { Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null)!! }
            .getOrElse { Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)!! }
    }

    private fun exec(command: String): Pair<Int, String> {
        val process = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().readText()
        return process.waitFor() to out
    }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /**
     * Runs [block] as this process rather than as the app that called into it. Gearslip's request
     * reaches here over Binder, and a recorder made inside it was attributed to the app's uid with
     * the shell's package, which AudioFlinger refuses. A shell service never noticed, since the
     * shell is the uid it claims. A service Shizuku started as root did (Pixel 8 Pro, Android 17).
     */
    private inline fun <T> ownIdentity(block: () -> T): T {
        val token = android.os.Binder.clearCallingIdentity()
        try {
            return block()
        } finally {
            android.os.Binder.restoreCallingIdentity(token)
        }
    }

    /** Answers to the shell's package, which is what the shell user's uid belongs to. */
    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName() = SHELL
        override fun getOpPackageName() = SHELL
        override fun getAttributionSource(): AttributionSource =
            AttributionSource.Builder(SHELL_UID).setPackageName(SHELL).build()
        override fun getApplicationContext(): Context = this
    }

    private companion object {
        const val SHELL = "com.android.shell"
        const val SHELL_UID = 2000
        const val INJECT_ASYNC = 0

        /** MediaRecorder.AudioSource.REMOTE_SUBMIX, a system-only source. */
        const val REMOTE_SUBMIX = 8

        // DisplayManager's flags, several of them hidden: public, own content only, supports
        // touch, rotates with content, destroys its apps when released, trusted, its own display
        // group, always unlocked, and no touch feedback.
        const val DISPLAY_FLAGS = (1 shl 0) or (1 shl 3) or (1 shl 6) or (1 shl 7) or (1 shl 8) or
            (1 shl 10) or (1 shl 11) or (1 shl 12) or (1 shl 13)
    }
}

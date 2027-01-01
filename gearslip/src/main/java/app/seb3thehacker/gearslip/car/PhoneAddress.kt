package app.seb3thehacker.gearslip.car

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.shizuku.ShellBridge
import app.seb3thehacker.gearslip.shizuku.ShizukuSetup
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Finds the phone's own Bluetooth address, which Android keeps from apps but not from the shell.
 * With Shizuku running and allowed, Gearslip reads it unasked; otherwise the driver copies it
 * from About phone. The address is never logged: it identifies the phone.
 */
object PhoneAddress {
    private const val PLACEHOLDER = "02:00:00:00:00:00"
    private const val EMPTY = "00:00:00:00:00:00"
    private const val GIVE_UP_MS = 10_000L

    private val ADDRESS = Regex("""(?<![0-9A-Fa-f:-])[0-9A-Fa-f]{2}([:-][0-9A-Fa-f]{2}){5}(?![0-9A-Fa-f:-])""")
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var reading = false
    @Volatile private var failed = false

    /** The first Bluetooth address in [text], tidied up, or null. Android's placeholder doesn't count. */
    fun find(text: String): String? =
        ADDRESS.find(text)?.value?.uppercase()?.replace('-', ':')?.takeIf { it != PLACEHOLDER && it != EMPTY }

    /**
     * Reads the address through Shizuku when a car needs it, it isn't known, and Shizuku is ready.
     * True when it is on its way, so there's no need to ask the driver.
     */
    fun fillIfNeeded(
        context: Context,
        carNeedsIt: Boolean = CarSettings.carPlay || CarBluetooth.addressWanted.value != null,
    ): Boolean {
        if (!carNeedsIt || failed || CarBluetooth.typedAddress(context) != null) return false
        if (ShizukuSetup.state.value != ShizukuSetup.State.READY) return false
        read(context)
        return true
    }

    /** The driver asked for it: gets Shizuku's permission first if need be. */
    fun readWithShizuku(context: Context) {
        val app = context.applicationContext
        failed = false
        ShizukuSetup.whenAllowed { read(app) }
    }

    private fun read(context: Context) {
        val app = context.applicationContext
        if (reading) return
        reading = true
        val finished = AtomicBoolean()
        // ShellBridge counts its users, so this can't stop the shell while the car's sound uses it.
        ShellBridge.acquire(app)
        fun finish(found: String?) {
            if (!finished.compareAndSet(false, true)) return
            ShellBridge.release()
            main.post {
                reading = false
                failed = found == null
                if (found != null && CarBluetooth.typedAddress(app) == null) CarBluetooth.setTypedAddress(app, found)
                GearslipLog.i(if (found != null) "read the phone's Bluetooth address through Shizuku" else "Shizuku couldn't read the phone's Bluetooth address")
            }
        }
        ShellBridge.call { shell -> finish(runCatching { shell.bluetoothAddress() }.getOrNull()?.let(::find)) }
        main.postDelayed({ finish(null) }, GIVE_UP_MS)
    }
}

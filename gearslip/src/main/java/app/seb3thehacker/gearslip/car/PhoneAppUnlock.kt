package app.seb3thehacker.gearslip.car

import android.app.KeyguardManager
import android.content.Context

/**
 * Whether a phone app may open on the car screen. [NativePhoneAppScreen] shows it on a display
 * Android never locks, so it would open on a locked phone too, for anyone at the car's screen.
 * Phone apps open once the phone has been unlocked since the car connected, either as it
 * connected or as an app was opened. After that they open without asking until the next
 * connection, so the driver unlocks at most once a drive.
 */
object PhoneAppUnlock {

    @Volatile private var unlockedThisDrive = false

    /** A car connected: an unlock from before doesn't count for it. */
    fun carConnected(context: Context) = carConnected(locked(context))

    /** Whether a phone app may open now. An unlocked phone counts for the rest of the drive. */
    fun mayOpen(context: Context): Boolean = mayOpen(locked(context))

    internal fun carConnected(locked: Boolean) {
        unlockedThisDrive = !locked
    }

    internal fun mayOpen(locked: Boolean): Boolean {
        if (!locked) unlockedThisDrive = true
        return unlockedThisDrive
    }

    /** A phone with no secure lock, or one a trust agent keeps unlocked, counts as unlocked. */
    private fun locked(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false
}

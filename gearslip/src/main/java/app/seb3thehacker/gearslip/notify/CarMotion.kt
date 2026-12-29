package app.seb3thehacker.gearslip.notify

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.SystemClock

/**
 * Whether the car is moving, judged from the phone's GPS speed.
 *
 * Keeps notification popups off the screen while driving, and backs up the driving lock.
 * With no permission or no
 * recent fix it answers "not moving", so a missing signal never hides anything for good.
 */
object CarMotion {

    private const val MOVING_MS = 2.0f          // about 7 km/h
    private const val STALE_MS = 15_000L

    private var listener: LocationListener? = null
    private var speed = 0f
    private var fixAt = 0L

    /** Whether a recent fix says how fast we're going, fast or not. */
    val hasFix: Boolean
        get() = fixAt != 0L && SystemClock.elapsedRealtime() - fixAt < STALE_MS

    val moving: Boolean
        get() = hasFix && speed > MOVING_MS

    fun start(context: Context) {
        if (listener != null) return
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        val l = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                speed = if (location.hasSpeed()) location.speed else 0f
                fixAt = SystemClock.elapsedRealtime()
            }
        }
        listener = l
        runCatching { manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 0f, l) }
    }

    fun stop(context: Context) {
        listener?.let { l -> context.getSystemService(LocationManager::class.java)?.removeUpdates(l) }
        listener = null
    }
}

package app.seb3thehacker.gearslip.notify

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock

/**
 * Whether the car is moving, judged from the phone's GPS speed.
 *
 * Keeps notification popups off the screen while driving, and backs up the driving lock.
 * With no permission or no recent fix [moving] is false; check [hasFix] to tell that from
 * standing still.
 */
object CarMotion {

    private const val MOVING_MS = 2.0f          // about 7 km/h
    private const val MAX_ERROR_MS = 3.0f
    private const val STALE_MS = 15_000L

    private var listener: LocationListener? = null
    private var speed = 0f
    private var fixAt = 0L

    /** Whether a recent fix says how fast we're going, fast or not. */
    val hasFix: Boolean
        get() = fixAt != 0L && SystemClock.elapsedRealtime() - fixAt < STALE_MS

    val moving: Boolean
        get() = hasFix && speed > MOVING_MS

    /**
     * Whether a fix's speed says anything. With a poor signal, as in a garage or a tunnel, a phone
     * can report 0 give or take 20 m/s, which is no proof of standing still. A fast one always counts.
     */
    internal fun believable(speed: Float, error: Float?): Boolean = speed > MOVING_MS || error == null || error <= MAX_ERROR_MS

    fun permitted(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Safe to call again: it starts once the permission is there, even mid-drive. */
    @Synchronized
    fun start(context: Context) {
        if (listener != null || !permitted(context)) return
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        val l = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                // A fix with no speed says nothing about moving.
                if (!location.hasSpeed()) return
                val error = if (location.hasSpeedAccuracy()) location.speedAccuracyMetersPerSecond else null
                if (!believable(location.speed, error)) return
                speed = location.speed
                fixAt = SystemClock.elapsedRealtime()
            }
        }
        listener = l
        runCatching { manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2_000L, 0f, l, Looper.getMainLooper()) }
    }

    @Synchronized
    fun stop(context: Context) {
        listener?.let { l -> context.getSystemService(LocationManager::class.java)?.removeUpdates(l) }
        listener = null
        fixAt = 0L
    }
}

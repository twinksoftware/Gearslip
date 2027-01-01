package app.seb3thehacker.gearslip.car

import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import app.seb3thehacker.gearslip.AppSettings
import java.time.Instant
import java.util.Calendar
import java.util.Locale
import org.shredzone.commons.suncalc.SunPosition

/**
 * Whether it's night where the phone is, worked out from the sun's height with no network.
 * Night starts 15 minutes before sunset. Day starts 15 minutes after the morning golden hour
 * begins. A phone that has never had a location goes by the clock instead.
 */
object SunClock {

    private const val KEY_PLACE = "sun_place"
    private const val MARGIN_S = 15 * 60L

    /** The sun's centre at sunset, and where the morning golden hour begins, in degrees. */
    private const val SUNSET_DEG = -0.833
    private const val GOLDEN_DEG = -4.0

    fun isNight(context: Context?): Boolean {
        val place = context?.let(::place) ?: return nightByClock()
        return isNight(Instant.now(), place.first, place.second)
    }

    fun isNight(now: Instant, lat: Double, lon: Double): Boolean {
        fun height(at: Instant) = SunPosition.compute().on(at).at(lat, lon).execute().trueAltitude
        val rising = height(now.plusSeconds(600)) > height(now.minusSeconds(600))
        return if (rising) {
            height(now.minusSeconds(MARGIN_S)) < GOLDEN_DEG
        } else {
            height(now.plusSeconds(MARGIN_S)) < SUNSET_DEG
        }
    }

    private fun nightByClock(): Boolean {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return hour >= 20 || hour < 6
    }

    /**
     * The last known fix, kept to about 10 km for when there is none. Reads only while a car is
     * connected or previewed, takes only what the phone already has, and never asks for a new one.
     */
    // Without location permission the call throws, which runCatching takes.
    @SuppressLint("MissingPermission")
    private fun place(context: Context): Pair<Double, Double>? {
        val fix = context.getSystemService(LocationManager::class.java)?.takeIf { Weather.mayLocate }?.let { manager ->
            manager.allProviders
                .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }
        }
        if (fix != null) {
            val text = String.format(Locale.US, "%.1f,%.1f", fix.latitude, fix.longitude)
            if (text != AppSettings.getString(context, KEY_PLACE, "")) AppSettings.putString(context, KEY_PLACE, text)
            return fix.latitude to fix.longitude
        }
        val (lat, lon) = AppSettings.getString(context, KEY_PLACE, "").split(",")
            .mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 2 } ?: return null
        return lat to lon
    }
}

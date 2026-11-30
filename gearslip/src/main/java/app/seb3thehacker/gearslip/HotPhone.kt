package app.seb3thehacker.gearslip

import android.content.Context
import android.os.PowerManager
import androidx.car.app.CarToast

/**
 * Eases the video off when the phone gets hot. A phone in a dash mount, charging, in the sun, with
 * the encoder running, heats up, and once Android throttles it the picture stutters with no clue
 * why. Android reports how hot it is, so from Severe the bitrate drops to Light quality's share,
 * and from Critical lower still; the car screen says so once. Once the phone has cooled to Light
 * or below, the bitrate goes back. Resolution and frame rate stay as the drive started: changing
 * them means starting the video over.
 */
internal class HotPhone(
    private val context: Context,
    private val source: () -> VideoSource?,
) {
    private val log = GearslipLog.tagged("PROTO")
    private val power = context.getSystemService(PowerManager::class.java)
    private val listener = PowerManager.OnThermalStatusChangedListener(::onStatus)

    /** The most the bitrate may be while the phone is hot, null when it's cool enough. */
    @Volatile var cap: Int? = null
        private set

    /** Whether this drive ran hot at all, for the session report. */
    @Volatile var ranHot = false
        private set

    private var toldDriver = false

    fun start() {
        runCatching { power?.addThermalStatusListener(context.mainExecutor, listener) }
            .onFailure { log.w("phone heat: can't watch it - ${it.message}") }
    }

    fun stop() {
        runCatching { power?.removeThermalStatusListener(listener) }
    }

    /** A new video source started: apply the cap to it too. */
    fun apply() {
        val c = cap ?: return
        source()?.let { if (it.bitRate > c) it.setBitRate(c) }
    }

    private fun onStatus(status: Int) {
        val video = source() ?: return
        val full = video.fullBitRate
        val share = when {
            status >= PowerManager.THERMAL_STATUS_CRITICAL -> CRITICAL_SHARE
            status >= PowerManager.THERMAL_STATUS_SEVERE -> GearslipRunner.LIGHT_BIT_RATE_SHARE
            status <= PowerManager.THERMAL_STATUS_LIGHT -> null
            else -> return // Moderate: keep whatever is set, so it doesn't flap at the edge.
        }
        if (share == null) {
            if (cap == null) return
            cap = null
            video.setBitRate(full)
            log.i("phone heat: cooled down (status $status) - bitrate back to ${full / 1000} kbps")
            return
        }
        val newCap = (full * share).toInt()
        if (cap == newCap) return
        cap = newCap
        ranHot = true
        if (video.bitRate > newCap) video.setBitRate(newCap)
        log.w("phone heat: status $status - bitrate capped at ${newCap / 1000} kbps")
        if (!toldDriver) {
            toldDriver = true
            app.seb3thehacker.gearslip.car.CarToasts.show(this, context.getString(R.string.hot_phone_toast), CarToast.LENGTH_LONG)
        }
    }

    private companion object {
        const val CRITICAL_SHARE = 0.4f
    }
}

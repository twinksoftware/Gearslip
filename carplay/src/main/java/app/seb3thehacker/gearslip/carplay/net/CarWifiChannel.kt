package app.seb3thehacker.gearslip.carplay.net

/**
 * Picks the car's 5 GHz access point when it has one.
 *
 * A 2023 Bolt sends the same name on 2412 and 5745 MHz and names the 5 GHz channel over Bluetooth.
 * Left alone, a Pixel 6 joined on 2.4 GHz in 9 of 11 sessions on 2026-12-28, and the music stuttered
 * in the last of them: that band is slower, and Bluetooth uses it too.
 */
internal object CarWifiChannel {
    data class AccessPoint(
        val ssid: String,
        val bssid: String,
        val mhz: Int,
    )

    /** The frequency to ask for, or null when the car named no 5 GHz channel. */
    fun preferredMhz(channel: Int?): Int? = if (channel != null && channel in 36..177) 5000 + 5 * channel else null

    /** The address of the car's access point at [mhz], or null when it hasn't been seen. */
    fun pick(
        seen: List<AccessPoint>,
        ssid: String,
        mhz: Int,
    ): String? = seen.firstOrNull { it.ssid == ssid && it.mhz == mhz && it.bssid.isNotEmpty() }?.bssid
}

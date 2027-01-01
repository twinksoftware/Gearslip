package app.seb3thehacker.gearslip.carplay.util

import android.bluetooth.BluetoothManager
import android.content.Context
import android.provider.Settings

/**
 * The phone's own Bluetooth address and name, which wireless CarPlay needs.
 *
 * Android hands apps a placeholder (02:00:00:00:00:00) instead of the real address, and the head
 * unit checks the address in 0x4300 and in the `_carplay-ctrl._tcp` TXT record against the phone
 * it's talking to over RFCOMM; with the placeholder it silently stops answering. So the address
 * comes from the app ([addressProvider], the one the driver typed in Gearslip), and only then from
 * the secure setting, which a few phones still let apps read.
 *
 * Changed from CarDeck: no Shizuku shell query.
 */
object DeviceIdentity {
    const val PLACEHOLDER_MAC = "02:00:00:00:00:00"

    private val MAC_REGEX = Regex("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}")

    /** Set by the app: the phone's real Bluetooth address, or null when it isn't known. */
    @Volatile
    var addressProvider: ((Context) -> String?)? = null

    @Volatile
    private var cachedMac: String? = null

    /** The real Bluetooth address (upper case, colons), or [PLACEHOLDER_MAC] when it's unknown. */
    @Suppress("UNUSED_PARAMETER")
    fun bluetoothMac(
        context: Context,
        forceRetry: Boolean = false,
    ): String {
        cachedMac?.let { return it }
        val resolved = fromApp(context) ?: fromSettings(context) ?: return PLACEHOLDER_MAC
        cachedMac = resolved
        return resolved
    }

    /** The address once [bluetoothMac] has found it, or null. */
    fun cachedBluetoothMac(): String? = cachedMac

    /** Forgets the cached address, so one the driver just changed is used. */
    fun reset() {
        cachedMac = null
    }

    /** The name sent in 0x4E09 DeviceInformationUpdate: the phone's Bluetooth name, as an iPhone does. */
    fun deviceName(context: Context): String =
        try {
            context
                .getSystemService(BluetoothManager::class.java)
                ?.adapter
                ?.name
                ?.takeIf { it.isNotBlank() }
                ?: "Phone"
        } catch (_: Exception) {
            "Phone"
        }

    private fun fromApp(context: Context): String? =
        runCatching { addressProvider?.invoke(context) }
            .getOrNull()
            ?.trim()
            ?.takeIf { MAC_REGEX.matches(it) && !it.equals(PLACEHOLDER_MAC, ignoreCase = true) }
            ?.uppercase()

    private fun fromSettings(context: Context): String? =
        try {
            Settings.Secure
                .getString(context.contentResolver, "bluetooth_address")
                ?.takeIf { MAC_REGEX.matches(it) && it != PLACEHOLDER_MAC }
                ?.uppercase()
        } catch (_: Exception) {
            null
        }
}

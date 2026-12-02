package app.seb3thehacker.gearslip.car

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * How the phone reaches the internet, for the clock pill: its Wi-Fi when that carries the phone's
 * traffic, else the mobile network. The car's own Wi-Fi never counts: Gearslip joins it without
 * internet, so Android never makes it the phone's default network.
 */
object PhoneSignal {

    enum class Kind { NONE, WIFI, CELL }

    /** [level] runs 0 to 4; [type] names the mobile network ("5G", "LTE"), when Android says. */
    data class Signal(val kind: Kind, val level: Int = 0, val type: String? = null)

    private val signalFlow = MutableStateFlow(Signal(Kind.NONE))
    val signal: StateFlow<Signal> = signalFlow

    @Volatile private var defaultCaps: NetworkCapabilities? = null
    @Volatile private var wifiRssi: Int? = null
    @Volatile private var cellLevel: Int? = null
    @Volatile private var cellType: String? = null

    private var connectivity: ConnectivityManager? = null
    private var wifi: WifiManager? = null
    private var telephony: TelephonyManager? = null
    private val callbacks = mutableListOf<Any>()

    private val defaultCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            defaultCaps = caps
            update()
        }

        override fun onLost(network: Network) {
            defaultCaps = null
            update()
        }
    }

    // A VPN's capabilities name the Wi-Fi under it but not its signal, so the signal comes from
    // the Wi-Fi network itself.
    private val wifiCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            wifiRssi = caps.signalStrength.takeIf { it != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED }
            update()
        }

        override fun onLost(network: Network) {
            wifiRssi = null
            update()
        }
    }

    private val strengthCallback = object : TelephonyCallback(), TelephonyCallback.SignalStrengthsListener {
        override fun onSignalStrengthsChanged(strength: SignalStrength) {
            cellLevel = strength.level
            update()
        }
    }

    private val displayCallback = object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
            cellType = typeName(info)
            update()
        }
    }

    fun start(context: Context) {
        if (connectivity != null) return
        val app = context.applicationContext
        val manager = app.getSystemService(ConnectivityManager::class.java) ?: return
        connectivity = manager
        wifi = app.getSystemService(WifiManager::class.java)
        runCatching { manager.registerDefaultNetworkCallback(defaultCallback) }
        val wifiRequest = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching { manager.registerNetworkCallback(wifiRequest, wifiCallback) }
        val phone = app.getSystemService(TelephonyManager::class.java)
        telephony = phone
        // Separate callbacks: one Android refuses doesn't take the other with it.
        for (callback in listOf(strengthCallback, displayCallback)) {
            runCatching { phone?.registerTelephonyCallback(app.mainExecutor, callback) }
                .onSuccess { callbacks += callback }
        }
    }

    fun stop() {
        val manager = connectivity ?: return
        runCatching { manager.unregisterNetworkCallback(defaultCallback) }
        runCatching { manager.unregisterNetworkCallback(wifiCallback) }
        callbacks.forEach { runCatching { telephony?.unregisterTelephonyCallback(it as TelephonyCallback) } }
        callbacks.clear()
        connectivity = null
        defaultCaps = null
        wifiRssi = null
        cellLevel = null
        cellType = null
        signalFlow.value = Signal(Kind.NONE)
    }

    private fun update() {
        val caps = defaultCaps
        signalFlow.value = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ->
                Signal(Kind.WIFI, wifiLevel(caps.signalStrength.takeIf { it != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED } ?: wifiRssi))
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true ->
                Signal(Kind.CELL, cellLevel ?: 0, cellType)
            else -> Signal(Kind.NONE, cellLevel ?: 0)
        }
    }

    private fun wifiLevel(rssi: Int?): Int {
        val manager = wifi ?: return 0
        if (rssi == null) return 0
        val max = manager.maxSignalLevel.coerceAtLeast(1)
        return manager.calculateSignalLevel(rssi) * 4 / max
    }

    private fun typeName(info: TelephonyDisplayInfo): String? = when (info.overrideNetworkType) {
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "5G"
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO,
        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA -> "LTE+"
        else -> when (info.networkType) {
            TelephonyManager.NETWORK_TYPE_NR -> "5G"
            TelephonyManager.NETWORK_TYPE_LTE, TelephonyManager.NETWORK_TYPE_IWLAN -> "LTE"
            TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_UMTS -> "3G"
            TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GPRS -> "2G"
            else -> null
        }
    }
}

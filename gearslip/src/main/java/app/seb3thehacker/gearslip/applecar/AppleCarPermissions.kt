package app.seb3thehacker.gearslip.applecar

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Bluetooth to reach the car, nearby Wi-Fi and location to join its network, local network to talk to it. */
object AppleCarPermissions {
    private val needed =
        buildList {
            add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
            if (Build.VERSION.SDK_INT >= 37) add("android.permission.ACCESS_LOCAL_NETWORK")
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    /** What to request. Android 12 and later ignore a request for precise location without approximate. */
    val ask: Array<String> = (needed + Manifest.permission.ACCESS_COARSE_LOCATION).toTypedArray()

    fun missing(context: Context): List<String> =
        needed.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    fun allowed(context: Context): Boolean = missing(context).isEmpty()
}

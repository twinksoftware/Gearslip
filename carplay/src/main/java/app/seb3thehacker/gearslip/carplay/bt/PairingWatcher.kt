package app.seb3thehacker.gearslip.carplay.bt

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock

/**
 * Reports a CarPlay car that has just been paired. A 2023 Bolt didn't call by itself after
 * pairing, and waited until the driver pressed Connect (2026-12-29).
 *
 * Runs beside a session too: the phone may be trying another device while the car is paired.
 */
class PairingWatcher(
    context: Context,
    private val log: (String) -> Unit,
    private val onPaired: (String) -> Unit,
) {
    private val context = context.applicationContext
    private val pairings = NewPairings(SystemClock::elapsedRealtime)
    private var watching = false

    private val receiver =
        object : BroadcastReceiver() {
            @SuppressLint("MissingPermission")
            override fun onReceive(
                receiverContext: Context,
                intent: Intent,
            ) {
                @Suppress("DEPRECATION")
                val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                if (intent.action == BluetoothDevice.ACTION_BOND_STATE_CHANGED) {
                    when (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)) {
                        BluetoothDevice.BOND_BONDED -> pairings.paired(device.address)
                        BluetoothDevice.BOND_NONE -> pairings.unpaired(device.address)
                        else -> return
                    }
                }
                val offersCarPlay =
                    runCatching { device.uuids?.any { it.uuid == Iap2BluetoothClient.ACCESSORY_IAP2_UUID } == true }
                        .getOrDefault(false)
                if (pairings.isNewCar(device.address, offersCarPlay)) {
                    log("BT: a CarPlay car was just paired")
                    onPaired(device.address)
                }
            }
        }

    @Synchronized
    fun open() {
        if (watching) return
        watching = true
        val events = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED).apply { addAction(BluetoothDevice.ACTION_UUID) }
        context.registerReceiver(receiver, events, Context.RECEIVER_EXPORTED)
    }

    @Synchronized
    fun close() {
        if (!watching) return
        watching = false
        runCatching { context.unregisterReceiver(receiver) }
    }
}

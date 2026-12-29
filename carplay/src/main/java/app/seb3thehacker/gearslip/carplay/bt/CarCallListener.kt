package app.seb3thehacker.gearslip.carplay.bt

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.SystemClock
import java.io.IOException

/**
 * Keeps the phone's iAP2 service on Bluetooth while no CarPlay session runs, as an iPhone does.
 *
 * A car set up for CarPlay looks for this service whenever the phone is near. When it isn't
 * there the car hangs up and tries again at once: a 2023 Bolt did so 49 times in 34 seconds
 * (2026-12-28), and the phone kept showing the car connecting and disconnecting.
 *
 * It also reports a CarPlay car that has just been paired: the Bolt didn't call by itself after
 * pairing, and waited until the driver pressed Connect (2026-12-29).
 *
 * A session publishes the service itself, so close this before starting one.
 */
class CarCallListener(
    context: Context,
    private val log: (String) -> Unit,
    private val onPaired: (String) -> Unit,
    private val onCall: (WaitingCall) -> Unit,
) {
    private val context = context.applicationContext
    private var wanted = false
    private var server: BluetoothServerSocket? = null

    /** Bluetooth switched off takes the service with it, so publish it again when it's back. */
    private val bluetoothState =
        object : BroadcastReceiver() {
            override fun onReceive(
                receiverContext: Context,
                intent: Intent,
            ) {
                when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                    BluetoothAdapter.STATE_ON -> publish()
                    BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> unpublish()
                }
            }
        }

    private val pairings = NewPairings(SystemClock::elapsedRealtime)

    private val pairing =
        object : BroadcastReceiver() {
            @SuppressLint("MissingPermission")
            override fun onReceive(
                receiverContext: Context,
                intent: Intent,
            ) {
                val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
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
        if (!wanted) {
            wanted = true
            context.registerReceiver(bluetoothState, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), Context.RECEIVER_EXPORTED)
            val pairingEvents = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED).apply { addAction(BluetoothDevice.ACTION_UUID) }
            context.registerReceiver(pairing, pairingEvents, Context.RECEIVER_EXPORTED)
        }
        publish()
    }

    @Synchronized
    fun close() {
        if (!wanted) return
        wanted = false
        runCatching { context.unregisterReceiver(bluetoothState) }
        runCatching { context.unregisterReceiver(pairing) }
        unpublish()
    }

    @Synchronized
    @SuppressLint("MissingPermission")
    private fun publish() {
        if (!wanted || server != null) return
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (!adapter.isEnabled) return
        val listener =
            try {
                adapter.listenUsingRfcommWithServiceRecord(Iap2BluetoothServer.SDP_NAME, Iap2BluetoothServer.IPHONE_IAP2_UUID)
            } catch (error: IOException) {
                log("BT: couldn't listen for a CarPlay car - ${error.message}")
                return
            }
        server = listener
        log("BT: listening for a CarPlay car to call")
        Thread({ acceptLoop(listener) }, "iap2-bt-calls").apply {
            isDaemon = true
            start()
        }
    }

    @Synchronized
    private fun unpublish() {
        server?.let { runCatching { it.close() } }
        server = null
    }

    private fun acceptLoop(listener: BluetoothServerSocket) {
        while (true) {
            val socket =
                try {
                    listener.accept()
                } catch (_: IOException) {
                    break
                }
            val call = WaitingCall(socket.remoteDevice.address, socket.inputStream, socket.outputStream) { socket.close() }
            onCall(call)
        }
        synchronized(this) {
            if (server === listener) server = null
        }
    }
}

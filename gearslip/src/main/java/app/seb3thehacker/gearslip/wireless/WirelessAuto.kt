package app.seb3thehacker.gearslip.wireless

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Handler
import android.os.Looper
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.GearslipActivity

/**
 * Starts wireless Android Auto by itself when a car Gearslip has connected to before comes up
 * over Bluetooth.
 *
 * Android only lets an app wake up and open its screen from the background for a device it
 * manages as a companion, so the first wireless connection to a car also asks Android to make
 * that car Gearslip's companion. Android shows its own one-time "Allow" for it; after that it
 * tells [CarPresenceService] whenever the car connects, and Gearslip connects to it.
 */
object WirelessAuto {

    /** Action on the activity's intent when the car came up on its own. */
    const val ACTION_CAR_NEARBY = "app.seb3thehacker.gearslip.CAR_NEARBY"
    const val EXTRA_ADDRESS = "address"
    private const val EXTRA_TOKEN = "token"
    private const val KEY_TOKEN = "intent_token"

    private const val PREFS = "gearslip_wireless_auto"
    /** Before the car's address. Older builds saved the bare address for a yes and a no alike. */
    private const val NO = "no:"

    private val log = GearslipLog.tagged("AAW")

    /** Set by the activity: shows Android's companion dialog, which only an activity can do. */
    @Volatile var showApproval: ((IntentSender, String) -> Unit)? = null

    /**
     * Called whenever Gearslip wants [device] to connect by itself from now on. Asks Android
     * unless the driver has said no to this car; a car already approved only has its presence
     * watched again, in case Android forgot. Only a no is remembered: forgetting the car in the
     * Bluetooth settings takes the approval with it, and the car is then asked about again.
     */
    @SuppressLint("MissingPermission")
    @Synchronized
    fun connectedByHand(context: Context, device: BluetoothDevice) {
        val manager = context.getSystemService(CompanionDeviceManager::class.java) ?: return
        val address = device.address
        if (isCompanion(manager, address)) {
            watch(context, address)
            return
        }
        if (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(NO + address, false)) {
            log.i("auto-connect: already asked about this car and it was declined; connect by hand")
            return
        }

        // The dialog for this car is still open.
        if (asking == address) return
        asking = address

        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(address).build())
            .setSingleDevice(true)
            .build()
        log.i("auto-connect: asking Android to let Gearslip watch for ${WirelessLink.name(device)}")
        @Suppress("DEPRECATION")
        manager.associate(request, object : CompanionDeviceManager.Callback() {
            @Deprecated("Deprecated in Java")
            override fun onDeviceFound(chooser: IntentSender) {
                showApproval?.invoke(chooser, address) ?: run {
                    asking = null
                    log.w("auto-connect: no screen to ask on")
                }
            }

            override fun onFailure(error: CharSequence?) {
                asking = null
                log.w("auto-connect: Android wouldn't ask ($error)")
            }
        }, Handler(Looper.getMainLooper()))
    }

    /** The car Android's dialog is asking about now, so it doesn't open twice. */
    @Volatile private var asking: String? = null

    /** Whether Android lets Gearslip watch for this car, and open by itself when it comes. */
    fun allowed(context: Context, address: String): Boolean {
        val manager = context.getSystemService(CompanionDeviceManager::class.java) ?: return false
        return isCompanion(manager, address)
    }

    /** True when the driver said no to this car connecting by itself, and it still can't. */
    fun declinedEarlier(context: Context, device: BluetoothDevice): Boolean {
        val manager = context.getSystemService(CompanionDeviceManager::class.java) ?: return false
        return !isCompanion(manager, device.address) &&
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(NO + device.address, false)
    }

    /** Forgets the earlier no and shows Android's dialog for [device] again. */
    fun askAgain(context: Context, device: BluetoothDevice) {
        log.i("auto-connect: asking again about ${WirelessLink.name(device)}")
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(NO + device.address).apply()
        asking = null
        connectedByHand(context, device)
    }

    /** The driver allowed it in Android's dialog. */
    fun approved(context: Context, address: String) {
        log.i("auto-connect: allowed")
        answered(context, address, no = false)
        watch(context, address)
    }

    /** The driver said no in Android's dialog: this car isn't asked about again. */
    fun declined(context: Context, address: String) {
        log.w("auto-connect: declined in Android's dialog")
        answered(context, address, no = true)
    }

    private fun answered(context: Context, address: String, no: Boolean) {
        asking = null
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(NO + address, no).apply()
    }

    @SuppressLint("MissingPermission")
    private fun watch(context: Context, address: String) {
        val manager = context.getSystemService(CompanionDeviceManager::class.java) ?: return
        @Suppress("DEPRECATION")
        runCatching { manager.startObservingDevicePresence(address) }
            .onFailure { log.w("auto-connect: couldn't watch for the car (${it.message})") }
    }

    @Suppress("DEPRECATION")
    private fun isCompanion(manager: CompanionDeviceManager, address: String): Boolean =
        runCatching { manager.associations.any { it.equals(address, ignoreCase = true) } }.getOrDefault(false)

    private const val KEY_LIVE_CAR = "live_car"
    private const val KEY_LIVE_SINCE = "live_car_seen"
    /** A drive noted longer ago than this is a day-old one whose process died with the car gone. */
    private const val LIVE_FOR_MS = 10 * 60_000L

    @Volatile private var appContext: Context? = null
    /** The car of the drive this process started last, to note again: see [driveStillRunning]. */
    @Volatile private var liveCar: String? = null

    /**
     * A wireless drive with [address] is starting. Noted until it ends, so a process that dies
     * mid-drive can tell, when it comes back, that the car wants it.
     */
    fun driveStarted(context: Context, address: String) {
        appContext = context.applicationContext
        liveCar = address
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LIVE_CAR, address).putLong(KEY_LIVE_SINCE, System.currentTimeMillis()).apply()
    }

    /**
     * Keeps a running drive noted as fresh: see [restartedMidDrive]. Noted again if it was erased:
     * a new session ends the one before it, which reports the drive over just as this one starts.
     */
    fun driveStillRunning() {
        val context = appContext ?: return
        val address = liveCar ?: return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LIVE_CAR, address).putLong(KEY_LIVE_SINCE, System.currentTimeMillis()).apply()
    }

    /** The drive ended while Gearslip was there to see it: nothing to come back to. */
    fun driveEnded() {
        val context = appContext ?: return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_LIVE_CAR).remove(KEY_LIVE_SINCE).apply()
    }

    /**
     * [CarPresenceService] came up. Android restarts it after Gearslip's process dies while the
     * car is still here, but says the car appeared only when its Bluetooth connects, so a crash
     * or an update mid-drive left the car waiting until its Bluetooth came and went. A drive
     * still noted as running means the last process died in it: connect again now.
     * Android also creates the service for the first time when a car's Bluetooth connects late,
     * after this process noted a start-up of its own: that drive is this process's, not a dead one's.
     */
    fun restartedMidDrive(context: Context) {
        if (appContext != null) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val address = prefs.getString(KEY_LIVE_CAR, null) ?: return
        val since = System.currentTimeMillis() - prefs.getLong(KEY_LIVE_SINCE, 0L)
        prefs.edit().remove(KEY_LIVE_CAR).remove(KEY_LIVE_SINCE).apply()
        if (since !in 0..LIVE_FOR_MS) return
        log.i("auto-connect: Gearslip ended in the middle of a drive and the car is still here - connecting again")
        carAppeared(context, address)
    }

    /**
     * Known only to Gearslip. Its activity is exported, so any app can send it an intent that names
     * a car to connect to; only one that carries this is Gearslip's own. Saved, because a
     * notification can be tapped after the process that posted it has ended.
     */
    @Synchronized
    private fun token(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_TOKEN, null)
            ?: java.util.UUID.randomUUID().toString().also { prefs.edit().putString(KEY_TOKEN, it).commit() }
    }

    /** Marks an intent to the activity as Gearslip's own. */
    fun sign(context: Context, intent: Intent): Intent = intent.putExtra(EXTRA_TOKEN, token(context))

    /** Whether [intent] went through [sign], and isn't one another app made up. */
    fun isOurs(context: Context, intent: Intent): Boolean = intent.getStringExtra(EXTRA_TOKEN) == token(context)

    /** From [CarPresenceService]: the car is here, so bring Gearslip up to connect to it. */
    fun carAppeared(context: Context, address: String) {
        log.i("auto-connect: a car Gearslip knows connected over Bluetooth")
        runCatching {
            context.startActivity(
                sign(context, Intent(context, GearslipActivity::class.java))
                    .setAction(ACTION_CAR_NEARBY)
                    .putExtra(EXTRA_ADDRESS, address)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { log.w("auto-connect: couldn't open Gearslip (${it.message})") }
    }
}

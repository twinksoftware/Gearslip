package app.seb3thehacker.gearslip.car

import androidx.annotation.StringRes
import app.seb3thehacker.gearslip.R
import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.car.app.CarToast
import app.seb3thehacker.gearslip.AppSettings
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.Protobuf
import app.seb3thehacker.gearslip.ServiceDiscovery
import app.seb3thehacker.gearslip.Wire
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest

/**
 * Pairs the phone with the car over Bluetooth the first time they meet, so calls (and music, when
 * the driver chose Bluetooth audio) reach the car's speakers. Android Auto does this on its own;
 * Gearslip asks first, on the car screen.
 *
 * The car names its Bluetooth address in its service list. When the driver taps Pair, Gearslip
 * opens the car's Bluetooth channel and sends what Android Auto sends:
 *
 *   -> CHANNEL_OPEN_REQUEST                 <- CHANNEL_OPEN_RESPONSE
 *   -> PairingRequest { phone_address, method }
 *   <- PairingResponse { status, already_paired }
 *
 * then starts pairing from the phone. Two things Android Auto has that Gearslip can't: the
 * phone's own Bluetooth address (apps get a placeholder), and confirming the pairing code without
 * asking. So a car may turn the request down, and the phone always shows its pairing dialog. The
 * channel stays closed unless the driver taps Pair: every new channel is a risk to cars that work.
 *
 * The one exception is a driver who typed the phone's real address into Settings. A VW MIB2 drops
 * an already paired phone's Bluetooth when it connects over USB, because nothing tells it the two
 * are the same phone (issue #28). With the address, Gearslip opens the channel on every connection
 * and sends the same request, which is how Android Auto says so.
 */
object CarBluetooth {

    enum class Prompt { NONE, ASK, PAIRING }

    private val _prompt = MutableStateFlow(Prompt.NONE)
    val prompt: StateFlow<Prompt> = _prompt

    private val log = GearslipLog.tagged("bluetooth")
    private val main = Handler(Looper.getMainLooper())
    /** Tags the timers one pairing sets, so a session's end clears them before the next one pairs. */
    private val pairTimers = Any()
    private var appContext: Context? = null

    /** This session's car: its channel, how to open and write to it, and who hears its answers. */
    private class Car(
        val service: ServiceDiscovery.BluetoothService,
        val open: () -> Unit,
        val send: (messageId: Int, body: ByteArray) -> Unit,
        val answered: () -> Unit,
    )

    @Volatile private var car: Car? = null
    @Volatile private var bondStarted = false
    /** From the Pair tap until it succeeds or fails, whether or not the card still shows. */
    @Volatile private var pairing = false
    /** Already paired: the channel is open only to tell the car which phone this is. */
    @Volatile private var announcing = false
    private var receiver: BroadcastReceiver? = null

    /**
     * The car's Bluetooth address, when it named a real one in its service list. Some head units
     * name something that isn't an address at all; that counts as none, so checks that look for
     * the car's own connection fall back to any connection instead of never finding it.
     */
    val carAddress: String? get() = car?.service?.carAddress?.uppercase()?.takeIf { BluetoothAdapter.checkBluetoothAddress(it) }

    /** The car's Bluetooth channel once the driver has asked to pair, -1 otherwise. */
    val channelId: Int get() = car?.takeIf { pairing || announcing }?.service?.serviceId ?: -1

    fun init(context: Context) {
        appContext = context.applicationContext
        _addressWanted.value = AppSettings.getString(context, KEY_ADDRESS_ASK, "").ifEmpty { null }
        _addressKnown.value = typedAddress(context) != null
    }

    private val _addressKnown = MutableStateFlow(false)

    /** Whether Gearslip has the phone's own address, for screens that ask for it. */
    val addressKnown: StateFlow<Boolean> = _addressKnown

    private val _addressWanted = MutableStateFlow<String?>(null)

    /**
     * A car paired over Bluetooth connected while Gearslip didn't know the phone's address: the
     * car's name, for the phone's home screen to ask for it. Null when there's nothing to ask.
     * Issue #18: a 2021 Bolt hung up 25 seconds in until it was told which phone this is.
     */
    val addressWanted: StateFlow<String?> = _addressWanted

    /** Debug builds: shows the phone's card as if a car had just asked. */
    fun askForAddressNow(context: Context) {
        AppSettings.putString(context, KEY_ADDRESS_ASK, "Test car")
        _addressWanted.value = "Test car"
    }

    /** The phone's card was answered or turned away: it doesn't come back for this car. */
    fun addressAsked(context: Context) {
        AppSettings.putString(context, KEY_ADDRESS_ASK, "")
        _addressWanted.value = null
    }

    /**
     * Once per car: it waits on the phone, and the car screen says so once. A car that keeps its
     * screen isn't asked again on every drive: plenty of cars just wait for a tap on their icon.
     */
    @SuppressLint("MissingPermission")
    private fun askForAddress(device: BluetoothDevice, carAddress: String) {
        val context = appContext ?: return
        val asked = AppSettings.getString(context, KEY_ADDRESS_ASKED, "").split(",").filter { it.isNotEmpty() }
        if (hash(carAddress) in asked) return
        if (PhoneAddress.fillIfNeeded(context, carNeedsIt = true)) return
        AppSettings.putString(context, KEY_ADDRESS_ASKED, (asked + hash(carAddress)).distinct().joinToString(","))
        val name = runCatching { device.alias ?: device.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.bt_address_your_car)
        AppSettings.putString(context, KEY_ADDRESS_ASK, name)
        _addressWanted.value = name
        log.i("paired, but the phone's address isn't known: asking on the phone")
        main.post { CarToasts.show(this, context.getString(R.string.bt_address_car_note), CarToast.LENGTH_LONG) }
    }

    /**
     * Called once the car lists its services. Asks on the car screen only if there's pairing to do.
     * [answered] runs when the car answers a pairing request or the pairing finishes.
     */
    // [device] is null without BLUETOOTH_CONNECT.
    @SuppressLint("MissingPermission")
    fun onCarConnected(
        service: ServiceDiscovery.BluetoothService,
        open: () -> Unit,
        send: (messageId: Int, body: ByteArray) -> Unit,
        answered: () -> Unit = {},
    ) {
        car = Car(service, open, send, answered)
        bondStarted = false
        announcing = false
        log.i("the car offers Bluetooth pairing, methods=${service.pairingMethods}")
        val device = device() ?: return
        when {
            device.bondState == BluetoothDevice.BOND_BONDED && typedAddress() != null -> {
                log.i("already paired with this car - telling it which phone this is")
                announcing = true
                open()
            }
            device.bondState == BluetoothDevice.BOND_BONDED -> {
                log.i("already paired with this car")
                askForAddress(device, service.carAddress)
            }
            declined(service.carAddress) -> log.i("not paired, and the driver said not now for this car")
            else -> _prompt.value = Prompt.ASK
        }
    }

    /**
     * Opens the car's Bluetooth channel though there's no pairing to do, as a real phone does on
     * every connection. Issue #18: a 2021 Bolt hangs up about 20 seconds in, and this is one of
     * the two channels it offers that Gearslip never opened. Without an address the driver typed,
     * it only opens the channel: a made-up address could set the car pairing with the wrong phone.
     */
    fun announce(why: String) {
        val c = car ?: return
        if (pairing || announcing) return
        announcing = true
        log.i("-> ChannelOpenRequest on channel ${c.service.serviceId} ($why)")
        c.open()
    }

    /**
     * The car is keeping its own screen: do what Android Auto does on every connection, and tell
     * it over Bluetooth which phone this is. Every Honda on file keeps its screen (a 2017 Pilot, a
     * 2017 and a 2020 Civic; issues #43 and #57), and in each log the car's Bluetooth channel was
     * never opened. Honda starts Android Auto with what its manuals call auto pairing, which runs
     * on that channel, and a 2021 Bolt kept hanging up until it heard the phone's address (#18).
     *
     * - Paired, with the address typed in: the car already heard it at connect.
     * - Paired, no address: open the channel, and ask for the address on the phone again.
     * - Not paired: the Pair card waits on the car's screen, which this car won't give up, so
     *   pair as if the driver had tapped it. Android's pairing dialog still asks on the phone.
     *
     * True when the car was sent something it may answer.
     */
    // [device] is null without BLUETOOTH_CONNECT.
    @SuppressLint("MissingPermission")
    fun onScreenWithheld(): Boolean {
        val c = car ?: return false
        if (pairing || announcing) return false
        val device = device() ?: return false
        return when {
            device.bondState == BluetoothDevice.BOND_BONDED -> {
                askForAddress(device, c.service.carAddress)
                announce("the car is keeping its screen")
                sayIfNotConnected(device)
                true
            }
            device.bondState != BluetoothDevice.BOND_NONE -> false
            declined(c.service.carAddress) -> false
            else -> {
                log.i("the car is keeping its screen and isn't paired with this phone - pairing, as Android Auto does")
                main.post { pair() }
                true
            }
        }
    }

    /**
     * Paired, but the phone's Bluetooth isn't connected to the car. A 2017 Pilot, a 2020 CR-V and
     * a 2021 CX-5 (issues #57, #162, #68) kept their own screen until the driver connected it by
     * hand, then showed Gearslip at once. Android doesn't let an app connect it, so Home says so.
     */
    @SuppressLint("MissingPermission")
    private fun sayIfNotConnected(device: BluetoothDevice) {
        val context = appContext ?: return
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        val address = device.address.uppercase()
        val asked = adapter.getProfileProxy(context, object : android.bluetooth.BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: android.bluetooth.BluetoothProfile) {
                val connected = runCatching { proxy.connectedDevices }.getOrDefault(emptyList())
                    .any { it.address.uppercase() == address }
                adapter.closeProfileProxy(profile, proxy)
                if (connected || car == null) return
                val name = runCatching { device.alias ?: device.name }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.bt_address_your_car)
                log.i("the car is keeping its screen, and its Bluetooth isn't connected to the phone")
                if (app.seb3thehacker.gearslip.SessionStatus.state.value.phase == app.seb3thehacker.gearslip.SessionStatus.Phase.CONNECTING) {
                    app.seb3thehacker.gearslip.SessionStatus.connecting(
                        "Connect the phone's Bluetooth to $name. Some cars only show Gearslip once it is connected.",
                    )
                }
            }

            override fun onServiceDisconnected(profile: Int) {}
        }, android.bluetooth.BluetoothProfile.HEADSET)
        if (!asked) log.i("can't check the car's Bluetooth connection")
    }

    fun onCarDisconnected() {
        car = null
        pairing = false
        announcing = false
        main.removeCallbacksAndMessages(pairTimers)
        main.post {
            stopWatching()
            _prompt.value = Prompt.NONE
        }
    }

    /** The driver tapped Pair. */
    fun pair() {
        val c = car ?: return
        val device = device() ?: return
        main.removeCallbacksAndMessages(pairTimers)
        pairing = true
        _prompt.value = Prompt.PAIRING
        watchBonding(device)
        c.open()
        log.i("-> ChannelOpenRequest on channel ${c.service.serviceId}")
        // If the car never answers on its channel, pair from the phone anyway.
        main.postDelayed({ startBond("the car didn't answer the pairing request") }, pairTimers, CAR_REPLY_WAIT_MS)
        main.postDelayed({
            if (pairing) finish(R.string.bt_pair_unfinished)
        }, pairTimers, GIVE_UP_MS)
    }

    /** The driver tapped Not now: this car isn't asked about again. */
    fun notNow() {
        car?.service?.carAddress?.let { address ->
            val context = appContext ?: return@let
            val list = AppSettings.getString(context, KEY_DECLINED, "").split(",").filter { it.isNotEmpty() }
            AppSettings.putString(context, KEY_DECLINED, (list + hash(address)).distinct().joinToString(","))
        }
        _prompt.value = Prompt.NONE
    }

    /** Hides the pairing card. The phone's own dialog carries on. */
    fun hide() {
        _prompt.value = Prompt.NONE
    }

    fun onMessage(messageId: Int, body: ByteArray) {
        val c = car ?: return
        when (messageId) {
            MSG_CHANNEL_OPEN_RESPONSE -> {
                val status = Protobuf.readInt32Field(body, 1) ?: 0
                log.i("<- ChannelOpenResponse: status=$status")
                if (status != 0) {
                    if (announcing) log.i("the car wouldn't open its Bluetooth channel")
                    else main.post { startBond("the car wouldn't open its Bluetooth channel") }
                    return
                }
                if (announcing && typedAddress() == null) {
                    log.i("Bluetooth channel open; no address typed in Settings, so no PairingRequest")
                    return
                }
                val method = c.service.pairingMethods.firstOrNull { it == METHOD_NUMERIC_COMPARISON }
                    ?: c.service.pairingMethods.firstOrNull() ?: METHOD_NUMERIC_COMPARISON
                c.send(
                    MSG_PAIRING_REQUEST,
                    Protobuf.stringField(1, phoneAddress()) + Protobuf.varintField(2, method.toLong()),
                )
                log.i("-> PairingRequest(method=$method)")
            }
            MSG_PAIRING_RESPONSE -> {
                val fields = Wire.fields(body)
                log.i("<- PairingResponse status=${Wire.varint(fields, 1)} already_paired=${Wire.varint(fields, 2) == 1L}")
                c.answered()
                if (!pairing) return
                // Some cars start pairing themselves once they answer; give them a moment first.
                main.postDelayed({ startBond("the car answered") }, pairTimers, CAR_BOND_WAIT_MS)
            }
            // Carries the pairing code. Android shows it to the driver, so it stays out of the log.
            MSG_AUTHENTICATION_DATA -> log.i("<- AuthenticationData (${body.size} bytes)")
            else -> log.i("<- unhandled message id=$messageId (${body.size} bytes)")
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBond(why: String) {
        if (bondStarted || !pairing) return
        val device = device() ?: return
        if (device.bondState != BluetoothDevice.BOND_NONE) return
        bondStarted = true
        val started = runCatching { device.createBond() }.getOrDefault(false)
        log.i("pairing from the phone ($why): ${if (started) "started" else "refused"}")
        if (!started) finish(R.string.bt_pair_not_started)
    }

    private fun watchBonding(device: BluetoothDevice) {
        val context = appContext ?: return
        stopWatching()
        val r = object : BroadcastReceiver() {
            @Suppress("DEPRECATION")
            override fun onReceive(context: Context, intent: Intent) {
                val changed = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                if (changed.address != device.address) return
                val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                val previous = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_NONE)
                log.i("bond state $previous -> $state")
                when {
                    state == BluetoothDevice.BOND_BONDING -> bondStarted = true
                    state == BluetoothDevice.BOND_BONDED -> {
                        finish(R.string.bt_paired)
                        car?.answered?.invoke()
                    }
                    previous == BluetoothDevice.BOND_BONDING -> finish(R.string.bt_pair_unfinished)
                }
            }
        }
        context.registerReceiver(r, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED), Context.RECEIVER_EXPORTED)
        receiver = r
    }

    private fun finish(@StringRes message: Int) {
        pairing = false
        stopWatching()
        main.removeCallbacksAndMessages(null)
        _prompt.value = Prompt.NONE
        CarToasts.show(this, appContext?.getString(message) ?: return, CarToast.LENGTH_LONG)
    }

    private fun stopWatching() {
        val r = receiver ?: return
        receiver = null
        runCatching { appContext?.unregisterReceiver(r) }
    }

    /** The car as a Bluetooth device, or null (and logged) when Gearslip can't reach Bluetooth. */
    private fun device(): BluetoothDevice? {
        val context = appContext ?: run {
            log.w("can't check pairing: Bluetooth isn't set up yet")
            return null
        }
        // Upper case: Android rejects an address with lower-case letters as not one.
        val address = car?.service?.carAddress?.uppercase() ?: return null
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            log.i("can't check pairing: the Bluetooth permission isn't granted")
            return null
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            log.i("can't check pairing: Bluetooth is off")
            return null
        }
        if (!BluetoothAdapter.checkBluetoothAddress(address)) {
            log.w("the car sent an address that isn't one")
            return null
        }
        return adapter.getRemoteDevice(address)
    }

    /**
     * Apps get 02:00:00:00:00:00 here, not the real address, so the one the driver typed in wins.
     * Sent either way, as the field is required. Never logged: it identifies the phone.
     */
    @SuppressLint("MissingPermission", "HardwareIds")
    private fun phoneAddress(): String =
        typedAddress()
            ?: runCatching { appContext?.getSystemService(BluetoothManager::class.java)?.adapter?.address }.getOrNull()
            ?: "02:00:00:00:00:00"

    private fun typedAddress(): String? = appContext?.let { typedAddress(it) }

    /** The phone's own address as the driver typed it in Settings, or null. */
    fun typedAddress(context: Context): String? =
        AppSettings.getString(context, KEY_PHONE_ADDRESS, "").takeIf { BluetoothAdapter.checkBluetoothAddress(it) }

    /** Saves [address] after tidying it up; false when it isn't one. Empty clears it. */
    fun setTypedAddress(context: Context, address: String): Boolean {
        val tidy = address.trim().uppercase().replace('-', ':')
        if (tidy.isNotEmpty() && !BluetoothAdapter.checkBluetoothAddress(tidy)) return false
        AppSettings.putString(context, KEY_PHONE_ADDRESS, tidy)
        _addressKnown.value = tidy.isNotEmpty()
        if (tidy.isNotEmpty()) addressAsked(context)
        return true
    }

    private fun declined(address: String): Boolean {
        val context = appContext ?: return false
        return hash(address) in AppSettings.getString(context, KEY_DECLINED, "").split(",")
    }

    /** Settings keep a short hash, not the car's address. */
    private fun hash(address: String): String =
        MessageDigest.getInstance("SHA-256").digest(address.uppercase().toByteArray())
            .take(8).joinToString("") { "%02x".format(it) }

    private const val KEY_DECLINED = "bluetooth_pair_declined"
    /** The car's name while the phone's card asks for the address; empty when it doesn't. */
    private const val KEY_ADDRESS_ASK = "bluetooth_address_ask"
    /** Hashes of the cars already asked about, so each asks once. */
    private const val KEY_ADDRESS_ASKED = "bluetooth_address_asked"
    private const val KEY_PHONE_ADDRESS = "phone_bluetooth_address"
    private const val CAR_REPLY_WAIT_MS = 5_000L
    private const val CAR_BOND_WAIT_MS = 3_000L
    private const val GIVE_UP_MS = 90_000L
    private const val METHOD_NUMERIC_COMPARISON = 2
    private const val MSG_CHANNEL_OPEN_RESPONSE = 8
    private const val MSG_PAIRING_REQUEST = 32769
    private const val MSG_PAIRING_RESPONSE = 32770
    private const val MSG_AUTHENTICATION_DATA = 32771
}

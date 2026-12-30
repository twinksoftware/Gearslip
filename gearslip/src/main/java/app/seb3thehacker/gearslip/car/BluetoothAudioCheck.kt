package app.seb3thehacker.gearslip.car

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import app.seb3thehacker.gearslip.R
import android.os.Handler
import android.os.Looper
import app.seb3thehacker.gearslip.GearslipLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * With Bluetooth audio chosen, music only reaches the car if the phone is connected to it over
 * Bluetooth. Twenty seconds after the car shows Gearslip, long enough for a car to connect on its
 * own, this checks. If the phone isn't connected, the car and the phone's Home screen both say so,
 * until it connects or the drive ends.
 *
 * When the car named its Bluetooth address, only that device counts. Otherwise any audio
 * connection does, since there's no telling which device is the car.
 *
 * Many cars switch Bluetooth music off while Android Auto runs and want it over Android Auto
 * instead (a Skoda, a VW, an Audi, a Bolt). If the phone's Bluetooth audio to the car was up when
 * the car showed Gearslip and drops after, that's what happened: this car's music goes through
 * Gearslip from now on, and the car screen says so.
 */
object BluetoothAudioCheck {

    private val _missing = MutableStateFlow(false)
    /** True while Bluetooth audio is chosen and the phone isn't connected to the car for it. */
    val missing: StateFlow<Boolean> = _missing

    private val _carDismissed = MutableStateFlow(false)
    /** The driver tapped OK on the car's card; it stays away for the rest of this drive. */
    val carDismissed: StateFlow<Boolean> = _carDismissed

    private val log = GearslipLog.tagged("bluetooth")
    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var armed = false
    private var receiver: BroadcastReceiver? = null
    /** Whether Bluetooth audio to the car was up when the car showed Gearslip; null until known. */
    private var connectedAtStart: Boolean? = null

    /** When this session started, on the uptime clock; 0 between sessions. */
    private var sessionStartedAt = 0L
    /** The devices the phone played Bluetooth audio to as the session started. */
    private var connectedAtSession: Set<String> = emptySet()
    /** Each device's last Bluetooth audio drop, on the uptime clock, by address. */
    private val drops = mutableMapOf<String, Long>()
    private var dropWatcher: BroadcastReceiver? = null

    /**
     * Called before any car connects, and again by the car screen; only the first call counts.
     * From then on it notes every Bluetooth audio drop, since a car can drop it before
     * the session gets far enough to ask (a Honda, a Pioneer).
     */
    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        watchDrops(context.applicationContext)
    }

    private fun watchDrops(context: Context) {
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                val before = intent.getIntExtra(BluetoothProfile.EXTRA_PREVIOUS_STATE, -1)
                if (state != BluetoothProfile.STATE_DISCONNECTED) return
                if (before != BluetoothProfile.STATE_CONNECTED && before != BluetoothProfile.STATE_DISCONNECTING) return
                @Suppress("DEPRECATION")
                val device = intent.getParcelableExtra<android.bluetooth.BluetoothDevice>(android.bluetooth.BluetoothDevice.EXTRA_DEVICE)
                    ?: return
                val now = android.os.SystemClock.elapsedRealtime()
                val into = "%.1f".format((now - sessionStartedAt) / 1000.0)
                // Calls ride their own Bluetooth link, which a car can keep after dropping music.
                if (intent.action == BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED) {
                    if (sessionStartedAt != 0L) log.i("Bluetooth calls to a device dropped, ${into}s into the session")
                    return
                }
                drops[device.address.uppercase()] = now
                if (sessionStartedAt != 0L) {
                    log.i("Bluetooth audio to a device dropped, ${into}s into the session")
                }
            }
        }
        runCatching {
            val filter = IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED).apply {
                addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            }
            context.registerReceiver(r, filter, null, main, Context.RECEIVER_EXPORTED)
            dropWatcher = r
        }
    }

    /** The car opened a session: note which devices Bluetooth audio goes to, before the car can drop it. */
    fun onSessionStarting() = main.post {
        sessionStartedAt = android.os.SystemClock.elapsedRealtime()
        connectedAtSession = emptySet()
        connectedDevices { connectedAtSession = it.orEmpty() }
    }

    /**
     * Whether Bluetooth audio to [car] was up as the session started: connected then, or dropped
     * a moment before. A car drops it as it gets ready for Android Auto, which can be before
     * Gearslip hears from it.
     */
    private fun wasUpAtSession(car: String?): Boolean {
        if (car == null || sessionStartedAt == 0L) return false
        val key = car.uppercase()
        if (key in connectedAtSession) return true
        val dropped = drops[key] ?: return false
        return dropped >= sessionStartedAt - DROP_LOOKBACK_MS
    }

    /** Whether Bluetooth audio to the car was up when the car first answered, before its screen. */
    private var connectedEarly: Boolean? = null

    /**
     * The car answered, a moment before it shows Gearslip. A Citroen drops Bluetooth music 0.4s
     * after it hands over its screen, before the check in [onProjecting] gets an answer, so the
     * drop went unseen and its music stayed silent (issue #108). Looking here as well catches it.
     */
    fun onCarFound() = main.post {
        if (armed) return@post
        audioToCar { connectedEarly = it }
    }

    /** The car shows Gearslip. Called again whenever the video restarts, so it arms once per drive. */
    fun onProjecting() = main.post {
        if (armed) return@post
        armed = true
        connectedAtStart = connectedEarly
        audioToCar { if (it != null) connectedAtStart = it || connectedEarly == true }
        logCalls("as the car shows Gearslip")
        main.postDelayed(::start, WAIT_MS)
    }

    /**
     * Call audio never goes through Gearslip, only over the car's Bluetooth call link, so a log
     * should say whether that link is up. Only the state is logged, never a name or address.
     */
    private fun logCalls(moment: String) = connectedDevices(BluetoothProfile.HEADSET) { connected ->
        if (connected == null) return@connectedDevices
        val car = CarBluetooth.carAddress?.uppercase()
        val up = if (car != null) car in connected else connected.isNotEmpty()
        log.i("Bluetooth calls: ${if (up) "connected" else "not connected"} to the car $moment")
    }

    fun onCarDisconnected() = main.post {
        armed = false
        connectedAtStart = null
        connectedEarly = null
        sessionStartedAt = 0L
        connectedAtSession = emptySet()
        main.removeCallbacksAndMessages(null)
        stopWatching()
        _missing.value = false
        _carDismissed.value = false
    }

    fun dismissOnCar() {
        _carDismissed.value = true
    }

    /** "Don't show again" on the car: turns the warning off in Settings, for every car. */
    fun neverAgain() {
        CarSettings.setBluetoothWarning(false)
        log.i("Bluetooth audio warning turned off")
        _carDismissed.value = true
        _missing.value = false
    }

    /** Whether the car has a music channel, so the warning can offer to play through Gearslip. */
    val canPlayThroughGearslip: Boolean get() = app.seb3thehacker.gearslip.audio.CarAudio.sinkOffered

    /**
     * The driver tapped "Play through Gearslip" on the warning: this car's music goes through
     * Gearslip from now on, as when Gearslip sees the car drop Bluetooth music by itself. With
     * no address to remember the car by, the audio setting itself changes.
     */
    fun playThroughGearslip() {
        val car = CarBluetooth.carAddress
        if (car != null) CarSettings.rememberAudioCar(car) else CarSettings.setPipeAudio(true)
        log.i("Bluetooth audio: the driver chose to play through Gearslip" + if (car != null) " in this car" else "")
        _carDismissed.value = true
        set(false, "audio goes through Gearslip")
        app.seb3thehacker.gearslip.audio.CarAudio.request()
    }

    private fun start() {
        if (!armed) return
        check()
        logCalls("${WAIT_MS / 1000}s later")
        // Connecting later clears the warning, and losing the connection brings it back.
        val context = appContext ?: return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                main.postDelayed(::check, SETTLE_MS)
            }
        }
        context.registerReceiver(
            r,
            IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED).apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            },
            Context.RECEIVER_EXPORTED,
        )
        receiver = r
    }

    @SuppressLint("MissingPermission")
    private fun check() {
        if (!armed) return
        val context = appContext ?: return
        if (CarSettings.pipesNow) {
            set(false, "audio goes through Gearslip")
            return
        }
        audioToCar { ok ->
            if (ok == null) return@audioToCar
            // A drop Gearslip can't answer by taking the music (no usable car address, no music
            // channel) still gets the warning.
            val dropped = connectedAtStart == true || wasUpAtSession(CarBluetooth.carAddress)
            if (!ok && dropped && switchToGearslip()) return@audioToCar
            if (!CarSettings.bluetoothWarning.value) {
                set(false, "the warning is turned off")
                return@audioToCar
            }
            set(!ok, if (ok) "connected to the car" else "not connected to the car")
        }
    }

    /**
     * The car dropped Bluetooth music once Gearslip was up: send this car's music through
     * Gearslip. False when it can't, and nothing was changed.
     */
    private fun switchToGearslip(): Boolean {
        val car = CarBluetooth.carAddress ?: return false
        val context = appContext ?: return false
        if (!app.seb3thehacker.gearslip.audio.CarAudio.sinkOffered) return false
        log.i("Bluetooth audio: the car turned it off with Gearslip running, so this car's music goes through Gearslip")
        CarSettings.rememberAudioCar(car)
        set(false, "audio goes through Gearslip")
        app.seb3thehacker.gearslip.audio.CarAudio.request()
        CarToasts.show(this, context.getString(R.string.car_audio_switched), androidx.car.app.CarToast.LENGTH_LONG)
        return true
    }

    /**
     * Whether the phone's Bluetooth audio is connected to the car, on the main thread: null when
     * that can't be told (no permission). Bluetooth switched off counts as not connected.
     */
    private fun audioToCar(result: (Boolean?) -> Unit) = connectedDevices { connected ->
        if (connected == null) return@connectedDevices result(null)
        val car = CarBluetooth.carAddress?.uppercase()
        result(if (car != null) car in connected else connected.isNotEmpty())
    }

    /**
     * The addresses the phone plays Bluetooth audio to, upper case, on the main thread: null when
     * that can't be told (no permission). Bluetooth switched off gives none.
     */
    @SuppressLint("MissingPermission")
    private fun connectedDevices(profile: Int = BluetoothProfile.A2DP, result: (Set<String>?) -> Unit) {
        val context = appContext ?: return result(null)
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            log.i("can't check the audio connection: the Bluetooth permission isn't granted")
            return result(null)
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return result(null)
        if (!adapter.isEnabled) return result(emptySet())
        val asked = adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                val connected = runCatching { proxy.connectedDevices }.getOrDefault(emptyList())
                adapter.closeProfileProxy(profile, proxy)
                val addresses = connected.map { it.address.uppercase() }.toSet()
                main.post { result(addresses) }
            }

            override fun onServiceDisconnected(profile: Int) {}
        }, profile)
        if (!asked) result(null)
    }

    private fun set(missing: Boolean, why: String) {
        if (!armed || _missing.value == missing) return
        _missing.value = missing
        log.i("Bluetooth audio: $why")
    }

    private fun stopWatching() {
        val r = receiver ?: return
        receiver = null
        runCatching { appContext?.unregisterReceiver(r) }
    }

    private const val WAIT_MS = 20_000L
    private const val SETTLE_MS = 1_000L
    /** A drop this long before the session started still counts as the car's doing. */
    private const val DROP_LOOKBACK_MS = 30_000L
}

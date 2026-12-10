package app.seb3thehacker.gearslip.applecar

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import android.view.Surface
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.Projection
import app.seb3thehacker.gearslip.SessionStatus
import app.seb3thehacker.gearslip.TouchPoint
import app.seb3thehacker.gearslip.car.CarBluetooth
import app.seb3thehacker.gearslip.carplay.CarPlaySession
import app.seb3thehacker.gearslip.carplay.bt.TargetDevicePrefs
import app.seb3thehacker.gearslip.carplay.util.DeviceIdentity

/**
 * Gearslip on a car that only speaks CarPlay (beta, debug builds): the phone takes the
 * iPhone's place over Bluetooth and the car's Wi-Fi, and the car shows Gearslip's own car screen,
 * drawn the same way as for Android Auto.
 *
 * One session at a time, owned here rather than by an activity, like [app.seb3thehacker.gearslip.wireless.WirelessLink].
 * The activity that draws the car screen sets [projection] while it's alive.
 */
object AppleCarLink {
    private val log = GearslipLog.tagged("APPLE")

    @Volatile
    private var session: CarPlaySession? = null

    /** Draws the car screen and takes its touches; set by GearslipActivity while it exists. */
    @Volatile
    var projection: Projection? = null

    /** Called when a session starts, so the activity can end an Android Auto one first. */
    @Volatile
    var onStarting: (() -> Unit)? = null

    val active: Boolean get() = session != null

    /** Connects to [device], a car paired in Android's Bluetooth settings. */
    fun start(
        context: Context,
        device: BluetoothDevice,
        name: String,
    ) {
        stop("a new connection replaces it")
        onStarting?.invoke()
        val app = context.applicationContext
        // Android hides the phone's real address from apps, and the car checks it.
        DeviceIdentity.reset()
        DeviceIdentity.addressProvider = { CarBluetooth.typedAddress(it) }
        if (CarBluetooth.typedAddress(app) == null) {
            log.w("the phone's Bluetooth address hasn't been entered - the car will likely ignore the phone")
        }
        log.i("connecting to a CarPlay car")
        SessionStatus.setRoute(SessionStatus.Route.CARPLAY_WIFI)
        SessionStatus.connecting("Connecting to $name over Bluetooth")
        val listener =
            object : CarPlaySession.Listener {
                override fun log(line: String) = log.i(line)

                override fun onPhase(
                    phase: CarPlaySession.Phase,
                    detail: String,
                ) {
                    when (phase) {
                        CarPlaySession.Phase.BLUETOOTH,
                        CarPlaySession.Phase.WIFI,
                        CarPlaySession.Phase.PAIRING,
                        -> SessionStatus.connecting(detail)
                        CarPlaySession.Phase.PROJECTING -> SessionStatus.projecting()
                        CarPlaySession.Phase.FAILED -> SessionStatus.failed("CarPlay connection failed", detail)
                        CarPlaySession.Phase.ENDED -> SessionStatus.disconnected()
                    }
                }

                override fun onScreen(
                    surface: Surface,
                    width: Int,
                    height: Int,
                    frameRate: Int,
                ) {
                    val target = projection
                    if (target == null) {
                        log.w("the car's screen is ready but nothing is there to draw it")
                        return
                    }
                    target.onSurfaceReady(surface, width, height, densityFor(width, height), frameRate)
                }

                override fun onTouch(
                    action: Int,
                    actionIndex: Int,
                    points: List<CarPlaySession.Finger>,
                ) {
                    val target = projection
                    if (target == null) {
                        log.w("a touch from the car, but nothing is there to take it")
                        return
                    }
                    target.onTouch(action, actionIndex, points.map { TouchPoint(it.id, it.x, it.y) })
                }

                override fun onMediaKey(keyCode: Int) {
                    val audio = app.getSystemService(AudioManager::class.java) ?: return
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                }

                override fun onScreenStopped() {
                    projection?.onProjectionStopped()
                }
            }
        val created = CarPlaySession(app, TargetDevicePrefs.Target(device.address, name), listener)
        session = created
        created.start()
    }

    /** Ends the session, if there is one; [why] goes to the log. */
    fun stop(why: String) {
        val current = session ?: return
        session = null
        log.i("stopping: $why")
        current.stop()
    }

    /**
     * CarPlay doesn't say how dense the car's screen is. 160 dpi suits the common 800x480 screen,
     * so scale from its height; the driver's own density setting still wins (CarEnvironment).
     */
    private fun densityFor(
        width: Int,
        height: Int,
    ): Int = (160 * minOf(width, height) / 480).coerceIn(120, 320)
}

package app.seb3thehacker.gearslip.applecar

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import android.view.Surface
import app.seb3thehacker.gearslip.AppSettings
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.Projection
import app.seb3thehacker.gearslip.ServiceDiscovery
import app.seb3thehacker.gearslip.SessionStatus
import app.seb3thehacker.gearslip.TouchPoint
import app.seb3thehacker.gearslip.audio.CarAudio
import app.seb3thehacker.gearslip.car.CarBluetooth
import app.seb3thehacker.gearslip.car.CarKeys
import app.seb3thehacker.gearslip.car.CarServices
import app.seb3thehacker.gearslip.car.CarSettings
import app.seb3thehacker.gearslip.SessionReport
import app.seb3thehacker.gearslip.carplay.CarPlaySession
import app.seb3thehacker.gearslip.car.DrivingState
import app.seb3thehacker.gearslip.carplay.CarReadings
import app.seb3thehacker.gearslip.carplay.NowPlayingInfo
import app.seb3thehacker.gearslip.carplay.audio.AudioSender
import app.seb3thehacker.gearslip.carplay.bt.AdapterMode
import app.seb3thehacker.gearslip.carplay.bt.CarCallListener
import app.seb3thehacker.gearslip.carplay.bt.PairingWatcher
import app.seb3thehacker.gearslip.carplay.bt.TargetDevicePrefs
import app.seb3thehacker.gearslip.carplay.bt.WaitingCall
import app.seb3thehacker.gearslip.carplay.util.DeviceIdentity
import app.seb3thehacker.gearslip.speech.MicKeepAlive
import app.seb3thehacker.gearslip.wireless.WirelessAuto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Gearslip on a car that only speaks CarPlay (beta): the phone takes the
 * iPhone's place over Bluetooth and the car's Wi-Fi, and the car shows Gearslip's own car screen,
 * drawn the same way as for Android Auto.
 *
 * One session at a time, owned here rather than by an activity, like [app.seb3thehacker.gearslip.wireless.WirelessLink].
 * The activity that draws the car screen sets [projection] while it's alive.
 *
 * Sound goes through [CarAudio], the same capture Android Auto uses: the car's audio stream is
 * just another place for it to go.
 */
object AppleCarLink {
    private val log = GearslipLog.tagged("APPLE")

    @Volatile
    private var session: CarPlaySession? = null

    /** The address [session] connects to. Never log it. */
    @Volatile
    private var target: String? = null

    /** Draws the car screen and takes its touches; set by GearslipActivity while it exists. */
    @Volatile
    var projection: Projection? = null

    /** Called when a session starts, so the activity can end an Android Auto one first. */
    @Volatile
    var onStarting: (() -> Unit)? = null

    val active: Boolean get() = session != null

    /** A CarPlay screen is up whose touches are one finger at most: see [app.seb3thehacker.gearslip.car.oneFingerZoom]. */
    @Volatile
    var oneFingerScreen = false
        private set

    /** A CarPlay car called while no session ran; connects to the car at this address if it should. */
    @Volatile
    var onCarCalling: ((String) -> Unit)? = null

    /** The car's screen is up: the activity asks once whether this car may connect by itself. */
    @Volatile
    var onProjecting: ((BluetoothDevice) -> Unit)? = null

    private val knownCarFlow = MutableStateFlow<String?>(null)

    /** The address of the CarPlay car that last showed Gearslip, or null before the first. Never log it. */
    val knownCar: StateFlow<String?> = knownCarFlow

    private val carReadingsFlow = MutableStateFlow(CarReadings())

    /** What the CarPlay car says about itself; empty with no car. Never log the position. */
    val carReadings: StateFlow<CarReadings> = carReadingsFlow

    fun init(context: Context) {
        knownCarFlow.value = AppSettings.getString(context, KEY_KNOWN_CAR, "").ifEmpty { null }
    }

    /**
     * Listens for the car when Android started Gearslip without its screen, as after it closed the
     * app or the phone restarted. With the screen up, the activity has already done all this.
     */
    fun listenInBackground(context: Context) {
        if (onCarCalling != null) return
        val app = context.applicationContext
        CarSettings.init(app)
        if (!CarSettings.carPlay) return
        GearslipLog.init(app)
        CarBluetooth.init(app)
        listenForCar(app)
    }

    private var listener: CarCallListener? = null
    private var pairings: PairingWatcher? = null

    @Volatile
    private var waiting: WaitingCall? = null

    /** The driver pressed Disconnect, so the car's calls are held until they connect again or it leaves. */
    @Volatile
    private var quiet = false

    @Volatile
    private var quietSeenAt = 0L

    /**
     * Listens for a CarPlay car's call while CarPlay is chosen and no session runs, and stops
     * otherwise. Without it the car connects and hangs up about once a second.
     */
    @Synchronized
    fun listenForCar(context: Context) {
        val app = context.applicationContext
        val wanted = CarSettings.carPlay && AppSettings.gearslipEnabled(app)
        if (wanted) {
            (pairings ?: PairingWatcher(app, { log.i(it) }) { onPaired(app, it) }.also { pairings = it }).open()
        } else {
            pairings?.close()
        }
        if (active || !wanted) {
            listener?.close()
            listener = null
            if (!active) waiting?.close()
            return
        }
        val current = listener ?: CarCallListener(app, { log.i(it) }) { onCall(app, it) }.also { listener = it }
        current.open()
    }

    private fun onCall(
        app: Context,
        call: WaitingCall,
    ) {
        waiting?.close()
        waiting = call
        call.listen {
            if (waiting === call) waiting = null
            quietSeenAt = SystemClock.elapsedRealtime()
        }
        // A car that hangs up and calls again soon is still the one the driver disconnected from.
        if (quiet && SystemClock.elapsedRealtime() - quietSeenAt > SAME_VISIT_MS) quiet = false
        when {
            quiet -> log.i("the car is calling, but Disconnect was pressed - holding its call")
            !AppSettings.wirelessAutoConnect(app) -> log.i("the car is calling, but wireless auto-connect is off - holding its call")
            else -> {
                log.i("a CarPlay car is calling")
                connectTo(app, call.address)
            }
        }
    }

    /** A CarPlay car was just paired, so connect to it without waiting for a tap on Connect. */
    private fun onPaired(
        app: Context,
        address: String,
    ) {
        // The driver may have picked another device first, before the car was paired.
        val current = session
        if (current != null) {
            if (current.isProjecting || target.equals(address, ignoreCase = true)) return
            stop("the car just paired takes over")
        }
        // Pairing again is the driver asking for the car, whatever they disconnected before.
        quiet = false
        if (AppSettings.wirelessAutoConnect(app)) {
            connectTo(app, address)
        } else {
            log.i("a CarPlay car was paired, but wireless auto-connect is off")
        }
    }

    private fun connectTo(
        app: Context,
        address: String,
    ) {
        val answer = onCarCalling
        when {
            answer != null -> answer(address)
            WirelessAuto.allowed(app, address) -> WirelessAuto.carAppeared(app, address)
            // Android would quietly refuse to open Gearslip for a car it doesn't manage yet.
            else -> CarCallNotice.show(app, address, needsPermission = !AppleCarPermissions.allowed(app))
        }
    }

    /** The driver pressed Disconnect: the car's next calls don't start a session. */
    fun disconnectedByHand() {
        quiet = true
        quietSeenAt = SystemClock.elapsedRealtime()
    }

    /**
     * True while the driver's Disconnect still holds, so the car's Bluetooth coming back doesn't
     * undo it. It holds until they connect again or the car has been gone for [SAME_VISIT_MS].
     */
    fun heldByDisconnect(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (quiet && now - quietSeenAt > SAME_VISIT_MS) quiet = false
        if (quiet) quietSeenAt = now
        return quiet
    }

    /** Connects to [device], a car paired in Android's Bluetooth settings. */
    fun start(
        context: Context,
        device: BluetoothDevice,
        name: String,
    ) {
        stop("a new connection replaces it")
        onStarting?.invoke()
        val app = context.applicationContext
        appContext = app
        // Android hides the phone's real address from apps, and the car checks it.
        DeviceIdentity.reset()
        DeviceIdentity.addressProvider = { CarBluetooth.typedAddress(it) }
        if (CarBluetooth.typedAddress(app) == null) {
            log.w("the phone's Bluetooth address hasn't been entered - the car will likely ignore the phone")
        }
        log.i("connecting to a CarPlay car")
        CarCallNotice.clear(app)
        SessionReport.beginCarPlay()
        SessionStatus.setRoute(SessionStatus.Route.CARPLAY_WIFI)
        SessionStatus.connecting("Connecting to $name over Bluetooth")
        // Now, while Gearslip is most likely on screen: see MicKeepAlive.
        MicKeepAlive.hold(app)
        var current: CarPlaySession? = null
        var screen = ""
        var dpi = 0
        val listener =
            object : CarPlaySession.Listener {
                override fun log(line: String) = log.i(line)

                override fun onPhase(
                    phase: CarPlaySession.Phase,
                    detail: String,
                ) {
                    // A session that was replaced or stopped has no say over the microphone.
                    if (session === current) {
                        when (phase) {
                            CarPlaySession.Phase.PROJECTING -> MicKeepAlive.hold(app)
                            CarPlaySession.Phase.FAILED, CarPlaySession.Phase.ENDED -> MicKeepAlive.releaseSoon(app)
                            else -> Unit
                        }
                    }
                    // Nor over the report, which may be about the next connection by now.
                    if (session === current) {
                        when (phase) {
                            CarPlaySession.Phase.WIFI -> SessionReport.carPlayReached(SessionReport.Stage.WIFI)
                            CarPlaySession.Phase.PAIRING -> SessionReport.carPlayReached(SessionReport.Stage.PAIRING)
                            CarPlaySession.Phase.PROJECTING -> SessionReport.carPlayConnected(headUnitOf(current), screen, dpi)
                            CarPlaySession.Phase.FAILED -> {
                                headUnitOf(current)?.let { SessionReport.headUnitInfo = it }
                                SessionReport.carPlayFailed(detail, "Wi-Fi")
                            }
                            // The car ended the drive. The session waits for the car to come back.
                            CarPlaySession.Phase.ENDED -> SessionReport.print()
                            CarPlaySession.Phase.BLUETOOTH -> Unit
                        }
                    }
                    when (phase) {
                        CarPlaySession.Phase.BLUETOOTH,
                        CarPlaySession.Phase.WIFI,
                        CarPlaySession.Phase.PAIRING,
                        -> SessionStatus.connecting(detail)
                        CarPlaySession.Phase.PROJECTING -> {
                            AppSettings.putString(app, KEY_KNOWN_CAR, device.address)
                            knownCarFlow.value = device.address
                            SessionStatus.projecting()
                            onProjecting?.invoke(device)
                        }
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
                    screen = "${width}x$height"
                    dpi = densityFor(width, height)
                    val target = projection
                    if (target == null) {
                        log.w("the car's screen is ready but nothing is there to draw it")
                        return
                    }
                    target.onSurfaceReady(surface, width, height, dpi, frameRate)
                }

                override fun onOneFingerScreen(oneFinger: Boolean) {
                    oneFingerScreen = oneFinger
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
                    // As on Android Auto, the app Gearslip plays from gets the button. With none,
                    // Android picks whichever app played last.
                    if (CarServices.mediaOrNull()?.now?.value?.hasTrack == true && CarKeys.onKey(keyCode, down = true, longPress = false)) return
                    val audio = app.getSystemService(AudioManager::class.java) ?: return
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                    audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                }

                override fun onVoiceButton() {
                    CarKeys.onKey(KeyEvent.KEYCODE_VOICE_ASSIST, down = true, longPress = false)
                }

                override fun onCarReadings(readings: CarReadings) {
                    carReadingsFlow.value = readings
                }

                override fun onCarSpeed(metersPerSecond: Double) =
                    DrivingState.onCarPlaySpeed(metersPerSecond.toFloat())

                override fun onKnobTurn(steps: Int) = CarKeys.onRotate(steps)

                override fun onKnobKey(
                    keyCode: Int,
                    down: Boolean,
                ) {
                    CarKeys.onKey(keyCode, down, longPress = false)
                }

                override fun onSignInFailed(reason: String) = SessionReport.carPlayFailed(reason, "Bluetooth sign-in")

                override fun onSilentCar() = SessionStatus.stillConnecting(SessionStatus.Link.CARPLAY_SILENT)

                override fun onScreenStopped() {
                    oneFingerScreen = false
                    projection?.onProjectionStopped()
                }

                override fun onAudio(sender: AudioSender) {
                    val link = SpeakerLink(sender)
                    speakers = link
                    CarAudio.attach(link)
                }

                override fun onAudioStopped(sender: AudioSender) {
                    val link = speakers?.takeIf { it.sender === sender } ?: return
                    speakers = null
                    CarAudio.detach(link)
                }
            }
        val created = CarPlaySession(app, TargetDevicePrefs.Target(device.address, name), listener)
        current = created
        val call =
            synchronized(this) {
                session = created
                target = device.address
                quiet = false
                // The session publishes the phone's service itself.
                this.listener?.close()
                this.listener = null
                waiting.also { waiting = null }
            }
        // A stale line is hung up, and the car calls again on a fresh one. A dongle doesn't: hung
        // up after 29 s it stayed away until Bluetooth went off and on, so its line is used.
        val keepsLine = AdapterMode.looksLikeAdapter(name)
        val ours = call?.takeIf { it.open && (!it.stale || keepsLine) && it.address.equals(device.address, ignoreCase = true) }
        if (call != null) log.i("the car's held call: ${call.heldSeconds} s old, open=${call.open}, used=${ours != null}")
        if (ours == null) call?.close()
        created.start(ours)
        startStatus(created)
    }

    /**
     * What the car says its head unit is, or null if it hasn't. Never the car's Bluetooth name,
     * which people change to their own.
     */
    private fun headUnitOf(session: CarPlaySession?): ServiceDiscovery.HeadUnitInfo? {
        val make = session?.headUnitMake.orEmpty()
        val model = session?.headUnitModel.orEmpty()
        if (make.isEmpty() && model.isEmpty()) return null
        val name = if (model.startsWith(make, ignoreCase = true)) model else "$make $model".trim()
        return ServiceDiscovery.HeadUnitInfo(name, "", "", make, model)
    }

    /**
     * Keeps the car told of the song and of a running route, read twice a second as
     * [app.seb3thehacker.gearslip.media.CarMediaStatus] does for Android Auto. The session sends
     * only what changed.
     */
    private fun startStatus(current: CarPlaySession) {
        Thread({
            while (session === current) {
                runCatching {
                    current.setNowPlaying(nowPlaying())
                    current.setNavigating(CarServices.navOrNull()?.navigating == true)
                }.onFailure { log.w("couldn't tell the car what's playing: ${it.message}") }
                Thread.sleep(STATUS_MS)
            }
        }, "gearslip-carplay-status").apply { isDaemon = true }.start()
    }

    private fun nowPlaying(): NowPlayingInfo {
        val now = CarServices.mediaOrNull()?.now?.value?.takeIf { it.isActive } ?: return NowPlayingInfo()
        return NowPlayingInfo(
            state = if (now.playing) NowPlayingInfo.State.PLAYING else NowPlayingInfo.State.PAUSED,
            title = now.title,
            artist = now.artist,
            album = now.album,
            durationMs = now.durationMs.coerceAtLeast(0),
            positionMs = now.currentPosition().coerceAtLeast(0),
            app = CarServices.mediaApp.value?.label.orEmpty(),
        )
    }

    private const val STATUS_MS = 500L
    private const val KEY_KNOWN_CAR = "carplay_known_car"

    /** Ends the session, if there is one; [why] goes to the log. */
    fun stop(why: String) {
        val current = session ?: return
        session = null
        oneFingerScreen = false
        log.i("stopping: $why")
        current.stop()
        SessionReport.print()
        appContext?.let(MicKeepAlive::release)
        appContext?.let(::listenForCar)
    }

    @Volatile
    private var appContext: Context? = null

    /** A call this soon after the last one ended is the same visit; see [quiet]. */
    private const val SAME_VISIT_MS = 2 * 60_000L

    @Volatile
    private var speakers: SpeakerLink? = null

    /**
     * The car's media audio stream as [CarAudio] sees it. The stream is open from the moment the
     * car accepts it; samples go out only between [start] and [stop], while the capture runs.
     */
    private class SpeakerLink(
        val sender: AudioSender,
    ) : CarAudio.Link {
        @Volatile private var flowing = false

        override val sampleRate: Int get() = sender.sampleRate
        override val channels: Int get() = AudioSender.CHANNELS

        override fun start() {
            flowing = true
        }

        override fun stop() {
            flowing = false
        }

        override fun write(
            pcm: ByteArray,
            size: Int,
        ) {
            if (flowing) sender.write(pcm, size)
        }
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

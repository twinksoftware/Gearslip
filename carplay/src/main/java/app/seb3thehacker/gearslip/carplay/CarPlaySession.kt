package app.seb3thehacker.gearslip.carplay

import android.content.Context
import android.net.nsd.NsdServiceInfo
import android.os.SystemClock
import android.view.KeyEvent
import android.view.Surface
import app.seb3thehacker.gearslip.carplay.airplay.AirPlayClient
import app.seb3thehacker.gearslip.carplay.airplay.PairVerifyClient
import app.seb3thehacker.gearslip.carplay.airplay.TunnelWatch
import app.seb3thehacker.gearslip.carplay.audio.AudioProfileMemory
import app.seb3thehacker.gearslip.carplay.audio.AudioSender
import app.seb3thehacker.gearslip.carplay.bt.AdapterMode
import app.seb3thehacker.gearslip.carplay.bt.BtProfiles
import app.seb3thehacker.gearslip.carplay.bt.BtSessionGate
import app.seb3thehacker.gearslip.carplay.bt.Iap2BluetoothClient
import app.seb3thehacker.gearslip.carplay.bt.Iap2BluetoothServer
import app.seb3thehacker.gearslip.carplay.bt.TargetDevicePrefs
import app.seb3thehacker.gearslip.carplay.bt.WaitingCall
import app.seb3thehacker.gearslip.carplay.iap2.Iap2SenderSession
import app.seb3thehacker.gearslip.carplay.iap2.ReceiverProfile
import app.seb3thehacker.gearslip.carplay.input.ConsumerKeys
import app.seb3thehacker.gearslip.carplay.input.KnobReports
import app.seb3thehacker.gearslip.carplay.input.TouchReports
import app.seb3thehacker.gearslip.carplay.input.VoiceButton
import app.seb3thehacker.gearslip.carplay.net.AirPlayFeatures
import app.seb3thehacker.gearslip.carplay.net.CarPlayCtrlAdvertiser
import app.seb3thehacker.gearslip.carplay.net.CarPlayServiceBrowser
import app.seb3thehacker.gearslip.carplay.net.EndpointHosts
import app.seb3thehacker.gearslip.carplay.net.WifiCarPlayConnector
import app.seb3thehacker.gearslip.carplay.util.Bg
import app.seb3thehacker.gearslip.carplay.util.DebugFileLog
import app.seb3thehacker.gearslip.carplay.video.VideoSender
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One wireless CarPlay connection to one car, with the phone in the iPhone's place.
 *
 * The order is what a real iPhone does, and each step waits on the one before:
 *  1. Bluetooth RFCOMM to the car, iAP2 identification. The car sends its Wi-Fi details (0x5703)
 *     and, once it has seen us on its Wi-Fi, where to find its AirPlay receiver (0x4301).
 *  2. The phone joins the car's Wi-Fi as an app-only network (Android asks the driver once per
 *     car) and advertises `_carplay-ctrl._tcp` there, so the car invites it.
 *  3. AirPlay: pair-verify (or a plain session on older cars), SETUP, the event channel, the
 *     screen stream and RECORD. The encoder's input Surface goes to [Listener.onScreen], and
 *     touches come back through [Listener.onTouch].
 *
 *  4. Sound: once the screen is up, a second SETUP opens the car's media audio stream, and
 *     [Listener.onAudio] gets a sender to push the phone's captured PCM into.
 *
 * Bluetooth stays up for the whole session: the car resets everything when it goes.
 */
class CarPlaySession(
    context: Context,
    private val car: TargetDevicePrefs.Target,
    private val listener: Listener,
) {
    interface Listener {
        fun log(line: String)

        fun onPhase(
            phase: Phase,
            detail: String,
        )

        /** Start drawing into [surface]; the car's screen is [width] x [height] at [frameRate]. */
        fun onScreen(
            surface: Surface,
            width: Int,
            height: Int,
            frameRate: Int,
        )

        /** The car's touch screen reports only one finger, so it can never send a pinch. */
        fun onOneFingerScreen(oneFinger: Boolean) {}

        /** Android MotionEvent action values, coordinates in screen pixels; see [TouchTracker]. */
        fun onTouch(
            action: Int,
            actionIndex: Int,
            points: List<Finger>,
        )

        /** A media key from the car (steering wheel or panel), as an Android KeyEvent code. */
        fun onMediaKey(keyCode: Int)

        /** The car's voice button was pressed. */
        fun onVoiceButton() {}

        /** The car said something new about itself; see [CarReadings]. */
        fun onCarReadings(readings: CarReadings) {}

        /** The car's speed in metres per second, each time it sends one, changed or not. */
        fun onCarSpeed(metersPerSecond: Double) {}

        /** The car's knob turned, in clicks, positive for clockwise. */
        fun onKnobTurn(steps: Int) {}

        /** The car's knob was pressed, pushed, or its Back button used, as an Android KeyEvent code. */
        fun onKnobKey(
            keyCode: Int,
            down: Boolean,
        ) {}

        /** The car has said nothing on any Bluetooth connection for [SILENT_PATIENCE_MS]. */
        fun onSilentCar() {}

        /** A Bluetooth sign-in failed for [reason]. The session keeps trying, so it isn't [Phase.FAILED]. */
        fun onSignInFailed(reason: String) {}

        /** The screen stream ended (the car went away or [stop] ran). Stop drawing. */
        fun onScreenStopped()

        /**
         * The car's speakers are open: push 16-bit little-endian stereo PCM at
         * [AudioSender.sampleRate] into [sender] with [AudioSender.write].
         */
        fun onAudio(sender: AudioSender) {}

        /** [sender] closed; stop writing to it. */
        fun onAudioStopped(sender: AudioSender) {}
    }

    enum class Phase { BLUETOOTH, WIFI, PAIRING, PROJECTING, ENDED, FAILED }

    class Finger(
        val id: Int,
        val x: Float,
        val y: Float,
    )

    private val context = context.applicationContext
    private val running = AtomicBoolean(false)
    private val sessionStarting = AtomicBoolean(false)

    @Volatile private var cancelled = false

    private var wifi: WifiCarPlayConnector? = null
    private var ctrl: CarPlayCtrlAdvertiser? = null
    private var browser: CarPlayServiceBrowser? = null
    private var btClient: Iap2BluetoothClient? = null
    private var btServer: Iap2BluetoothServer? = null

    @Volatile private var boundSsid: String? = null

    @Volatile private var client: AirPlayClient? = null

    @Volatile private var nowPlaying = NowPlayingInfo()

    @Volatile private var video: VideoSender? = null

    @Volatile private var audio: AudioSender? = null

    /** Which car the audio format memory is for, and when its stream opened. */
    @Volatile private var audioCar: String? = null
    @Volatile private var audioProfileKey: String? = null
    @Volatile private var audioCandidateKeys: Set<String> = emptySet()
    @Volatile private var audioStartedAt = 0L

    @Volatile private var pendingEndpoint: Iap2SenderSession.CarPlayEndpoint? = null

    @Volatile private var linkGeneration: ReceiverProfile.LinkGeneration? = null

    @Volatile private var modesEpoch = 0L

    private val touches = TouchTracker()
    private val voiceButton = VoiceButton()

    // Diagnostics for the first car tests: what the car sends on the event channel.
    private val seenCommandTypes = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** The car's HID devices, each with its knob or with nothing. */
    private val knobs = java.util.concurrent.ConcurrentHashMap<String, java.util.Optional<KnobReports>>()
    /** The media buttons each of the car's devices holds down, so one press acts once. */
    private val mediaKeysDown = java.util.concurrent.ConcurrentHashMap<String, Set<Int>>()
    private val hidReportCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val wifiLock = Any()

    /** Tells the car what the phone plays. Call it as often as you like: only changes are sent. */
    fun setNowPlaying(info: NowPlayingInfo) {
        nowPlaying = info
        client?.setNowPlaying(info)
    }

    @Volatile private var navigating = false

    /** Tells the car whether a map app on the phone is guiding. */
    fun setNavigating(on: Boolean) {
        if (navigating == on) return
        navigating = on
        val airplay = client ?: return
        airplay.navigating = on
        if (isProjecting) Bg.run("carplay-modes") { airplay.assertModes() }
    }

    val isProjecting: Boolean get() = video?.isRunning == true

    /** The head unit's maker and model, as the car says; blank until it has. */
    val headUnitMake: String get() = client?.receiverMake.orEmpty()
    val headUnitModel: String get() = client?.receiverModel.orEmpty()

    private fun log(line: String) = listener.log(line)

    private fun phase(
        phase: Phase,
        detail: String,
    ) {
        log("CARPLAY: $phase - $detail")
        listener.onPhase(phase, detail)
    }

    private fun signInFailed(reason: String) {
        if (!cancelled && !isProjecting) listener.onSignInFailed(reason)
    }

    // --- Start and stop ----------------------------------------------------------------------

    /**
     * Starts listening and dialling over Bluetooth. Needs the Nearby devices permission.
     * [call] is one the car made before the session existed; the session begins on it.
     */
    fun start(call: WaitingCall? = null) {
        if (!running.compareAndSet(false, true)) return
        cancelled = false
        DebugFileLog.sink = ::log
        AdapterMode.active = AdapterMode.looksLikeAdapter(car.name)

        wifi =
            WifiCarPlayConnector(context, ::log).also { connector ->
                connector.onNetworkLost = { ssid ->
                    boundSsid = null
                    log("CARPLAY: the car's Wi-Fi \"$ssid\" went away")
                }
            }
        ctrl = CarPlayCtrlAdvertiser(context, ::log)
        browser =
            CarPlayServiceBrowser(
                context,
                log = ::log,
                accept = { info ->
                    // A phone sharing its own hotspot can see a laptop's AirPlay receiver too; only
                    // a receiver on the car's network counts.
                    val ip = info.host?.hostAddress ?: return@CarPlayServiceBrowser false
                    EndpointHosts.isSameNetwork(ip, wifi?.localIpv4Address(), wifi?.localIpv6Addresses().orEmpty())
                },
            )
        val target: () -> TargetDevicePrefs.Target? = { car }
        val onGeneration: (ReceiverProfile.LinkGeneration) -> Unit = { linkGeneration = it }
        btServer =
            Iap2BluetoothServer(
                context,
                log = ::log,
                onEndpoint = { onEndpoint(it, "car dialled in") },
                onWifiCredentials = ::onWifiCredentials,
                onEndpointUpdate = { onLateEndpoint(it) },
                onLinkClosed = ::onLinkClosed,
                knownCarSsid = { boundSsid },
                onGeneration = onGeneration,
                targetProvider = target,
                onCarCalled = { btClient?.yieldToCar() },
                onSilentCar = {
                    btClient?.restAfterSilence()
                    countSilence()
                },
                onSessionFailed = ::signInFailed,
            )
        btClient =
            Iap2BluetoothClient(
                context,
                log = ::log,
                onEndpoint = { onEndpoint(it, "phone dialled out") },
                onWifiCredentials = ::onWifiCredentials,
                onEndpointUpdate = { onLateEndpoint(it) },
                onLinkClosed = ::onLinkClosed,
                onSilentCar = {
                    btServer?.republish()
                    countSilence()
                },
                onSessionFailed = ::signInFailed,
                knownCarSsid = { boundSsid },
                onGeneration = onGeneration,
                targetProvider = target,
            )

        phase(Phase.BLUETOOTH, "Connecting to ${car.name} over Bluetooth")
        // Published from the start, as an iPhone does, so the car can find the phone on its Wi-Fi.
        Bg.run("carplay-ctrl") { ctrl?.start() }
        call?.let { btServer?.take(it) }
        if (AdapterMode.active) {
            log("CARPLAY: \"${car.name}\" looks like a wireless CarPlay adapter - waiting for it to dial the phone")
        } else {
            btClient?.start()
        }
        btServer?.start()
    }

    /** Ends everything: stream, AirPlay, Wi-Fi, Bluetooth. Safe to call more than once. */
    fun stop() {
        if (!running.compareAndSet(true, false)) return
        cancelled = true
        log("CARPLAY: stopping")
        noteEnd("the phone ended it")
        modesEpoch++
        sayGoodbye()
        retireStream()
        btServer?.detachCurrentSession()
        btClient?.detachCurrentSession()
        btServer?.stop()
        btClient?.stop()
        ctrl?.stop()
        browser?.stop()
        wifi?.release()
        boundSsid = null
        BtSessionGate.sessionActive = false
        AdapterMode.active = false
        sessionStarting.set(false)
        if (DebugFileLog.sink == ::log) DebugFileLog.sink = null
        phase(Phase.ENDED, "Disconnected")
    }

    /**
     * Tells the car the session is over before its connections close. A smartBox dongle left
     * without a word refused the phone on its Wi-Fi until Bluetooth went off and on (2026-12-30).
     * Off the caller's thread, which may be the main one, and never waited for long.
     */
    private fun sayGoodbye() {
        val airplay = client ?: return
        if (!isProjecting) return
        val goodbye =
            Thread({ runCatching { airplay.teardown(GOODBYE_MILLIS.toInt()) } }, "carplay-goodbye").apply {
                isDaemon = true
                start()
            }
        runCatching { goodbye.join(GOODBYE_MILLIS) }
    }

    private fun retireStream() {
        stopAudio(sessionEnded = false)
        val hadVideo = video != null
        video?.stop()
        video = null
        client?.cancelled = true
        client?.close()
        client = null
        touches.reset()
        if (hadVideo) listener.onScreenStopped()
    }

    // --- Bluetooth callbacks -----------------------------------------------------------------

    /** 0x5703: the car's Wi-Fi details. Join now, so the car can find us there and send 0x4301. */
    private fun onWifiCredentials(config: Iap2SenderSession.WifiConfiguration) {
        silentSince = 0L
        silenceTold = false
        if (cancelled) return
        if (isProjecting) {
            log("CARPLAY: repeated Wi-Fi details while projecting - keeping the current network")
            return
        }
        phase(Phase.WIFI, "Joining the car's Wi-Fi \"${config.ssid}\"")
        Bg.run("carplay-wifi") { joinCarWifi(config) }
    }

    private fun onLinkClosed() {
        if (isProjecting) return
        if (sessionStarting.compareAndSet(true, false)) {
            log("CARPLAY: Bluetooth dropped before the stream started - waiting for the car to reconnect")
        }
    }

    /** A 0x4301 that came after the first: update the pairing in progress, or start again with it. */
    private fun onLateEndpoint(endpoint: Iap2SenderSession.CarPlayEndpoint) {
        if (cancelled || isProjecting) return
        val current = client
        if (sessionStarting.get()) {
            if (current != null && current.pairingInProgress) {
                current.updateEndpoint(preferEndpoint(endpoint, current.currentEndpoint), "late 0x4301")
            } else {
                pendingEndpoint = endpoint
            }
            return
        }
        onEndpoint(endpoint, "late 0x4301")
    }

    // --- Wi-Fi -------------------------------------------------------------------------------

    /** Joins (or reuses) the car's Wi-Fi, binds the process to it and re-announces ctrl there. */
    private fun joinCarWifi(config: Iap2SenderSession.WifiConfiguration): Boolean {
        val connector = wifi ?: return false
        synchronized(wifiLock) {
            if (boundSsid == config.ssid && connector.currentNetwork != null) {
                if (connector.isBoundNetworkAlive) return true
                log("CARPLAY: the car's Wi-Fi \"${config.ssid}\" went away without notice - joining again")
                connector.release()
                boundSsid = null
            }
            if (cancelled) return false
            // A new network means a new round: an invite from the last one says nothing now.
            ctrl?.resetInviteCount()
            connector.logWifiState("before joining")
            val result =
                connector.joinCarPlayNetwork(
                    ssid = config.ssid,
                    passphrase = config.passphrase,
                    securityType = config.securityType,
                    channel = config.channel,
                    timeoutMillis = WIFI_JOIN_TIMEOUT_MS,
                    isCancelled = { cancelled },
                )
            if (result !is WifiCarPlayConnector.JoinResult.Joined) {
                val why =
                    if (result is WifiCarPlayConnector.JoinResult.Unsupported) {
                        "its Wi-Fi uses a security type Android can't join for an app (WEP)"
                    } else {
                        "Android didn't join it (declined, or the car is out of range)"
                    }
                log("CARPLAY: couldn't join \"${config.ssid}\": $why")
                if (!cancelled) phase(Phase.FAILED, "Couldn't join the car's Wi-Fi \"${config.ssid}\"")
                return false
            }
            boundSsid = config.ssid
        }
        // After binding: mDNS follows the process's network, so only now does the car see us.
        ctrl?.ensureForNetwork(config.ssid, force = true, network = connector.currentNetwork)
        browser?.resetCache()
        browser?.start()
        log("CARPLAY: on the car's Wi-Fi, ctrl advertised - waiting for the car's invite")
        return true
    }

    // --- AirPlay -----------------------------------------------------------------------------

    /** 0x4301 (or an invite): the car's receiver is ready. Pair, set up and start streaming. */
    private fun onEndpoint(
        endpoint: Iap2SenderSession.CarPlayEndpoint,
        source: String,
    ) {
        if (cancelled) return
        if (isProjecting) {
            log("CARPLAY: [$source] already projecting - ignoring a repeated endpoint")
            return
        }
        if (!sessionStarting.compareAndSet(false, true)) {
            log("CARPLAY: [$source] a connection is already being set up - ignoring this endpoint")
            return
        }
        pendingEndpoint = null
        if (endpoint.ssid.isEmpty()) {
            log("CARPLAY: [$source] the car hasn't said where its receiver is yet - waiting for a late 0x4301")
            sessionStarting.set(false)
            return
        }
        log(
            "CARPLAY: [$source] receiver on \"${endpoint.ssid}\" at ${endpoint.ipAddresses.ifEmpty { listOf("?") }}:" +
                "${endpoint.airPlayPort} features=${endpoint.advertisedFeatures?.let { "0x" + it.toString(16) } ?: "?"}",
        )
        Bg.run("carplay-airplay") {
            try {
                val config =
                    Iap2SenderSession.WifiConfiguration(endpoint.ssid, endpoint.passphrase, endpoint.channel, endpoint.securityType)
                if (!joinCarWifi(config) || cancelled) return@run
                connectAirPlay(endpoint, source)
            } catch (e: Throwable) {
                log("CARPLAY: setup failed - ${e.javaClass.simpleName}: ${e.message}")
                if (!cancelled) phase(Phase.FAILED, "CarPlay setup failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                sessionStarting.set(false)
                if (!isProjecting) {
                    BtSessionGate.sessionActive = false
                    val late = pendingEndpoint
                    if (late != null && !cancelled) {
                        pendingEndpoint = null
                        Bg.run("carplay-late-endpoint") { onEndpoint(late, "late 0x4301, after a failed try") }
                    }
                }
            }
        }
    }

    private fun connectAirPlay(
        endpoint: Iap2SenderSession.CarPlayEndpoint,
        source: String,
    ) {
        // An endpoint that names its address and port means the receiver is open; otherwise wait
        // for the car's invite, which says it has found us and opened its AirPlay port.
        val selfContained = endpoint.airPlayPort > 0 && EndpointHosts.hasUsable(endpoint.ipAddresses)
        if (!selfContained) awaitInvite(endpoint.ssid)
        var effective = resolveEndpoint(endpoint, source)
        pendingEndpoint?.let { late ->
            pendingEndpoint = null
            effective = preferEndpoint(late, effective)
        }
        if (cancelled) return

        phase(Phase.PAIRING, "Pairing with the car")
        retireStream()
        BtSessionGate.sessionActive = true

        fun newClient() =
            AirPlayClient(
                effective,
                log = ::log,
                context = context,
                linkGeneration = linkGeneration,
                endpointRefresher = { current -> enrichFromBrowser(current) },
                retryTick = { attempt ->
                    ctrl?.ensureForNetwork(endpoint.ssid, force = true, network = wifi?.currentNetwork)
                    log("CARPLAY: pairing retry #$attempt, ctrl re-announced, invites=${ctrl?.inviteCount ?: 0}")
                },
            ).also { created ->
                created.onMediaKey = { listener.onMediaKey(it) }
                created.onCarReadings = { listener.onCarReadings(it) }
                created.onCarSpeed = { listener.onCarSpeed(it) }
                created.setNowPlaying(nowPlaying)
                created.navigating = navigating
                created.onTunnelControlSessionComplete = { scheduleModesReclaim(created) }
                created.onRequestUI = { video?.reprime("requestUI") }
                created.onBluetoothReleasable = { reason ->
                    if (AdapterMode.active) {
                        log("CARPLAY: wireless adapter - releasing Bluetooth ($reason)")
                        btServer?.detachCurrentSession()
                    } else {
                        // An iPhone keeps answering on Bluetooth and lets the car hang up. When we
                        // hung up first, a 2023 Bolt ended CarPlay 19.5 s later, twice (2026-12-28).
                        log("CARPLAY: iAP2 is on Wi-Fi now - leaving Bluetooth for the car to close")
                    }
                }
            }

        var airplay = newClient()
        client = airplay
        val noPairing = AirPlayFeatures.supportsPairing(airplay.currentEndpoint.advertisedFeatures) == false
        var keys: PairVerifyClient.ControlKeys? =
            if (noPairing) {
                airplay.skipPairing("the receiver doesn't advertise HomeKit pairing")
                airplay.reconnect()
                null
            } else {
                airplay.runPairing()
            }
        if (cancelled) return

        val first = pairingFallback(keys != null, noPairing, airplay)
        if (first.useBtRetireHack) {
            // Only some bench receivers answer once the Bluetooth control session has ended; a
            // real car resets everything when Bluetooth goes, which pairingFallback rules out.
            btServer?.detachCurrentSession()
            btClient?.detachCurrentSession()
            airplay = newClient()
            client = airplay
            keys = airplay.runPairing()
            if (cancelled) return
        }
        val plainSession = pairingFallback(keys != null, noPairing, airplay).usePlainSession
        if (keys == null && !plainSession) {
            phase(Phase.FAILED, "The car turned down pairing")
            return
        }
        if (plainSession) {
            log("CARPLAY: no pairing - using a plain session (older receivers)")
            airplay.reconnect()
        }
        var sessionKey = keys?.sharedSecret
        var setup = initialSetup(airplay, plainSession, noPairing)
        if (setup == null && plainSession && noPairing) {
            airplay.retryWithPairing(PAIRING_UPGRADE_WINDOW_MS)?.let { upgraded ->
                sessionKey = upgraded.sharedSecret
                setup = airplay.runSetup()
            }
        }
        val info = setup
        if (info == null) {
            log("CARPLAY: the car turned down session SETUP - closing")
            runCatching { airplay.close() }
            phase(Phase.FAILED, "The car turned down the CarPlay session")
            return
        }
        if (cancelled) return

        airplay.connectEventChannel(sessionKey, info) { command -> onCarCommand(airplay, info, command) }
        // The car turns down a screen stream for resources nobody claimed.
        airplay.assertModes()
        // Audi needs this before it sends touch reports; 320.17 receivers must not get it, and the
        // client leaves it out for them.
        info.hidDeviceUuids.forEach { airplay.sendHidSetInputMode(it, mode = 0) }

        val screen = airplay.runScreenStream(sessionKey, info.displayUuid)
        if (screen == null) {
            phase(Phase.FAILED, "The car turned down the screen stream")
            return
        }
        val host = airplay.activeHost ?: EndpointHosts.candidates(airplay.currentEndpoint.ipAddresses).firstOrNull()
        if (host == null) {
            phase(Phase.FAILED, "Lost the car's address")
            return
        }
        // Two heartbeats, both needed: the car drops a session in about 10 s without either.
        info.keepAlivePort?.let { airplay.startKeepAlive(host, it) }
        airplay.startFeedbackLoop()
        airplay.runIapTunnel(sessionKey)

        val width = (info.displayWidth / 2) * 2
        val height = (info.displayHeight / 2) * 2
        val fps = info.maxFps.takeIf { it in 1..MAX_FPS } ?: MAX_FPS
        log("CARPLAY: car screen ${info.displayWidth}x${info.displayHeight}, streaming ${width}x$height@$fps")
        val sender =
            VideoSender(
                host = host,
                dataPort = screen.dataPort,
                frameCipher = screen.cipher,
                width = width,
                height = height,
                targetFps = fps,
                log = ::log,
                keepAliveWithStats = info.keepAliveSendStatsAsBody,
                lightStream = client?.adapterStyleReceiver == true,
                onEnded = { onStreamEnded() },
            )
        video = sender
        // The car allows about 2 s between the screen SETUP and the data connection.
        sender.openDataPort()
        airplay.record()
        val started =
            sender.start { surface ->
                listener.onOneFingerScreen(TouchReports.reportsOneFinger(info.hidDescriptors.values))
                listener.onScreen(surface, width, height, fps)
            }
        if (started) {
            startingOver = false
            phase(Phase.PROJECTING, "Showing on ${car.name}")
            logContext(airplay, source)
            if (airplay.adapterStyleReceiver && !AdapterMode.active) watchWifiLink(airplay)
            val key = sessionKey
            if (key == null) {
                log("CARPLAY: plain session has no stream key - no sound over CarPlay, Bluetooth audio stays on")
            } else {
                Bg.run("carplay-audio") { startAudio(airplay, key) }
            }
        } else {
            video = null
            phase(Phase.FAILED, "The video encoder didn't start")
        }
    }

    /** When the car first took a connection without a word (uptime), or 0 while it answers. */
    @Volatile private var silentSince = 0L

    @Volatile private var silenceTold = false

    private fun countSilence() {
        val now = SystemClock.uptimeMillis()
        if (silentSince == 0L) silentSince = now
        if (!silenceTold && now - silentSince >= SILENT_PATIENCE_MS && !cancelled) {
            silenceTold = true
            log("CARPLAY: the car keeps saying nothing - suggesting to pair again")
            listener.onSilentCar()
        }
    }

    /** Remembers how a session with a picture ended; one without a picture doesn't count. */
    private fun noteEnd(how: String) {
        if (video == null) return
        SessionHistory.shared.ended(SystemClock.elapsedRealtime(), how, client?.carOpenedWifiLink == true)
    }

    /** What came before this session and the car's Bluetooth state; see [SessionHistory]. */
    private fun logContext(
        airplay: AirPlayClient,
        source: String,
    ) {
        val before = TunnelWatch.countSession(context, airplay.receiverIdentity())
        log("CARPLAY: ${SessionHistory.shared.started(SystemClock.elapsedRealtime(), source, before)}")
        // Asking Android can take seconds the first time.
        Bg.run("carplay-bt-state") {
            val names = BtProfiles.connectedNames(context, car.address)
            log("CARPLAY: the car's Bluetooth with the picture up: ${names.ifEmpty { listOf("no calls or audio") }.joinToString("/")}")
        }
    }

    @Volatile private var startingOver = false

    /** Times in a row the car didn't open its Wi-Fi link. */
    @Volatile private var startOvers = 0

    private fun watchWifiLink(airplay: AirPlayClient) {
        val identity = airplay.receiverIdentity()
        Bg.run("carplay-link-watch") {
            TunnelWatch(
                opened = { airplay.carOpenedWifiLink },
                current = { !cancelled && client === airplay && isProjecting },
                askAgain = {
                    log("CARPLAY: the car hasn't moved its link to Wi-Fi - asking again")
                    airplay.askForWifiLinkAgain()
                },
                startOver = {
                    if (startOvers < TunnelWatch.startOversFor(context, identity)) {
                        startOvers++
                        startOver()
                    } else {
                        log("CARPLAY: still no link over Wi-Fi after $startOvers new starts - leaving it to the car")
                        TunnelWatch.rememberGivingUp(context, identity)
                    }
                },
            ).run()
            if (airplay.carOpenedWifiLink) {
                startOvers = 0
                TunnelWatch.rememberCarOpensIt(context, identity)
            }
        }
    }

    /** Ends the stream and the car's links, and lets Bluetooth connect again from the beginning. */
    private fun startOver() {
        log("CARPLAY: no link over Wi-Fi, and the car would end this session - starting over ($startOvers)")
        startingOver = true
        noteEnd("started over")
        phase(Phase.BLUETOOTH, "Connecting to ${car.name} again")
        retireStream()
        BtSessionGate.sessionActive = false
        ctrl?.resetInviteCount()
        synchronized(wifiLock) {
            wifi?.release()
            boundSsid = null
        }
        btServer?.detachCurrentSession()
        btClient?.detachCurrentSession()
    }

    // --- Sound --------------------------------------------------------------------------------

    /**
     * Opens the car's media audio stream. The car lists the formats it takes; the first that it
     * accepts wins, and is tried first next time. One that the car drops within
     * [AUDIO_PROVEN_MS] goes to the back of the list for this car.
     */
    private fun startAudio(
        airplay: AirPlayClient,
        sharedSecret: ByteArray,
    ) {
        if (cancelled || client !== airplay) return
        val identity = airplay.receiverIdentity()
        val memory = AudioProfileMemory.load(context, identity)
        val candidates = airplay.audioCandidates()
        val order = AudioProfileMemory.order(candidates, memory)
        log("CARPLAY: audio for $identity, remembered: ${AudioProfileMemory.describe(memory)}")
        if (order.isEmpty()) {
            log("CARPLAY: no audio format left to try on this car - sound stays on Bluetooth")
            return
        }
        val keys = candidates.map { it.key }.toSet()
        for (profile in order) {
            if (cancelled || client !== airplay) return
            val stream = airplay.runAudioStream(sharedSecret, profile)
            if (stream == null) {
                AudioProfileMemory.recordRejected(context, identity, profile.key, keys, markExhausted = false)
                continue
            }
            val host = airplay.activeHost ?: EndpointHosts.candidates(airplay.currentEndpoint.ipAddresses).firstOrNull() ?: return
            val sender =
                AudioSender(
                    host = host,
                    dataPort = stream.dataPort,
                    streamKey = stream.streamKey,
                    log = ::log,
                    sampleRate = stream.sampleRate,
                    codec = profile.codec,
                    streamType = profile.streamType,
                    controlPort = stream.controlPort,
                )
            if (!sender.startPushed()) {
                AudioProfileMemory.recordRejected(context, identity, profile.key, keys, markExhausted = false)
                continue
            }
            if (cancelled || client !== airplay) {
                sender.stop()
                return
            }
            audio = sender
            audioCar = identity
            audioProfileKey = profile.key
            audioCandidateKeys = keys
            audioStartedAt = SystemClock.uptimeMillis()
            log("CARPLAY: sound goes to the car (${profile.label})")
            listener.onAudio(sender)
            return
        }
        log("CARPLAY: the car took none of its audio formats - sound stays on Bluetooth")
    }

    /**
     * Closes the audio stream. [sessionEnded]: the car ended the session; if that came soon after
     * sound started, the format is the likely cause, so it's marked for this car.
     */
    private fun stopAudio(sessionEnded: Boolean) {
        val sender = audio ?: return
        audio = null
        val identity = audioCar
        val profileKey = audioProfileKey
        val lasted = SystemClock.uptimeMillis() - audioStartedAt
        if (identity != null && profileKey != null) {
            if (lasted >= AUDIO_PROVEN_MS) {
                AudioProfileMemory.recordWorking(context, identity, profileKey)
            } else if (sessionEnded && !cancelled) {
                log("CARPLAY: the car ended the session ${lasted}ms after sound started - trying another format next time")
                AudioProfileMemory.recordRejected(context, identity, profileKey, audioCandidateKeys)
            }
        }
        listener.onAudioStopped(sender)
        sender.stop()
    }

    private fun onStreamEnded() {
        log("CARPLAY: the screen stream ended")
        // Still the current stream, so the car ended it rather than us.
        val carEnded = video != null && !cancelled
        if (carEnded) noteEnd("the car ended it")
        stopAudio(sessionEnded = true)
        BtSessionGate.sessionActive = false
        video = null
        touches.reset()
        listener.onScreenStopped()
        // The car ended it, often by losing power: start the next round from scratch rather than
        // on a network and invite that may be gone.
        ctrl?.resetInviteCount()
        hidReportCounts.clear()
        mediaKeysDown.clear()
        knobs.clear()
        seenCommandTypes.clear()
        synchronized(wifiLock) {
            wifi?.release()
            boundSsid = null
        }
        if (carEnded) {
            // Bluetooth stays up during a session, and an old link left open would keep the
            // client from dialling the car again.
            btServer?.detachCurrentSession()
            btClient?.detachCurrentSession()
        }
        if (!cancelled && !startingOver) phase(Phase.ENDED, "${car.name} ended CarPlay")
    }

    /** Commands the car sends on the event channel. */
    private fun onCarCommand(
        airplay: AirPlayClient,
        setup: AirPlayClient.SetupInfo,
        command: Map<*, *>,
    ) {
        val type = command["type"]?.toString() ?: "?"
        if (seenCommandTypes.add(type)) log("CARPLAY: first car command of type $type")
        when (command["type"]) {
            "hidSendReport" -> onHidReport(setup, command["uuid"]?.toString(), command["hidReport"] as? ByteArray)
            "iAPSendMessage" -> {
                val data = (command["params"] as? Map<*, *>)?.get("data") as? ByteArray
                if (data != null) airplay.onIapEventBytes(data)
            }
            "forceKeyFrame" -> video?.requestKeyFrame()
            "changeModes" -> airplay.assertModes()
            "requestSiri" -> {
                val press = voiceButton.onRequest(SystemClock.elapsedRealtime())
                log("CARPLAY: voice button ${VoiceButton.describe(command["params"])} - ${if (press) "a press" else "part of the last press"}")
                if (press) listener.onVoiceButton()
            }
            else -> log("CARPLAY: car command ${command["type"]}")
        }
    }

    /** A HID report: a media key if the device says it's one, otherwise a touch if it parses as one. */
    private fun onHidReport(
        setup: AirPlayClient.SetupInfo,
        uuid: String?,
        report: ByteArray?,
    ) {
        val count = hidReportCounts.merge(uuid ?: "?", 1, Int::plus) ?: 1
        val loud = count <= HID_LOG_FIRST || count % HID_LOG_EVERY == 0
        if (report == null || report.isEmpty()) {
            if (loud) log("CARPLAY: HID report #$count from uuid=$uuid is empty")
            return
        }
        val descriptor = uuid?.let { setup.hidDescriptors[it] }
        if (loud) {
            val hex = report.joinToString(" ") { "%02x".format(it) }
            val format = descriptor?.let(TouchReports::formatFromDescriptor)
            log(
                "CARPLAY: HID report #$count uuid=$uuid ${report.size}B [$hex] " +
                    "descriptor=${if (descriptor == null) "missing (known: ${setup.hidDescriptors.keys})" else "${descriptor.size}B"} " +
                    "touch=$format parsed=${TouchReports.parse(report, format)?.joinToString { "${it.slot}:${if (it.down) "down" else "up"}@${it.xPixels},${it.yPixels}" }}",
            )
        }
        // Before the media keys, since a knob's Back button is on the same HID page as those.
        val knob = uuid?.let { id -> descriptor?.let { knobs.getOrPut(id) { java.util.Optional.ofNullable(KnobReports.fromDescriptor(it)) } } }
        if (knob?.isPresent == true) {
            knob.get().read(report).forEach(::onKnob)
            return
        }
        val keys = descriptor?.let(ConsumerKeys::parseDescriptor)
        if (keys != null) {
            val down = keys.usagesFor(report).toSet()
            val before = mediaKeysDown.put(uuid ?: "?", down).orEmpty()
            for (usage in down - before) {
                val keyCode = ConsumerKeys.keyCodeFor(usage)
                log("CARPLAY: car button ${ConsumerKeys.nameOf(usage)}" + if (keyCode == 0) " has no Android key" else "")
                if (keyCode != 0) listener.onMediaKey(keyCode)
            }
            return
        }
        val format = descriptor?.let(TouchReports::formatFromDescriptor)
        val contacts = TouchReports.parse(report, format) ?: return
        touches.update(contacts) { action, index, points -> listener.onTouch(action, index, points) }
    }

    private fun onKnob(event: KnobReports.Event) {
        when (event) {
            is KnobReports.Event.Turn -> listener.onKnobTurn(event.steps)
            is KnobReports.Event.Key ->
                listener.onKnobKey(
                    when (event.button) {
                        KnobReports.Button.PRESS -> KeyEvent.KEYCODE_DPAD_CENTER
                        KnobReports.Button.BACK -> KeyEvent.KEYCODE_BACK
                        KnobReports.Button.UP -> KeyEvent.KEYCODE_DPAD_UP
                        KnobReports.Button.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
                        KnobReports.Button.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
                        KnobReports.Button.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
                    },
                    event.down,
                )
        }
    }

    // --- Helpers brought over from CarDeck's SessionController -------------------------------

    /** Waits for the car's `GET /ctrl-int/1/connect`, or for its `_airplay._tcp` to show up. */
    private fun awaitInvite(ssid: String) {
        val start = SystemClock.uptimeMillis()
        var reannounced = false
        while (SystemClock.uptimeMillis() - start < INVITE_WAIT_MS && !cancelled) {
            if ((ctrl?.inviteCount ?: 0) > 0) {
                log("CARPLAY: the car invited us after ${SystemClock.uptimeMillis() - start} ms")
                return
            }
            if (browser?.awaitEndpoint(0) != null) return
            // The car's Bonjour sometimes misses the first announcement; an iPhone repeats it.
            if (!reannounced && SystemClock.uptimeMillis() - start > 2_000) {
                reannounced = true
                ctrl?.ensureForNetwork(ssid, force = true, network = wifi?.currentNetwork)
            }
            Thread.sleep(50)
        }
        log("CARPLAY: no invite after $INVITE_WAIT_MS ms - trying the receiver anyway")
    }

    /** Fills in the receiver's address and port from mDNS, or the car's gateway on port 7000. */
    private fun resolveEndpoint(
        endpoint: Iap2SenderSession.CarPlayEndpoint,
        source: String,
    ): Iap2SenderSession.CarPlayEndpoint {
        var effective = endpoint
        browser?.awaitEndpoint(0)?.let { effective = merge(effective, it) }
        if (EndpointHosts.hasUsable(effective.ipAddresses) && effective.airPlayPort > 0) return effective
        val found = browser?.awaitEndpoint(RESOLVE_WAIT_MS)
        if (found != null) return merge(effective, found)
        val gateway =
            if (AdapterMode.active) {
                wifi?.adapterFallbackHost(ctrl?.lastInvitePeer)?.host
            } else {
                wifi?.gatewayAddress()
            }
        if (gateway != null && EndpointHosts.candidates(listOf(gateway)).isNotEmpty()) {
            log("CARPLAY: [$source] mDNS found nothing - using the gateway $gateway:7000")
            return effective.copy(
                ipAddresses = listOf(gateway) + effective.ipAddresses,
                airPlayPort = if (effective.airPlayPort > 0) effective.airPlayPort else 7000,
            )
        }
        log("CARPLAY: [$source] no address for the car's receiver yet")
        return effective
    }

    private fun enrichFromBrowser(endpoint: Iap2SenderSession.CarPlayEndpoint): Iap2SenderSession.CarPlayEndpoint? {
        val info = browser?.awaitEndpoint(0) ?: return null
        val merged = merge(endpoint, info)
        return merged.takeIf { it != endpoint }
    }

    /** Adds what mDNS says to [endpoint], never overwriting what the car itself sent. */
    private fun merge(
        endpoint: Iap2SenderSession.CarPlayEndpoint,
        info: NsdServiceInfo,
    ): Iap2SenderSession.CarPlayEndpoint {
        var result = endpoint
        val address = info.host?.hostAddress
        if (address != null &&
            EndpointHosts.candidates(listOf(address)).isNotEmpty() &&
            result.ipAddresses.none { EndpointHosts.stripScope(it) == EndpointHosts.stripScope(address) }
        ) {
            result = result.copy(ipAddresses = listOf(address) + result.ipAddresses)
        }
        if (result.airPlayPort <= 0 && info.port > 0) result = result.copy(airPlayPort = info.port)
        if (result.publicKey == null) txt(info, "pk")?.let { result = result.copy(publicKey = it) }
        if (result.deviceIdentifier == null) txt(info, "deviceid")?.let { result = result.copy(deviceIdentifier = it) }
        if (result.sourceVersion == null) txt(info, "srcvers")?.let { result = result.copy(sourceVersion = it) }
        if (result.advertisedFeatures == null) {
            AirPlayFeatures.parse(txt(info, "features"))?.let { result = result.copy(advertisedFeatures = it) }
        }
        return result
    }

    private fun txt(
        info: NsdServiceInfo,
        key: String,
    ): String? =
        info.attributes[key]
            ?.toString(Charsets.UTF_8)
            ?.trimEnd { it.code == 0 }
            ?.takeIf { it.isNotEmpty() }

    /** A late endpoint wins on port and key, but keeps every address either one knew. */
    private fun preferEndpoint(
        late: Iap2SenderSession.CarPlayEndpoint,
        fallback: Iap2SenderSession.CarPlayEndpoint,
    ): Iap2SenderSession.CarPlayEndpoint =
        late.copy(
            airPlayPort = if (late.airPlayPort > 0) late.airPlayPort else fallback.airPlayPort,
            ipAddresses = (late.ipAddresses + fallback.ipAddresses).distinct(),
            publicKey = late.publicKey ?: fallback.publicKey,
            deviceIdentifier = late.deviceIdentifier ?: fallback.deviceIdentifier,
            sourceVersion = late.sourceVersion ?: fallback.sourceVersion,
            advertisedFeatures = late.advertisedFeatures ?: fallback.advertisedFeatures,
        )

    /** The first SETUP. A plain session retries for a while: older cars open their port late. */
    private fun initialSetup(
        airplay: AirPlayClient,
        plainSession: Boolean,
        noPairing: Boolean,
    ): AirPlayClient.SetupInfo? {
        airplay.runSetup()?.let { return it }
        if (!plainSession) return null
        val deadline = SystemClock.uptimeMillis() + INITIAL_SETUP_WINDOW_MS
        while (SystemClock.uptimeMillis() < deadline && !cancelled) {
            Thread.sleep(2_000)
            if (cancelled) return null
            airplay.close()
            if (!airplay.reconnect(2_000)) continue
            airplay.runSetup()?.let { return it }
            if (!noPairing) return null
        }
        return null
    }

    /**
     * Claims the screen and audio again a few times after the car finishes its second control
     * session: that session resets the car's resource arbitration, and a car that never hears a
     * fresh claim keeps showing its own screen.
     */
    private fun scheduleModesReclaim(airplay: AirPlayClient) {
        val epoch = ++modesEpoch
        Bg.run("carplay-modes") {
            val start = SystemClock.uptimeMillis()
            for (atMs in longArrayOf(1_500, 4_000, 12_000, 30_000)) {
                while (true) {
                    if (epoch != modesEpoch || airplay.cancelled || cancelled) return@run
                    val remain = atMs - (SystemClock.uptimeMillis() - start)
                    if (remain <= 0) break
                    Thread.sleep(minOf(remain, 200L))
                }
                if (!airplay.assertModes()) return@run
            }
        }
    }

    private class Fallback(
        val useBtRetireHack: Boolean,
        val usePlainSession: Boolean,
    )

    /**
     * What to try when pairing didn't give keys. A 403 means a car that trusts us but isn't ready,
     * and asks again by itself about 20 s later; dropping Bluetooth or falling back to a plain
     * session would only waste that window, so neither is tried then.
     */
    private fun pairingFallback(
        keysEstablished: Boolean,
        noPairing: Boolean,
        airplay: AirPlayClient,
    ): Fallback {
        if (keysEstablished) return Fallback(useBtRetireHack = false, usePlainSession = false)
        val forbidden = airplay.pairingForbidden
        return Fallback(
            useBtRetireHack = !noPairing && !airplay.pairSetupRejected && !forbidden && airplay.attemptedPairing,
            usePlainSession = !forbidden && (airplay.pairingUnsupported || airplay.attemptedPairing),
        )
    }

    private companion object {
        const val WIFI_JOIN_TIMEOUT_MS = 40_000L
        const val INVITE_WAIT_MS = 4_000L
        const val RESOLVE_WAIT_MS = 3_000L
        const val INITIAL_SETUP_WINDOW_MS = 30_000L
        const val PAIRING_UPGRADE_WINDOW_MS = 30_000L
        const val MAX_FPS = 30

        /** Sound that lasts this long counts as working on this car. */
        const val AUDIO_PROVEN_MS = 20_000L

        /**
         * How long the car may stay silent before suggesting to pair again. A 2023 Bolt whose
         * session was cut off answered again by itself after 3 minutes (2026-12-29).
         */
        const val SILENT_PATIENCE_MS = 4 * 60_000L

        /** The car answers within a few ms; a dead link mustn't hold up Disconnect. */
        const val GOODBYE_MILLIS = 700L
        const val HID_LOG_FIRST = 6
        const val HID_LOG_EVERY = 200
    }
}

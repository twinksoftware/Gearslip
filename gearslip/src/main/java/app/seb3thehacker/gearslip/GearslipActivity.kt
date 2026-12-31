package app.seb3thehacker.gearslip

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.view.MotionEvent
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import android.content.res.Configuration
import app.seb3thehacker.gearslip.audio.AudioCaptureService
import app.seb3thehacker.gearslip.audio.CarAudio
import app.seb3thehacker.gearslip.mirror.MirrorService
import app.seb3thehacker.gearslip.mirror.PhoneMirror
import app.seb3thehacker.gearslip.mirror.TouchRelayService
import app.seb3thehacker.gearslip.car.CarEnvironment
import app.seb3thehacker.gearslip.car.CarSettings
import app.seb3thehacker.gearslip.car.CarUi
import app.seb3thehacker.gearslip.car.Prefetch
import app.seb3thehacker.gearslip.stats.UsageStats
import app.seb3thehacker.gearslip.ui.GearslipApp
import app.seb3thehacker.gearslip.ui.GearslipTheme
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Hosts the phone UI and, for now, the car session itself.
 *
 * Launched by the system when the head unit switches the phone into accessory mode. The
 * session lives in this activity, so [android:configChanges] in the manifest keeps a
 * rotation or theme change from recreating it and dropping the connection.
 */
class GearslipActivity : ComponentActivity(), Projection {
    private companion object {
        const val ACTION_CABLE_PERMISSION = "app.seb3thehacker.gearslip.CABLE_PERMISSION"
        /** Cable first: how long a car seen over Bluetooth waits for a cable before going wireless. */
        const val CABLE_GRACE_MS = 6_000L
        /** Wireless first: how long a cable is held back for a wireless start-up (see [takeHeldCable]). */
        const val CABLE_HOLD_MS = 15_000L

        // Kept here because Android may rebuild the activity while its prompt is up.
        /** The CarPlay car waiting on a permission, while Android asks for it. */
        var allowingCar: String? = null
        var allowingTapped = false
        /** Said no once: the car's next calls don't bring the prompt back, only a tap does. */
        var refusedCar = false
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())


    private var descriptor: ParcelFileDescriptor? = null
    /** The wireless session's socket, when the car came over Wi-Fi instead of USB. */
    private var wirelessSocket: java.net.Socket? = null
    private var runner: GearslipRunner? = null
    private var screenProjector: ScreenProjector? = null
    private var worker: Thread? = null

    /** The encoder's input Surface, kept so the car's picture can be switched to the mirror. */
    private var surface: Surface? = null
    private var frameWidth = 0
    private var frameHeight = 0
    private var frameDensity = 0
    private var frameRate = 0

    /**
     * Screen capture always begins with a consent dialog, which only an activity can show -
     * so the car UI asks, and the request surfaces here on the phone.
     */
    private val captureConsent = registerForActivityResult(StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            MirrorService.start(this, result.resultCode, data)
        } else {
            GearslipLog.w("screen capture consent declined")
        }
    }

    /** Media audio needs the microphone permission (a platform rule for playback capture) first. */
    private val audioPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) askAudioCapture()
        else if (!shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO)) {
            // Refused twice: Android now says no without showing anything, so the phone must.
            GearslipLog.w("audio: record permission blocked - Android no longer asks")
            CarAudio.micBlocked()
            micBlockedNotice.value = true
        } else {
            GearslipLog.w("audio: record permission declined")
            CarAudio.denied()
        }
    }

    private val audioConsent = registerForActivityResult(StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            AudioCaptureService.start(this, result.resultCode, data)
        } else {
            GearslipLog.w("audio: capture consent declined")
            CarAudio.denied()
            if (!CarSettings.audioChoiceAsked) offerBluetooth.value = true
        }
    }

    /** Raised when the microphone permission is blocked; see [MicBlockedDialog]. */
    private val micBlockedNotice = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Raised once, after the first "no" to the capture dialog; see [AudioChoiceDialog]. */
    private val offerBluetooth = kotlinx.coroutines.flow.MutableStateFlow(false)

    private val detachReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == UsbManager.ACTION_USB_ACCESSORY_DETACHED) {
                GearslipLog.w("accessory detached")
                deferredAccessory = null
                mainHandler.removeCallbacks(cableHold)
                // A wireless session has no accessory to lose; leave it running.
                if (wirelessSocket == null) closeAccessory("the cable was unplugged", goodbye = false)
            }
        }
    }

    /** A cable the car offered while wireless came first; opened if wireless gives up or takes too long. */
    private var deferredAccessory: UsbAccessory? = null
    private val cableHold = Runnable { takeHeldCable() }

    /** The last known car seen over Bluetooth, for falling back to wireless when the cable fails. */
    private var nearbyCar: String? = null

    /** Cable first: the wait for a cable before a car seen over Bluetooth goes wireless. */
    private var cableWait: Runnable? = null

    /** Android's answer to [requestCable]: open the cable if the driver allowed it. */
    private val cablePermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_CABLE_PERMISSION) return
            val accessory = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
            if (accessory != null && intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                GearslipLog.i("cable: allowed")
                start(accessory)
            } else {
                GearslipLog.w("cable: Android's dialog was declined")
            }
        }
    }

    /** Android's one-time "Allow" for a car to connect by itself; see [WirelessAuto]. */
    private var approvingCar: String? = null

    /** A Works with Gearslip badge link the phone opened; its app's page shows over Home. */
    private val badgeLink = kotlinx.coroutines.flow.MutableStateFlow<Uri?>(null)

    /** Whether the phone showed Gearslip when the car's intent arrived; see [stepAside]. */
    private var shownOnPhone = false
    private var stepAsideOnVideo = false
    private val carApproval = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val address = approvingCar ?: return@registerForActivityResult
        approvingCar = null
        if (result.resultCode == RESULT_OK) app.seb3thehacker.gearslip.wireless.WirelessAuto.approved(this, address)
        else app.seb3thehacker.gearslip.wireless.WirelessAuto.declined(this, address)
    }

    private val carPermissions = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val address = allowingCar ?: return@registerForActivityResult
        allowingCar = null
        // Empty: another prompt was up, so the driver never saw this one.
        if (result.isEmpty()) return@registerForActivityResult
        val missing = app.seb3thehacker.gearslip.applecar.AppleCarPermissions.missing(this)
        if (missing.isEmpty()) {
            refusedCar = false
            connectToCallingCar(address)
            return@registerForActivityResult
        }
        refusedCar = true
        GearslipLog.w("auto-connect: CarPlay still needs ${missing.joinToString { it.substringAfterLast('.') }}")
        // Android no longer shows the prompt: the app's settings are the only place left to allow it.
        if (allowingTapped && missing.none(::shouldShowRequestPermissionRationale)) {
            runCatching {
                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
        }
    }

    private fun allowCar(address: String, tapped: Boolean) {
        if (!tapped && (allowingCar != null || refusedCar)) return
        allowingCar = address
        allowingTapped = tapped
        carPermissions.launch(app.seb3thehacker.gearslip.applecar.AppleCarPermissions.ask)
    }

    /** A CarPlay car whose first drive is under way, to ask whether it may connect by itself. */
    private var askAboutCar: android.bluetooth.BluetoothDevice? = null

    /** Only while Gearslip is on screen: Android opens its dialog from nowhere else. */
    private fun askAboutNewCar() {
        val device = askAboutCar?.takeIf { shownOnPhone } ?: return
        askAboutCar = null
        app.seb3thehacker.gearslip.wireless.WirelessAuto.connectedByHand(this, device)
    }

    /** Setting Gearslip as the phone's caller ID and spam app - what lets it decline a ringing call. */
    private val callScreeningRole = registerForActivityResult(StartActivityForResult()) { result ->
        if (result.resultCode != RESULT_OK) GearslipLog.w("calls: call screening role declined")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Location, calendar, the phone/contacts group, and the microphone are asked for one at
        // a time by PermissionsSetupScreen instead of here, each only after the driver taps
        // Allow on a screen explaining what it is for. Firing them all from onCreate, unprompted,
        // is both a bad first impression and unreliable: Android does not consistently show more
        // than one system permission dialog fired back-to-back, which was silently dropping some.
        enableEdgeToEdge()

        GearslipLog.init(this)
        GearslipLog.installCrashHandler()
        GearslipLog.i("Gearslip ready")
        app.seb3thehacker.gearslip.audio.AudioCaptureService.restoreSpeakerIfLeftMuted(this)
        app.seb3thehacker.gearslip.shizuku.ShizukuSetup.init(this)
        app.seb3thehacker.gearslip.wireless.WirelessLink.onConnected = { socket ->
            runOnUiThread { startWireless(socket) }
        }
        app.seb3thehacker.gearslip.wireless.WirelessLink.sessionIdle = { runner?.idle ?: true }
        app.seb3thehacker.gearslip.wireless.WirelessLink.onGaveUp = { runOnUiThread { fallBackToCable() } }
        // CarPlay cars (beta): the session draws through this activity, like an Android Auto one.
        app.seb3thehacker.gearslip.applecar.AppleCarLink.projection = this
        app.seb3thehacker.gearslip.applecar.AppleCarLink.onStarting = { closeAccessory("a CarPlay connection takes over") }
        app.seb3thehacker.gearslip.applecar.AppleCarLink.onCarCalling = { address -> runOnUiThread { connectToCallingCar(address) } }
        app.seb3thehacker.gearslip.applecar.AppleCarLink.onProjecting = { device ->
            runOnUiThread {
                askAboutCar = device
                askAboutNewCar()
            }
        }
        app.seb3thehacker.gearslip.applecar.AppleCarLink.init(this)
        CableLink.connect = { runOnUiThread { connectCableByHand() } }
        app.seb3thehacker.gearslip.wireless.WirelessAuto.showApproval = { chooser, address ->
            runOnUiThread {
                approvingCar = address
                carApproval.launch(androidx.activity.result.IntentSenderRequest.Builder(chooser).build())
            }
        }
        CarSettings.init(this)
        // Before any car connects: CarServices only starts once the car shows Gearslip's screen,
        // and a car that waits to know the phone before it shows it would never hear (issue #43).
        app.seb3thehacker.gearslip.car.CarBluetooth.init(this)
        // Before any car connects too: many cars drop Bluetooth music the moment a session
        // starts, and on a cable's first connection this was too late to see it (issue #57).
        app.seb3thehacker.gearslip.car.BluetoothAudioCheck.init(this)
        app.seb3thehacker.gearslip.browser.BrowserSettings.init(this)
        AppSettings.applyGearslipEnabled(this)
        // A capture that died without tidying up would leave notifications exposed to every
        // later screen share. Nothing is capturing if the service is not running, so undo it.
        if (!app.seb3thehacker.gearslip.audio.AudioCaptureService.running) {
            app.seb3thehacker.gearslip.audio.ScreenShareGuard.restore(this)
        }
        Prefetch.warm(this)
        CarEnvironment.setPhoneTheme(resources.configuration)

        setContent {
            GearslipTheme {
                GearslipApp(onDisconnect = {
                    app.seb3thehacker.gearslip.applecar.AppleCarLink.disconnectedByHand()
                    // Or the wait for a cable would end by connecting again.
                    cableWait?.let(mainHandler::removeCallbacks)
                    cableWait = null
                    closeAccessory("Disconnect was pressed on the phone")
                }, onRequestCallScreening = ::requestCallScreeningRole)
                val offer by offerBluetooth.collectAsState()
                if (offer) {
                    fun close() {
                        CarSettings.markAudioChoiceAsked()
                        offerBluetooth.value = false
                    }
                    app.seb3thehacker.gearslip.ui.AudioChoiceDialog(
                        onUseBluetooth = {
                            CarSettings.setPipeAudio(false)
                            close()
                        },
                        onKeepAsking = ::close,
                    )
                }
                val link by badgeLink.collectAsState()
                app.seb3thehacker.gearslip.ui.rememberLinkedApp(link)?.let { page ->
                    app.seb3thehacker.gearslip.ui.AppPage(page, onDismiss = { badgeLink.value = null })
                }
                val vpnCar by app.seb3thehacker.gearslip.wireless.WirelessLink.vpnWarning.collectAsState()
                vpnCar?.let { car ->
                    app.seb3thehacker.gearslip.ui.VpnDialog(
                        car,
                        onDismiss = app.seb3thehacker.gearslip.wireless.WirelessLink::dismissVpnWarning,
                    )
                }
                val micNotice by micBlockedNotice.collectAsState()
                if (micNotice) {
                    app.seb3thehacker.gearslip.ui.MicBlockedDialog(
                        onOpenSettings = {
                            micBlockedNotice.value = false
                            startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
                            )
                        },
                        onDismiss = { micBlockedNotice.value = false },
                    )
                }
            }
        }

        PhoneMirror.onStartRequested = { runOnUiThread { requestCapture() } }
        PhoneMirror.onTokenReady = { token -> runOnUiThread { showMirror(token) } }
        PhoneMirror.onEnded = { runOnUiThread { showCarUi() } }
        CarAudio.appContext = applicationContext
        CarAudio.onConsentRequested = { runOnUiThread { requestAudioCapture() } }

        registerReceiver(detachReceiver, IntentFilter(UsbManager.ACTION_USB_ACCESSORY_DETACHED), RECEIVER_NOT_EXPORTED)
        registerReceiver(cablePermissionReceiver, IntentFilter(ACTION_CABLE_PERMISSION), RECEIVER_NOT_EXPORTED)
        handleIntent(intent)
    }

    // The manifest opts out of recreation on uiMode changes, so a light/dark switch on the phone
    // arrives here, and the car UI follows it.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        CarEnvironment.setPhoneTheme(newConfig)
    }

    // Throttled inside Prefetch, so this only does work if the last run was a while ago.
    override fun onStart() {
        super.onStart()
        Prefetch.warm(this)
        UsageStats.onAppOpened(this)
        app.seb3thehacker.gearslip.update.UpdateChecker.onAppOpened(this)
        // Back from the app's settings with the microphone turned on: try car audio again.
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            CarAudio.micAllowed()
        }
    }

    override fun onResume() {
        super.onResume()
        shownOnPhone = true
        app.seb3thehacker.gearslip.speech.MicKeepAlive.retry(this)
        // A certificate set up or removed since, or the car system changed: the cable follows.
        AppSettings.applyGearslipEnabled(this)
        askAboutNewCar()
    }

    override fun onStop() {
        super.onStop()
        shownOnPhone = false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        app.seb3thehacker.gearslip.wireless.WirelessLink.onConnected = null
        app.seb3thehacker.gearslip.wireless.WirelessLink.sessionIdle = null
        app.seb3thehacker.gearslip.wireless.WirelessLink.onGaveUp = null
        app.seb3thehacker.gearslip.applecar.AppleCarLink.onStarting = null
        app.seb3thehacker.gearslip.applecar.AppleCarLink.onCarCalling = null
        app.seb3thehacker.gearslip.applecar.AppleCarLink.onProjecting = null
        CableLink.connect = null
        mainHandler.removeCallbacks(cableHold)
        cableWait?.let(mainHandler::removeCallbacks)
        cableWait = null
        app.seb3thehacker.gearslip.wireless.WirelessAuto.showApproval = null
        runCatching { unregisterReceiver(detachReceiver) }
        runCatching { unregisterReceiver(cablePermissionReceiver) }
        PhoneMirror.onStartRequested = null
        PhoneMirror.onTokenReady = null
        PhoneMirror.onEnded = null
        CarAudio.onConsentRequested = null
        CarAudio.release()
        PhoneMirror.requestStop()
        closeAccessory("Gearslip's screen on the phone closed")
        if (app.seb3thehacker.gearslip.applecar.AppleCarLink.projection === this) {
            app.seb3thehacker.gearslip.applecar.AppleCarLink.projection = null
        }
        GearslipLog.flush()
    }

    /** Launches the system dialog that offers Gearslip the call-screening role, if it isn't held already. */
    private fun requestCallScreeningRole() {
        val roleManager = getSystemService(android.app.role.RoleManager::class.java)
        if (roleManager == null || !roleManager.isRoleAvailable(android.app.role.RoleManager.ROLE_CALL_SCREENING)) {
            GearslipLog.w("calls: call screening role unavailable on this phone")
            return
        }
        if (roleManager.isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING)) return
        runCatching {
            callScreeningRole.launch(roleManager.createRequestRoleIntent(android.app.role.RoleManager.ROLE_CALL_SCREENING))
        }.onFailure { GearslipLog.e("could not ask for the call screening role", it) }
    }

    // --- Media audio --------------------------------------------------------------------

    private fun requestAudioCapture() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            askAudioCapture()
        } else {
            audioPermission.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun askAudioCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        // The whole screen, so the dialog offers no app to pick: sharing one app brings that app
        // in front, and the capture service then starts from the background, where Android won't
        // let it claim the microphone for voice replies.
        val intent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        runCatching { audioConsent.launch(intent) }
            .onFailure {
                GearslipLog.e("could not ask for audio capture", it)
                CarAudio.denied()
            }
    }

    // --- Phone mirroring ----------------------------------------------------------------

    private fun requestCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        // The whole screen, so the dialog doesn't make the driver pick an app again after
        // tapping one in the car.
        val intent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        runCatching { captureConsent.launch(intent) }
            .onFailure { GearslipLog.e("could not ask for screen capture", it) }
    }

    /** A Surface has a single producer, so our own display must go before the mirror arrives. */
    private fun showMirror(token: MediaProjection) {
        val target = surface ?: return
        screenProjector?.stop()
        screenProjector = null
        PhoneMirror.begin(token, target, frameWidth, frameHeight, frameDensity)
        if (PhoneMirror.active.value) PhoneMirror.launchPending(this) else showCarUi()
    }

    private fun showCarUi() {
        val target = surface ?: return
        if (screenProjector != null) return
        val projector = ScreenProjector(this).also { screenProjector = it }
        // The frame's density, not frameDensity: that stays the car's own, for the phone mirror.
        projector.start(target, frameWidth, frameHeight, CarEnvironment.frame.value.densityDpi, frameRate) { CarUi() }
    }

    /**
     * Sends a head-unit touch to the phone. Anything landing on the mirror's letterbox padding
     * maps to nothing on the phone and is dropped rather than clamped onto a screen edge.
     */
    private fun relayTouch(action: Int, x: Float, y: Float) {
        val point = PhoneMirror.mapToPhone(this, x, y)
        if (point == null) {
            // The letterbox bars belong to no window, which makes them a safe way back: a tap
            // on the padding leaves the mirror and returns the car to Gearslip's own UI.
            if (action == MotionEvent.ACTION_UP) PhoneMirror.requestStop()
            return
        }
        val relay = TouchRelayService.instance ?: return
        when (action) {
            MotionEvent.ACTION_DOWN -> relay.down(point.x, point.y)
            MotionEvent.ACTION_MOVE -> relay.move(point.x, point.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> relay.up(point.x, point.y)
        }
    }

    private fun handleIntent(intent: Intent?) {
        intent?.data?.takeIf { intent.action == Intent.ACTION_VIEW && app.seb3thehacker.gearslip.ui.WorksWith.isBadgeLink(it) }?.let {
            badgeLink.value = it
            return
        }
        // Debug builds only: opens the audio choice for a look, without turning down a real prompt.
        if (BuildConfig.DEV_BUILD && intent?.getBooleanExtra("show_audio_choice", false) == true) offerBluetooth.value = true
        if ((intent?.action == app.seb3thehacker.gearslip.wireless.WirelessAuto.ACTION_CAR_NEARBY ||
                intent?.action == app.seb3thehacker.gearslip.applecar.CarCallNotice.ACTION_ANSWER) &&
            !app.seb3thehacker.gearslip.wireless.WirelessAuto.isOurs(this, intent)
        ) {
            GearslipLog.w("auto-connect: another app asked to connect to a car - ignored")
            return
        }
        if (intent?.action == app.seb3thehacker.gearslip.wireless.WirelessAuto.ACTION_CAR_NEARBY) {
            stepAsideOnVideo = !shownOnPhone
            connectToNearbyCar(intent.getStringExtra(app.seb3thehacker.gearslip.wireless.WirelessAuto.EXTRA_ADDRESS))
            return
        }
        if (intent?.action == app.seb3thehacker.gearslip.applecar.CarCallNotice.ACTION_ANSWER) {
            val address = intent.getStringExtra(app.seb3thehacker.gearslip.wireless.WirelessAuto.EXTRA_ADDRESS) ?: return
            if (app.seb3thehacker.gearslip.applecar.AppleCarPermissions.allowed(this)) connectToCallingCar(address) else allowCar(address, tapped = true)
            return
        }
        if (intent?.action != UsbManager.ACTION_USB_ACCESSORY_ATTACHED) return
        // Switched off in Settings: the system shouldn't route the car here at all, but if it
        // does, leave the accessory alone.
        if (!AppSettings.gearslipEnabled(this)) {
            GearslipLog.i("accessory attached, but Gearslip is switched off - not connecting")
            return
        }
        if (AppSettings.usbWaitsForCert(this)) {
            GearslipLog.i("accessory attached, but CarPlay is chosen and there's no certificate for the cable - not connecting")
            return
        }
        val accessory = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
        if (accessory == null) {
            GearslipLog.e("attach intent carried no accessory")
            SessionStatus.failed("Accessory missing", "The system reported a USB attach but did not include the accessory.")
            return
        }
        // Any app can send this activity an attach intent naming an accessory it made up, which
        // would end the session that's running: only the accessory that's plugged in counts.
        if (!pluggedIn(accessory)) {
            GearslipLog.w("attach intent named an accessory that isn't plugged in - ignored")
            return
        }
        if (!AppSettings.cableEnabled(this)) {
            GearslipLog.i("accessory attached, but the cable is switched off - not connecting")
            return
        }
        GearslipLog.i("accessory attached by the system")
        if (AppSettings.connectionOrder(this) == AppSettings.ConnectionOrder.WIRELESS_FIRST && wirelessActive()) {
            GearslipLog.i("wireless comes first and is on it - holding the cable back")
            deferredAccessory = accessory
            // A car may announce the same cable again: the first announcement starts the clock.
            if (!mainHandler.hasCallbacks(cableHold)) mainHandler.postDelayed(cableHold, CABLE_HOLD_MS)
            return
        }
        stepAsideOnVideo = !shownOnPhone
        // The attach intent usually carries the permission with it, but not always: on some
        // phones (a Samsung on Android 17, #169) a re-attach delivered to the running activity
        // comes without it, so ask Android then instead of assuming.
        openCable(accessory)
    }

    /** A wireless session, or its start-up, is under way. */
    private fun wirelessActive(): Boolean =
        wirelessSessionRunning() || app.seb3thehacker.gearslip.wireless.WirelessLink.busy

    /**
     * A session runs on [wirelessSocket]. The socket alone doesn't say: one the car ended stays
     * set until Gearslip ends a session itself, and held a plugged-in cable back for good.
     */
    private fun wirelessSessionRunning(): Boolean = wirelessSocket != null && worker?.isAlive == true

    /**
     * [accessory] is the one plugged in, compared by what it says it is: [UsbAccessory.equals]
     * also reads the serial number, which Android only gives an app it has given the accessory.
     */
    private fun pluggedIn(accessory: UsbAccessory): Boolean {
        val attached = CableLink.attached(this) ?: return false
        return attached.manufacturer == accessory.manufacturer && attached.model == accessory.model &&
            attached.version == accessory.version && attached.description == accessory.description &&
            attached.uri == accessory.uri
    }

    /** Wireless gave up before reaching the car: use the cable if there is one. */
    private fun fallBackToCable() {
        if (!AppSettings.gearslipEnabled(this) || !AppSettings.cableEnabled(this) || AppSettings.usbWaitsForCert(this)) return
        if (descriptor != null || wirelessSessionRunning()) return
        val accessory = deferredAccessory ?: CableLink.attached(this) ?: return
        deferredAccessory = null
        GearslipLog.i("wireless gave up - trying the cable")
        openCable(accessory)
    }

    /**
     * The wireless start-up has had [CABLE_HOLD_MS] with a cable waiting: take the cable. A car
     * stops listening on a cable left unopened, and only a replug brought it back (issue #270).
     */
    private fun takeHeldCable() {
        if (deferredAccessory == null || descriptor != null || wirelessSessionRunning()) return
        GearslipLog.i("wireless is taking too long - stopping it for the cable")
        app.seb3thehacker.gearslip.wireless.WirelessLink.stop(this)
        stepAsideOnVideo = !shownOnPhone
        fallBackToCable()
    }

    /** Home's Connect with cable. */
    private fun connectCableByHand() {
        if (!AppSettings.gearslipEnabled(this) || AppSettings.usbWaitsForCert(this)) return
        val accessory = deferredAccessory ?: CableLink.attached(this)
        if (accessory == null) {
            GearslipLog.w("cable: nothing is plugged in")
            return
        }
        deferredAccessory = null
        GearslipLog.i("cable: connecting by hand")
        openCable(accessory)
    }

    /** Opens [accessory], first asking Android when the car didn't hand it over itself. */
    private fun openCable(accessory: UsbAccessory) {
        // No car takes the phone without one, so say that instead of letting the car turn it down.
        if (!CertProvider.hasAnyCert(this)) {
            SessionStatus.failed("No certificate", "Android Auto won't connect without a certificate. Set one up, then plug in again.")
            return
        }
        val manager = getSystemService(UsbManager::class.java)
        if (manager.hasPermission(accessory)) {
            start(accessory)
            return
        }
        GearslipLog.i("cable: asking Android for the car's USB connection")
        val reply = android.app.PendingIntent.getBroadcast(
            this,
            0,
            Intent(ACTION_CABLE_PERMISSION).setPackage(packageName),
            android.app.PendingIntent.FLAG_MUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.requestPermission(accessory, reply)
    }

    /** A known car came up over Bluetooth: connect wirelessly, unless USB or another try is already on it. */
    private fun connectToNearbyCar(address: String?) {
        if (address == null) return
        if (!AppSettings.gearslipEnabled(this)) {
            GearslipLog.i("auto-connect: Gearslip is switched off - not connecting")
            return
        }
        nearbyCar = address
        if (!AppSettings.wirelessAutoConnect(this)) {
            GearslipLog.i("auto-connect: wireless auto-connect is off - leaving the car's Bluetooth alone")
            return
        }
        if (app.seb3thehacker.gearslip.car.CarSettings.carPlay && app.seb3thehacker.gearslip.applecar.AppleCarLink.heldByDisconnect()) {
            GearslipLog.i("auto-connect: Disconnect was pressed - not connecting")
            return
        }
        if (descriptor != null) {
            GearslipLog.i("auto-connect: the car is on USB already - staying on USB")
            return
        }
        // Cable first: give a cable the car may be bringing up a moment to show, and take it if it does.
        if (AppSettings.connectionOrder(this) == AppSettings.ConnectionOrder.CABLE_FIRST && AppSettings.cableEnabled(this)) {
            CableLink.attached(this)?.let { cable ->
                GearslipLog.i("auto-connect: cable first, and one is plugged in - using it")
                openCable(cable)
                return
            }
            cableWait?.let(mainHandler::removeCallbacks)
            val wait = Runnable {
                cableWait = null
                connectWireless(address)
            }
            cableWait = wait
            GearslipLog.i("auto-connect: cable first - waiting ${CABLE_GRACE_MS / 1000} s for one")
            mainHandler.postDelayed(wait, CABLE_GRACE_MS)
            return
        }
        connectWireless(address)
    }

    /**
     * A CarPlay car called the phone itself. It is waiting on the line, so there's no wait for a
     * cable as in [connectToNearbyCar], only a check for one that is already in.
     */
    private fun connectToCallingCar(address: String) {
        nearbyCar = address
        if (AppSettings.connectionOrder(this) == AppSettings.ConnectionOrder.CABLE_FIRST && AppSettings.cableEnabled(this) &&
            CableLink.attached(this) != null
        ) {
            GearslipLog.i("auto-connect: cable first, and one is plugged in - leaving the car's call")
            return
        }
        cableWait?.let(mainHandler::removeCallbacks)
        cableWait = null
        stepAsideOnVideo = !shownOnPhone
        connectWireless(address)
    }

    /** The wireless half of [connectToNearbyCar], also reached after the cable-first wait. */
    private fun connectWireless(address: String) {
        if (descriptor != null) {
            GearslipLog.i("auto-connect: the car is on USB already - staying on USB")
            return
        }
        // Only a session that's still running counts. One the car ended (a ByeBye, a dropped
        // network) leaves its runner behind, since only Gearslip ending a session clears it, and
        // that used to make every later auto-connect quietly do nothing.
        if (worker?.isAlive == true || app.seb3thehacker.gearslip.wireless.WirelessLink.busy) {
            GearslipLog.i("auto-connect: a session is already running")
            return
        }
        // A CarPlay car often speaks Android Auto too; starting both makes it hand its Wi-Fi to
        // one and turn the other away.
        if (app.seb3thehacker.gearslip.applecar.AppleCarLink.active) {
            GearslipLog.i("auto-connect: a CarPlay session is running - leaving Android Auto alone")
            return
        }
        if (runner != null) closeAccessory("a wireless connection takes over", stopWireless = false)
        if (checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            GearslipLog.w("auto-connect: needs the Nearby devices permission")
            return
        }
        val adapter = getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter
        val device = adapter?.let { runCatching { it.getRemoteDevice(address) }.getOrNull() }
        if (device == null) {
            GearslipLog.w("auto-connect: Bluetooth couldn't hand over the car")
            return
        }
        // The driver's choice on Home decides the protocol; the cable always stays Android Auto.
        if (app.seb3thehacker.gearslip.car.CarSettings.carPlay) {
            if (!app.seb3thehacker.gearslip.applecar.AppleCarPermissions.allowed(this)) {
                GearslipLog.w("auto-connect: CarPlay needs a permission it doesn't have - asking for it")
                // Off screen, a prompt would come out of nowhere or not at all, so a notice comes first.
                if (shownOnPhone || !app.seb3thehacker.gearslip.applecar.CarCallNotice.show(this, address, needsPermission = true)) allowCar(address, tapped = false)
                return
            }
            GearslipLog.i("auto-connect: connecting over CarPlay, as chosen on Home")
            val name = app.seb3thehacker.gearslip.wireless.WirelessLink.name(device)
            app.seb3thehacker.gearslip.applecar.AppleCarLink.start(this, device, name)
            return
        }
        if (!CertProvider.hasAnyCert(this)) {
            GearslipLog.i("auto-connect: no certificate set up - not connecting")
            return
        }
        GearslipLog.i("auto-connect: connecting")
        app.seb3thehacker.gearslip.wireless.WirelessLink.start(this, device)
    }

    private fun start(accessory: UsbAccessory) {
        // A fresh ATTACHED intent means the system wants a new session, whatever state the old
        // one is in - closing first guarantees openAccessory() below never fights a descriptor
        // this same process forgot to release. The old worker thread often isn't alive by this
        // point anyway (its read loop already died when the head unit dropped the transport),
        // but the accessory it opened was never explicitly closed, which is what actually blocks
        // a re-open - a dead thread does not release the file descriptor on its own.
        // The cable is here, so a cable-first wait for it is over.
        cableWait?.let(mainHandler::removeCallbacks)
        cableWait = null
        closeAccessory("a new cable connection replaces it")
        SessionStatus.setRoute(SessionStatus.Route.ANDROID_AUTO_USB)
        describe(accessory)

        val manager = getSystemService(UsbManager::class.java)
        val pfd = try {
            manager.openAccessory(accessory)
        } catch (e: SecurityException) {
            GearslipLog.e("openAccessory refused - Android hasn't given Gearslip the car's USB connection", e)
            SessionStatus.failed("USB permission missing", "Android didn't let Gearslip open the car's USB connection. Unplug the cable and plug it in again, then allow Gearslip when asked.")
            return
        } catch (e: IllegalArgumentException) {
            // AOSP's answer for an accessory that isn't the one plugged in, or one already gone.
            GearslipLog.e("openAccessory refused - that accessory isn't plugged in", e)
            SessionStatus.failed("Accessory unavailable", "Gearslip couldn't open the car's USB connection. Unplug the cable and plug it in again.")
            return
        }
        if (pfd == null) {
            GearslipLog.e("openAccessory returned null - the session was claimed by someone else")
            SessionStatus.failed("Accessory unavailable", "Another app claimed the USB accessory before Gearslip could open it.")
            // The cable didn't work out; a known car nearby can still go wireless.
            nearbyCar?.takeIf { AppSettings.wirelessAutoConnect(this) }?.let {
                GearslipLog.i("cable failed - trying wireless")
                connectWireless(it)
            }
            return
        }
        descriptor = pfd

        val runner = GearslipRunner(
            input = FileInputStream(pfd.fileDescriptor),
            output = FileOutputStream(pfd.fileDescriptor),
            identityProvider = { CertProvider.load(this) },
            projection = this,
            vehicleProfileFor = { info -> VehicleProfiles.find(VehicleProfiles.load(this), info) },
            phoneIcons = { PhoneIcons.pngs(this) },
        )
        runner.onEnded = { endedByCar(runner) }
        this.runner = runner
        worker = Thread { runner.run() }.apply { name = "gearslip"; start() }
        holdLocation()
    }

    /** A wireless session: the same runner, on the socket [WirelessLink] opened to the car. */
    private fun startWireless(socket: java.net.Socket) {
        closeAccessory("a wireless connection replaces it", stopWireless = false)
        if (!AppSettings.gearslipEnabled(this)) {
            GearslipLog.i("wireless: Gearslip is switched off - not connecting")
            runCatching { socket.close() }
            return
        }
        GearslipLog.i("wireless: starting a session over Wi-Fi to ${socket.inetAddress?.hostAddress}:${socket.port}")
        wirelessSocket = socket
        val runner = GearslipRunner(
            input = socket.getInputStream(),
            output = socket.getOutputStream(),
            identityProvider = { CertProvider.load(this) },
            projection = this,
            vehicleProfileFor = { info -> VehicleProfiles.find(VehicleProfiles.load(this), info) },
            wireless = true,
            phoneIcons = { PhoneIcons.pngs(this) },
        )
        runner.onEnded = { endedByCar(runner) }
        this.runner = runner
        worker = Thread { runner.run() }.apply { name = "gearslip"; start() }
        holdLocation()
    }

    /**
     * The car ended [runner]'s session: a goodbye, a dropped link or a rejection. Torn down as if
     * Gearslip had ended it, or the car screen, the encoder and the location service ran on in
     * the driver's pocket. The car's Bluetooth stays, so a car that asks again gets a new session.
     */
    private fun endedByCar(runner: GearslipRunner) {
        runOnUiThread {
            if (this.runner !== runner) return@runOnUiThread
            val wireless = wirelessSocket != null
            closeAccessory("the car ended the session", goodbye = false, stopWireless = false)
            if (wireless) app.seb3thehacker.gearslip.wireless.WirelessLink.sessionEnded(this)
        }
    }

    /** Whether this session holds [app.seb3thehacker.gearslip.host.LocationKeepAlive]. */
    private var holdingLocation = false

    /**
     * Android lets a foreground service started from the background use location only in the few
     * seconds after one of the app's screens opens. The car just opened this one, so take the
     * location service now: a map bound later, with the phone already locked, got no position.
     */
    private fun holdLocation() {
        if (holdingLocation) return
        holdingLocation = true
        app.seb3thehacker.gearslip.host.LocationKeepAlive.acquire(this) {}
    }

    private fun describe(accessory: UsbAccessory) {
        GearslipLog.i("accessory: manufacturer=${accessory.manufacturer} model=${accessory.model}")
        GearslipLog.i("           version=${accessory.version} description=${accessory.description}")
    }

    /**
     * Ends the session, wired or wireless, for [why], which goes to the log. [goodbye] tells a car
     * still in the session first (see [GearslipRunner.stop]); [stopWireless] also drops the car's
     * Bluetooth and Wi-Fi.
     */
    private fun closeAccessory(why: String, goodbye: Boolean = true, stopWireless: Boolean = true) {
        app.seb3thehacker.gearslip.applecar.AppleCarLink.stop(why)
        runner?.stop(why, goodbye)
        SessionReport.print()
        runCatching { descriptor?.close() }
        descriptor = null
        runCatching { wirelessSocket?.close() }
        wirelessSocket = null
        if (stopWireless) app.seb3thehacker.gearslip.wireless.WirelessLink.stop(this)
        runner = null
        if (holdingLocation) {
            holdingLocation = false
            app.seb3thehacker.gearslip.host.LocationKeepAlive.release(this)
        }
    }

    // --- Projection ---------------------------------------------------------------------

    /**
     * The car opens Gearslip on the phone, since Android hands a USB car only to an activity and
     * auto-connect has to start one too. Once the car's screen is up, go back to whatever the
     * phone showed, as Home would; the session carries on as it does with the phone locked. A
     * question for the driver keeps Gearslip in front, and so does the phone already showing it.
     */
    private fun stepAside() {
        stepAsideOnVideo = false
        if (offerBluetooth.value || micBlockedNotice.value || approvingCar != null) return
        GearslipLog.i("the car's screen is up - moving Gearslip off the phone's screen")
        moveTaskToBack(true)
    }

    override fun onSurfaceReady(surface: Surface, width: Int, height: Int, densityDpi: Int, frameRate: Int) {
        runOnUiThread {
            this.surface = surface
            frameWidth = width
            frameHeight = height
            frameDensity = densityDpi
            this.frameRate = frameRate
            CarEnvironment.frameRate = frameRate
            CarEnvironment.setDisplay(width, height, densityDpi)
            CarEnvironment.start(this)
            // A new connection: phone apps on the car screen wait for the phone to be unlocked again.
            app.seb3thehacker.gearslip.car.PhoneAppUnlock.carConnected(this)
            showCarUi()
            if (stepAsideOnVideo) stepAside()
            app.seb3thehacker.gearslip.car.CarKeys.focusSink = { code, down ->
                runOnUiThread { screenProjector?.dispatchKey(code, down) }
            }
        }
    }

    private class PendingTouch(val action: Int, val actionIndex: Int, val points: List<TouchPoint>, val eventTime: Long)

    private val pendingTouches = java.util.concurrent.ConcurrentLinkedQueue<PendingTouch>()
    private val touchDrainPosted = java.util.concurrent.atomic.AtomicBoolean(false)

    private val drainTouches = Runnable {
        touchDrainPosted.set(false)
        while (true) {
            val touch = pendingTouches.poll() ?: break
            // Mirroring drives one phone touch at a time, so it follows the first finger only.
            if (PhoneMirror.active.value) touch.points.firstOrNull()?.let { relayTouch(touch.action, it.x, it.y) }
            else screenProjector?.dispatchTouch(touch.action, touch.actionIndex, touch.points, touch.eventTime)
        }
    }

    override fun onTouch(action: Int, actionIndex: Int, points: List<TouchPoint>, eventTime: Long) {
        // To the front of the main thread's queue: a touch waiting behind other work is lag the
        // driver feels, while the work it jumps ahead of can wait a frame. One drain for all of
        // them, though: posting each touch to the front put an up that came 5 ms after its down
        // (a CarPlay car sends them that close) ahead of it, and the tap never clicked.
        pendingTouches.add(PendingTouch(action, actionIndex, points, eventTime))
        if (touchDrainPosted.compareAndSet(false, true)) mainHandler.postAtFrontOfQueue(drainTouches)
    }

    override fun onStill() {
        screenProjector?.redraw()
    }

    override fun onProjectionStopped() {
        // Before the car UI goes, while the media connection is still up.
        app.seb3thehacker.gearslip.car.CarServices.pausePhoneMedia()
        runOnUiThread {
            PhoneMirror.requestStop()
            app.seb3thehacker.gearslip.car.CarKeys.focusSink = null
            screenProjector?.stop()
            screenProjector = null
            surface = null
            CarEnvironment.stop()
        }
    }
}

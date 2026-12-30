package app.seb3thehacker.gearslip.ui

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.os.Build
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.seb3thehacker.gearslip.AppSettings
import app.seb3thehacker.gearslip.BuildConfig
import app.seb3thehacker.gearslip.CertProvider
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.SessionStatus
import app.seb3thehacker.gearslip.applecar.AppleCarLink
import app.seb3thehacker.gearslip.applecar.AppleCarPermissions
import app.seb3thehacker.gearslip.car.CarBluetooth
import app.seb3thehacker.gearslip.call.CarCalls
import app.seb3thehacker.gearslip.car.CarSettings
import app.seb3thehacker.gearslip.car.CarSystem
import app.seb3thehacker.gearslip.car.Prefetch
import app.seb3thehacker.gearslip.host.AndroidAuto
import app.seb3thehacker.gearslip.speech.SpeechModels
import app.seb3thehacker.gearslip.stats.UsageStats
import app.seb3thehacker.gearslip.update.UpdateChecker
import app.seb3thehacker.gearslip.wireless.WirelessAuto
import app.seb3thehacker.gearslip.wireless.WirelessLink

/** The Calls step: who's calling, the contacts, answering and dialling. */
private val CALLS = arrayOf(
    Manifest.permission.READ_PHONE_STATE,
    Manifest.permission.READ_CALL_LOG,
    Manifest.permission.READ_CONTACTS,
    Manifest.permission.ANSWER_PHONE_CALLS,
    Manifest.permission.CALL_PHONE,
)

/**
 * The Nearby devices step: the car's Bluetooth, for pairing and for connecting wirelessly. Its own
 * step, so declining calls doesn't also block wireless; Android shows one dialog for both.
 */
private val NEARBY = buildList {
    add(Manifest.permission.BLUETOOTH_CONNECT)
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
}.toTypedArray()
// Asked together: Android 12 and later then offer Precise or Approximate in one dialog. The
// car map needs precise, so only that ticks the step.
private val LOCATION = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
private val MIC = arrayOf(Manifest.permission.RECORD_AUDIO)

private fun allowed(context: Context, vararg permissions: String) =
    permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

/** Android Auto's package, when it's installed and still switched on. */
private fun activeAndroidAuto(context: Context): String? =
    AndroidAuto.installedPackage(context)?.takeIf { AndroidAuto.isActive(context, it) }

/** The steps a first drive needs, in the order the footer counts them. */
private enum class Needed { CERT, REACH, ANDROID_AUTO, ADDRESS, PAIR, CALLS, LOCATION }

/** Setup's pages, in order. */
private enum class Page(val title: Int) {
    CERT(R.string.setup_page_cert),
    PERMISSIONS(R.string.setup_page_permissions),
    AUDIO(R.string.setup_page_audio),
    SETTINGS(R.string.setup_page_settings),
}

/**
 * The page setup was on. Kept here rather than in saved state: getting a certificate swaps setup
 * out for its own screen, and coming back should land on the same page.
 */
private var lastPage = Page.CERT

/**
 * First-run setup over four pages: the certificate, permissions, audio, and app settings.
 * No page blocks the way, though Next asks first when Android Auto has no certificate, and the footer counts the steps a first drive still
 * needs. Each step checks itself again whenever the app comes back to the front, so a permission
 * granted in Android's own settings ticks off here too.
 */
@Composable
fun SetupChecklistScreen(onOpenCertSetup: () -> Unit, onRequestCallScreening: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val c = introColors()

    // Bumped on every return to the front and after each permission answer, to re-read the steps.
    var tick by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) tick++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // Permissions Android has stopped asking for: refused, with no reason left to show. Their Allow
    // button opens the app's settings instead, the only place left to turn them on.
    var blocked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val permissionAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) {
            Prefetch.warm(context, force = true)
            CarCalls.start(context)
        }
        val activity = context as? Activity
        blocked = blocked + result.filter { (permission, granted) ->
            !granted && activity?.shouldShowRequestPermissionRationale(permission) == false
        }.keys
        tick++
    }
    val ask = { permissions: Array<String> ->
        if (permissions.any { it in blocked && !allowed(context, it) }) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            }
        } else {
            permissionAsk.launch(permissions)
        }
        Unit
    }

    var needCert by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(lastPage) }
    fun go(to: Page) {
        page = to
        lastPage = to
    }

    val usbAudio by CarSettings.pipeAudio.collectAsState()
    val system by CarSettings.carSystem.collectAsState()
    val carPlay = system == CarSystem.CARPLAY
    // Re-read on each tick; the reads are cheap system lookups.
    val hasCert = remember(tick) { CertProvider.hasAnyCert(context) }
    val androidAuto = remember(tick) { activeAndroidAuto(context) }
    val calls = remember(tick) { allowed(context, *CALLS) }
    val location = remember(tick) { allowed(context, *LOCATION) }
    val reach = remember(tick) { AppleCarPermissions.allowed(context) }
    val address by CarBluetooth.addressKnown.collectAsState()
    val known by AppleCarLink.knownCar.collectAsState()
    // A car since unpaired has to pair again.
    val carPlayCar = remember(tick, known) {
        known?.takeIf { allowed(context, Manifest.permission.BLUETOOTH_CONNECT) }
            ?.let { car -> WirelessLink.pairedDevices(context).firstOrNull { it.address.equals(car, ignoreCase = true) } }
    }
    // The microphone is only for voice and music through Gearslip, so it isn't counted here.
    val needed = buildList {
        // CarPlay needs no certificate: the phone checks the car, not the other way round.
        if (!hasCert && !carPlay) add(Needed.CERT)
        if (carPlay && !reach) add(Needed.REACH)
        if (androidAuto != null) add(Needed.ANDROID_AUTO)
        if (carPlay && !address) add(Needed.ADDRESS)
        if (carPlay && carPlayCar == null) add(Needed.PAIR)
        if (!calls) add(Needed.CALLS)
        if (!location) add(Needed.LOCATION)
    }
    val next = needed.firstOrNull()

    val openAndroidAuto = {
        androidAuto?.let {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", it, null)))
        }
        Unit
    }

    fun finish() {
        lastPage = Page.CERT
        AppSettings.setSeenPermissionsSetup(context)
        // Leaving without answering the usage notes is a no, as on the old guide's last page.
        if (!UsageStats.asked(context)) UsageStats.set(context, false)
        if (!CertProvider.hasAnyCert(context)) AppSettings.setSkippedCertSetup(context)
        onDone()
    }

    val previous = Page.entries.getOrNull(page.ordinal - 1)
    val following = Page.entries.getOrNull(page.ordinal + 1)
    BackHandler(enabled = previous != null) { previous?.let(::go) }

    // A fresh scroll for each page, so the next one opens at its top.
    val scroll = key(page) { rememberScrollState() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        // The header stays put: the page's name, and how far through setup this is, top right.
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(if (page == Page.CERT) R.string.setup_page_car else page.title), color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            )
            PageBar(c, page.ordinal, Page.entries.size)
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(page) {
            Column(
                Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (page) {
                    Page.CERT -> CertPage(c, hasCert, carPlay, androidAuto == null, next, onOpenCertSetup, openAndroidAuto) {
                        CarPlaySteps(c, tick, reach, address, carPlayCar, next, androidAuto == null, openAndroidAuto, ask)
                    }
                    Page.PERMISSIONS -> PermissionsPage(c, tick, calls, location, next, onRequestCallScreening, ask)
                    Page.AUDIO -> AudioPage(c, tick, usbAudio)
                    Page.SETTINGS -> SettingsPage(c, tick) { tick++ }
                }
                Spacer(Modifier.height(8.dp))
            }
            }
            // Shadows where the page runs under the header or the footer, so there's plainly more
            // to scroll to.
            if (scroll.canScrollBackward) ScrollShadow(Modifier.align(Alignment.TopCenter), fromTop = true)
            if (scroll.canScrollForward) ScrollShadow(Modifier.align(Alignment.BottomCenter), fromTop = false)
        }

        if (needCert) {
            NeedCertDialog({ needCert = false }, R.string.certsetup_skip) {
                needCert = false
                following?.let(::go)
            }
        }

        // The footer, always in view: Next, and Back. Next also gets past a page, asking first when
        // Android Auto has no certificate; on the last page, Done ends setup.
        PagerFooter(
            if (following != null) stringResource(R.string.guide_next) else stringResource(R.string.guide_done),
            onNext = {
                if (page == Page.CERT && !hasCert && !carPlay) needCert = true
                else if (following != null) go(following) else finish()
            },
            onBack = previous?.let { { go(it) } },
        )
    }
}

/**
 * The footer of a paged screen, always in view: the main button, and Back under it.
 */
@Composable
internal fun PagerFooter(nextLabel: String, onNext: () -> Unit, onBack: (() -> Unit)?) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 16.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Button(onClick = onNext, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text(nextLabel, style = MaterialTheme.typography.titleMedium)
        }
        if (onBack != null) {
            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.guide_back))
            }
        }
    }
}

/** A dark fade at one edge of the page, darkest at the edge, over whatever has scrolled under it. */
@Composable
internal fun ScrollShadow(modifier: Modifier, fromTop: Boolean) {
    val edge = Color.Black.copy(alpha = 0.45f)
    Box(
        modifier.fillMaxWidth().height(28.dp).background(
            Brush.verticalGradient(if (fromTop) listOf(edge, Color.Transparent) else listOf(Color.Transparent, edge)),
        ),
    )
}

/** A short row of bars, one per page, lit up to the page shown, with "2 of 4" beside it. */
@Composable
internal fun PageBar(c: IntroColors, current: Int, count: Int) {
    // Narrower bars when there are many pages, so the row leaves room for the page's name.
    val bar = if (count > 5) 10.dp else 18.dp
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(count) {
                Box(
                    Modifier.size(width = bar, height = 6.dp).clip(RoundedCornerShape(50))
                        .background(if (it <= current) c.primary else c.outline.copy(alpha = 0.4f)),
                )
            }
        }
        Text(stringResource(R.string.setup_page_of, current + 1, count), color = c.onVariant, style = MaterialTheme.typography.labelMedium)
    }
}

/** The certificate, and Android Auto out of the way: what a car needs to talk to Gearslip at all. */
@Composable
private fun CertPage(
    c: IntroColors, hasCert: Boolean, carPlay: Boolean, androidAutoOff: Boolean, next: Needed?,
    onOpenCertSetup: () -> Unit, openAndroidAuto: () -> Unit, carPlaySteps: @Composable () -> Unit,
) {
    // Which the car speaks comes first: CarPlay needs no certificate, so it takes that step away.
    GroupLabel(c, stringResource(R.string.setup_car_system), first = true)
    AudioCard(
        stringResource(R.string.setup_system_aa), null,
        stringResource(R.string.setup_system_aa_body),
        selected = !carPlay,
    ) { CarSettings.setCarSystem(CarSystem.ANDROID_AUTO) }
    AudioCard(
        stringResource(R.string.apple_connect), null,
        stringResource(R.string.setup_system_carplay_body),
        selected = carPlay, alpha = true,
    ) { CarSettings.setCarSystem(CarSystem.CARPLAY) }
    if (carPlay && !hasCert) {
        androidx.compose.material3.TextButton(onClick = onOpenCertSetup) {
            Text(stringResource(R.string.setup_system_carplay_cert))
        }
    }
    if (carPlay) {
        GroupLabel(c, stringResource(R.string.apple_setup_group))
        carPlaySteps()
    } else {
        GroupLabel(c, stringResource(R.string.setup_for_drive), first = false)
        Step(
            c, done = hasCert, current = next == Needed.CERT,
            title = stringResource(R.string.setup_cert_title),
            doneLine = stringResource(R.string.setup_cert_done),
            body = stringResource(R.string.setup_cert_needed) + " " + stringResource(R.string.setup_cert_body),
            action = stringResource(R.string.setup_cert_action) to onOpenCertSetup,
            doneAction = stringResource(R.string.setup_cert_change) to onOpenCertSetup,
        )
        AndroidAutoStep(c, androidAutoOff, next, openAndroidAuto)
    }
    Spacer(Modifier.height(12.dp))
    Notice(c)
}

@Composable
private fun AndroidAutoStep(c: IntroColors, off: Boolean, next: Needed?, open: () -> Unit) {
    Step(
        c, done = off, current = next == Needed.ANDROID_AUTO,
        title = stringResource(R.string.guide_android_auto_title).removeSuffix("."),
        doneLine = stringResource(R.string.setup_aa_done),
        body = stringResource(R.string.guide_android_auto_body),
        action = stringResource(R.string.guide_open_android_auto) to open,
    )
}

/**
 * What a CarPlay car needs, in order. Pairing comes last and waits for the rest: the car calls
 * the phone the moment they pair, and that first call should find everything ready.
 */
@Composable
private fun CarPlaySteps(
    c: IntroColors, tick: Int, reach: Boolean, address: Boolean, car: BluetoothDevice?, next: Needed?,
    androidAutoOff: Boolean, openAndroidAuto: () -> Unit, ask: (Array<String>) -> Unit,
) {
    val context = LocalContext.current
    val help = rememberAddressHelp()
    var picking by remember { mutableStateOf(false) }
    Step(
        c, done = reach, current = next == Needed.REACH,
        title = stringResource(R.string.apple_setup_reach), doneLine = stringResource(R.string.setup_allowed),
        body = stringResource(R.string.apple_setup_reach_body),
        action = stringResource(R.string.guide_allow) to { ask(AppleCarPermissions.ask) },
    )
    AndroidAutoStep(c, androidAutoOff, next, openAndroidAuto)
    Step(
        c, done = address, current = next == Needed.ADDRESS,
        title = stringResource(R.string.apple_address_title), doneLine = stringResource(R.string.apple_address_saved),
        body = stringResource(R.string.apple_address_copy),
    ) {
        if (!address) {
            AddressFromShizuku()
            FilledTonalButton(onClick = help.openAboutPhone, modifier = Modifier.heightIn(min = 44.dp)) { Text(stringResource(R.string.bt_address_open)) }
            TextButton(onClick = help.type) { Text(stringResource(R.string.bt_address_type)) }
        }
    }
    val ready = reach && androidAutoOff && address
    val locked = !ready && car == null
    Step(
        c, done = car != null, current = next == Needed.PAIR,
        title = stringResource(R.string.apple_setup_pair),
        doneLine = car?.let { stringResource(R.string.apple_setup_pair_done, WirelessLink.name(it)) },
        body = stringResource(if (locked) R.string.apple_setup_pair_locked else R.string.apple_setup_pair_body),
    ) {
        if (!locked && car == null) {
            FilledTonalButton(
                onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } },
                modifier = Modifier.heightIn(min = 44.dp),
            ) { Text(stringResource(R.string.apple_setup_pair_open)) }
            TextButton(onClick = { picking = true }) { Text(stringResource(R.string.apple_setup_pair_already)) }
            PairingLine(tick)
        }
    }
    if (car != null) {
        Step(
            c, done = remember(tick, car) { WirelessAuto.allowed(context, car.address) }, current = next != Needed.REACH && next != Needed.ADDRESS,
            title = stringResource(R.string.apple_setup_auto), doneLine = stringResource(R.string.setup_allowed),
            body = stringResource(R.string.apple_setup_auto_body),
            action = stringResource(R.string.guide_allow) to { WirelessAuto.askAgain(context, car) },
        )
    }
    if (picking) CarPickDialog { picking = false }
}

/** How far the car has got, under the pairing buttons. */
@Composable
private fun PairingLine(tick: Int) {
    val context = LocalContext.current
    val status by SessionStatus.state.collectAsState()
    val bluetooth = remember(tick) { context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true }
    val ours = status.route == SessionStatus.Route.CARPLAY_WIFI
    val (line, color) = when {
        !bluetooth -> R.string.apple_setup_bt_off to MaterialTheme.colorScheme.error
        ours && status.stuckOn == SessionStatus.Link.CARPLAY_SILENT -> R.string.status_stuck_carplay to MaterialTheme.colorScheme.error
        ours && status.phase == SessionStatus.Phase.CONNECTING -> R.string.apple_setup_connecting to MaterialTheme.colorScheme.primary
        ours && status.phase == SessionStatus.Phase.FAILED -> R.string.apple_setup_failed to MaterialTheme.colorScheme.error
        else -> R.string.apple_setup_waiting to MaterialTheme.colorScheme.outline
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(stringResource(line), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

/** What the drive needs from the phone, then the extras, which all work later too. */
@Composable
private fun PermissionsPage(
    c: IntroColors, tick: Int, calls: Boolean, location: Boolean, next: Needed?,
    onRequestCallScreening: () -> Unit, ask: (Array<String>) -> Unit,
) {
    val context = LocalContext.current
    val mic = remember(tick) { allowed(context, *MIC) }
    val nearby = remember(tick) { allowed(context, *NEARBY) }
    val messages = remember(tick) { hasNotificationAccess(context) }
    val calendar = remember(tick) { allowed(context, Manifest.permission.READ_CALENDAR) }
    val notifications = remember(tick) { allowed(context, Manifest.permission.POST_NOTIFICATIONS) }
    val screening = remember(tick) { hasCallScreeningRole(context) }
    val allowedLine = stringResource(R.string.setup_allowed)
    val done = stringResource(R.string.setup_done)
    val allow = stringResource(R.string.guide_allow)

    GroupLabel(c, stringResource(R.string.setup_for_drive), first = true)
    Step(
        c, done = calls, current = next == Needed.CALLS,
        title = stringResource(R.string.guide_calls_title).removeSuffix("."), doneLine = allowedLine,
        body = stringResource(R.string.guide_calls_body), action = allow to { ask(CALLS) },
    )
    // Approximate only: say what's missing, or the step looks stuck after the driver said yes.
    val coarse = remember(tick) { allowed(context, Manifest.permission.ACCESS_COARSE_LOCATION) }
    val approximate = !location && coarse
    Step(
        c, done = location, current = next == Needed.LOCATION,
        title = stringResource(R.string.guide_location_title).removeSuffix("."), doneLine = allowedLine,
        body = stringResource(if (approximate) R.string.setup_location_precise else R.string.guide_location_body),
        action = stringResource(if (approximate) R.string.setup_location_precise_action else R.string.guide_allow) to { ask(LOCATION) },
    )
    Step(
        c, done = nearby, current = false,
        title = stringResource(R.string.perm_nearby), doneLine = allowedLine,
        body = stringResource(R.string.setup_nearby_body), action = allow to { ask(NEARBY) },
    )
    Step(
        c, done = mic, current = false,
        title = stringResource(R.string.guide_mic_title).removeSuffix("."), doneLine = allowedLine,
        body = stringResource(R.string.guide_mic_body), action = allow to { ask(MIC) },
    )

    GroupLabel(c, stringResource(R.string.setup_extras))
    Text(stringResource(R.string.setup_more_note), color = c.onVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp))
    Step(
        c, messages, false, stringResource(R.string.guide_messages_title).removeSuffix("."), done,
        stringResource(R.string.guide_messages_body),
        stringResource(R.string.guide_open_notification_access) to { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
    )
    Step(
        c, calendar, false, stringResource(R.string.guide_calendar_title).removeSuffix("."), done,
        stringResource(R.string.guide_calendar_body),
        allow to { ask(arrayOf(Manifest.permission.READ_CALENDAR)) },
    )
    Step(
        c, notifications, false, stringResource(R.string.guide_notifications_title).removeSuffix("."), done,
        stringResource(R.string.guide_notifications_body),
        allow to { ask(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) },
    )
    Step(
        c, screening, false, stringResource(R.string.guide_answer_title).removeSuffix("."), done,
        stringResource(R.string.guide_answer_body),
        stringResource(R.string.guide_set_up) to onRequestCallScreening,
    )
}

/** The voice download, then where the car's sound goes and what music through Gearslip needs. */
@Composable
private fun AudioPage(c: IntroColors, tick: Int, usbAudio: Boolean) {
    val context = LocalContext.current
    // The same states the status line under the button reads, so the tick and the line agree.
    val voice = SpeechModels.RECOMMENDED.map { SpeechModels.state(it).collectAsState().value }.all { it == SpeechModels.State.Ready }
    val projectMedia = remember(tick) { hasProjectMediaOp(context) }
    val readable = remember(tick) { allowed(context, Manifest.permission.WRITE_SECURE_SETTINGS) }
    val shizukuRoute = CarSettings.shizukuAudio.collectAsState().value
    val done = stringResource(R.string.setup_done)

    GroupLabel(c, stringResource(R.string.setup_group_voice), first = true)
    Step(
        c, voice, false, stringResource(R.string.guide_voice_title).removeSuffix("."), done,
        stringResource(R.string.guide_voice_body, SpeechModels.RECOMMENDED.sumOf { it.downloadMb }),
        stringResource(R.string.guide_download_voice) to { SpeechModels.downloadRecommended(context) },
    ) { VoiceDownloadStatus() }
    GroupLabel(c, stringResource(R.string.setup_group_sound))
    Step(
        c, done = CarSettings.pipeAudioChosen, current = false,
        title = stringResource(R.string.guide_audio_title).removeSuffix("."),
        doneLine = null,
        body = stringResource(R.string.guide_audio_body),
        wide = { AudioChoice(showGrants = false) },
    )
    // Through Gearslip without Shizuku: two grants over adb. With Shizuku, its button under the
    // choice above does both, so they'd only repeat it.
    if (usbAudio && !shizukuRoute) {
        Step(
            c, projectMedia, false, stringResource(R.string.guide_audio_prompt_title).removeSuffix("."), done,
            stringResource(R.string.guide_audio_prompt_body),
        ) {
            CopyableCommand("adb shell appops set ${BuildConfig.APPLICATION_ID} PROJECT_MEDIA allow")
            ShizukuGrantButton()
        }
        Step(
            c, readable, false, stringResource(R.string.guide_readable_title).removeSuffix("."), done,
            stringResource(R.string.guide_readable_body),
        ) {
            CopyableCommand("adb shell pm grant ${BuildConfig.APPLICATION_ID} android.permission.WRITE_SECURE_SETTINGS")
            ShizukuGrantButton()
        }
    }
}

/** What Gearslip sends out and fetches: the usage notes, and how it looks for updates. */
@Composable
private fun SettingsPage(c: IntroColors, tick: Int, onChange: () -> Unit) {
    val context = LocalContext.current
    val usage = remember(tick) { UsageStats.asked(context) }
    val updates = remember(tick) { UpdateChecker.modeChosen(context) }
    Step(
        c, usage, false, stringResource(R.string.guide_usage_title).removeSuffix("."), stringResource(R.string.setup_answered),
        usageStatsIntro(context),
        // Turning the switch on is a yes; this is the no, so declining ticks the step too.
        action = stringResource(R.string.setup_usage_no) to {
            UsageStats.set(context, false)
            onChange()
        },
        wide = { UsageStatsChoices(color = MaterialTheme.colorScheme.surfaceContainerHighest) },
    )
    if (!BuildConfig.FDROID) {
        Step(
            c, updates, false, stringResource(R.string.settings_updates), doneLine = null,
            stringResource(R.string.setup_updates_body),
            wide = { UpdateModeChoices(offSub = R.string.setup_update_off_sub, cards = true, onChange = onChange) },
        )
    }
}

/** A group's heading, in the same style as the "Car" heading on the home screen. */
@Composable
private fun GroupLabel(c: IntroColors, text: String, first: Boolean = false) {
    Text(
        text, color = MaterialTheme.colorScheme.onBackground,
        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 4.dp, top = if (first) 0.dp else 16.dp, bottom = 4.dp),
    )
}

/** The small print, in one quiet card: Gearslip is unofficial, and comes with no warranty. */
@Composable
private fun Notice(c: IntroColors) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge)
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), MaterialTheme.shapes.extraLarge)
            .padding(18.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(Icons.Outlined.Info, contentDescription = null, tint = c.onVariant, modifier = Modifier.size(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.guide_safety_body), color = c.onVariant, style = MaterialTheme.typography.bodyMedium)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(stringResource(R.string.setup_disclaimer), color = c.onVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * One step: a round tick, its title, and either a short "done" line or what it's for with its
 * button. The step to do now is outlined. A done step can still be opened, to read what it's for
 * and, with a [doneAction], to change it. [wide] goes under the rest at the card's full width, for
 * choices that would sit lopsided indented.
 */
@Composable
private fun Step(
    c: IntroColors,
    done: Boolean,
    current: Boolean,
    title: String,
    doneLine: String?,
    body: CharSequence,
    action: Pair<String, () -> Unit>? = null,
    doneAction: Pair<String, () -> Unit>? = null,
    wide: (@Composable () -> Unit)? = null,
    content: (@Composable () -> Unit)? = null,
) {
    var opened by rememberSaveable(title) { mutableStateOf(false) }
    val expanded = !done || opened || doneLine == null
    val shape = MaterialTheme.shapes.extraLarge
    // The tick says it to the eye; TalkBack hears it as the card's state, and what a tap on a done
    // card does.
    val state = stringResource(if (done) R.string.setup_state_done else R.string.setup_state_to_do)
    val tapLabel = stringResource(if (opened) R.string.setup_hide_details else R.string.setup_show_details)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(if (current) Modifier.border(BorderStroke(2.dp, c.primary), shape) else Modifier)
            .semantics(mergeDescendants = true) { stateDescription = state }
            .then(if (done && doneLine != null) Modifier.clickable(onClickLabel = tapLabel) { opened = !opened } else Modifier)
            .animateContentSize()
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                Modifier.size(30.dp).clip(CircleShape)
                    .then(if (done) Modifier.background(c.primary) else Modifier.border(BorderStroke(2.dp, c.outline), CircleShape)),
                contentAlignment = Alignment.Center,
            ) { if (done) Icon(Icons.Filled.Check, null, tint = c.onPrimary, modifier = Modifier.size(20.dp)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, color = c.onSurface, style = MaterialTheme.typography.bodyLarge)
                if (done && doneLine != null && !opened) {
                    Text(doneLine, color = c.onVariant, style = MaterialTheme.typography.bodyMedium)
                    return@Column
                }
                if (!expanded) return@Column
                Text(
                    body as? androidx.compose.ui.text.AnnotatedString ?: androidx.compose.ui.text.AnnotatedString(body.toString()),
                    color = c.onVariant, style = MaterialTheme.typography.bodyMedium,
                )
                content?.invoke()
                // Once done, the step's own button would ask again for what's already there.
                val button = if (done) doneAction else action
                if (button != null) {
                    FilledTonalButton(onClick = button.second, modifier = Modifier.padding(top = 4.dp).heightIn(min = 44.dp)) {
                        Text(button.first)
                    }
                }
            }
        }
        if (expanded) wide?.invoke()
    }
}


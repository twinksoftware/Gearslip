package app.seb3thehacker.gearslip.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.width
import androidx.compose.ui.res.stringResource
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.speech.SpeechModels

import androidx.compose.material3.LinearProgressIndicator

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import android.content.Context
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.graphics.Color
import app.seb3thehacker.gearslip.car.CarSettings
import app.seb3thehacker.gearslip.car.BluetoothAudioCheck
import android.provider.Settings
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.seb3thehacker.gearslip.stats.UsageStats
import kotlinx.coroutines.delay
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.SegmentedButton
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import android.content.res.Configuration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.seb3thehacker.gearslip.BuildConfig
import app.seb3thehacker.gearslip.CertProvider
import app.seb3thehacker.gearslip.SessionStatus
import app.seb3thehacker.gearslip.notify.TestMessage
import app.seb3thehacker.gearslip.stats.WorkedPrompt

@Composable
fun HomeScreen(
    onOpenHelp: () -> Unit,
    onOpenUsageNotes: () -> Unit,
    onOpenCarPreview: () -> Unit,
    onOpenLogs: () -> Unit,
    onDisconnect: () -> Unit,
    onOpenCarGroup: (CarGroup) -> Unit,
    onOpenRecommendedApps: () -> Unit,
    onOpenMakeApp: () -> Unit,
    onReplaySetup: () -> Unit = {},
) {
    val status by SessionStatus.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val workedCar by remember { WorkedPrompt.pending(context) }.collectAsStateWithLifecycle()
    val live = status.phase == SessionStatus.Phase.CONNECTING ||
        status.phase == SessionStatus.Phase.PROJECTING

    val celebrate by WorkedPrompt.celebrate.collectAsStateWithLifecycle()
    Box {
        Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
            HomeHeader()
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 24.dp),
            ) {
                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Spacer(Modifier.height(16.dp))
                    StatusCard(status, onOpenCarGroup, onOpenHelp)
                    if (live) BluetoothMissingCard()
                    CableNeedsCertCard(status, onOpenCarGroup)
                    if (live) BackgroundLocationCard()
                    MapAppLocationCard()
                    BluetoothAddressCard()
                    VoiceDownloadCard()
                    // The first drive that worked asks once to share it, right under the result.
                    val car = workedCar
                    if (car != null && !live) {
                        Spacer(Modifier.height(16.dp))
                        WorkedCard(car, onSeeWhatsSent = onOpenUsageNotes)
                    }
                    WhatsNewCard()
                    if (!live) RecommendedAppsCard(onOpenRecommendedApps)
                    Spacer(Modifier.height(16.dp))
                    UpdateCard()
                    // The preview draws the car screen on the phone, so it waits until no car is using it.
                    if (!live) {
                        Spacer(Modifier.height(24.dp))
                        SettingsCard {
                            SettingsRow(
                                stringResource(R.string.home_preview_title),
                                Modifier.clickable(onClick = onOpenCarPreview),
                                subtitle = stringResource(R.string.home_preview_sub),
                                icon = Icons.Filled.PlayArrow,
                                trailing = { Arrow() },
                            )
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                    HomeCarSettings(onOpenCarGroup)
                    Spacer(Modifier.height(24.dp))
                    HomeAppSettings(onOpenCarGroup)
                    Spacer(Modifier.height(24.dp))
                    SettingsSection(
                        stringResource(R.string.settings_support),
                        footer = stringResource(R.string.settings_support_footer),
                    ) { DonateRows() }
                    Spacer(Modifier.height(24.dp))
                    // Everything that was behind the gear: logs and setup.
                    SettingsCard {
                        SettingsRow(
                            stringResource(R.string.home_logs),
                            Modifier.clickable(onClick = onOpenLogs),
                            subtitle = stringResource(R.string.home_logs_sub),
                            icon = Icons.AutoMirrored.Filled.List,
                            trailing = { Arrow() },
                        )
                        SettingsDivider()
                        SettingsRow(
                            stringResource(R.string.settings_replay),
                            Modifier.clickable(onClick = onReplaySetup),
                            subtitle = stringResource(R.string.settings_replay_sub),
                            icon = Icons.Filled.Refresh,
                            trailing = { Arrow() },
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                    SettingsCard {
                        SettingsRow(
                            stringResource(R.string.make_app_title),
                            Modifier.clickable(onClick = onOpenMakeApp),
                            subtitle = stringResource(R.string.make_app_sub),
                            icon = Icons.Filled.Build,
                            trailing = { Arrow() },
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                }

                if (live) {
                    Button(onClick = onDisconnect, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).heightIn(min = 56.dp)) {
                        Text(stringResource(R.string.home_disconnect))
                    }
                }
            }
            }
        }
        // Sharing just went on from the "it worked" ask: a little thanks.
        if (celebrate) ConfettiFall(onDone = WorkedPrompt::celebrated)
        // The usage notes ask comes first; the donation ask waits until that's answered.
        if (workedCar == null) DonateDialog(live)
    }
}

/** Debug builds wear a yellow header, behind the status bar too, so they're never mistaken for a release install. */
internal val DebugYellow = Color(0xFFF5C518)
internal val OnDebugYellow = Color(0xFF2A2200)

/**
 * The release notes card on Home. It shows for each new version until the driver hides it; after
 * that the same link sits in the App section instead.
 */
internal object WhatsNew {
    private const val PREFS = "whats_new"
    private const val KEY_HIDDEN = "hidden_code"

    private val hiddenFlow = MutableStateFlow<Boolean?>(null)

    fun hidden(context: Context): StateFlow<Boolean?> {
        if (hiddenFlow.value == null) {
            hiddenFlow.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_HIDDEN, 0) == BuildConfig.VERSION_CODE
        }
        return hiddenFlow
    }

    fun hide(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_HIDDEN, BuildConfig.VERSION_CODE).apply()
        hiddenFlow.value = true
    }
}

@Composable
private fun WhatsNewCard() {
    val context = LocalContext.current
    val hidden by remember(context) { WhatsNew.hidden(context) }.collectAsStateWithLifecycle()
    if (hidden != false) return
    Spacer(Modifier.height(16.dp))
    SettingsCard {
        SettingsRow(
            stringResource(R.string.home_intro_title_version, BuildConfig.VERSION_NAME.substringBefore('+')),
            Modifier.clickable { GearslipLinks.open(context, GearslipLinks.RELEASE_NOTES) },
            subtitle = stringResource(R.string.settings_whats_new_sub, BuildConfig.VERSION_NAME.substringBefore('+')),
            icon = Icons.Filled.Star,
            trailing = { androidx.compose.material3.TextButton(onClick = { WhatsNew.hide(context) }) { Text(stringResource(R.string.home_intro_hide)) } },
        )
    }
}

/** The app's name and version, fixed above Home's scrolling cards. Settings are rows on Home itself. */
@Composable
private fun HomeHeader() {
    val debug = BuildConfig.DEV_BUILD
    val content = if (debug) OnDebugYellow else MaterialTheme.colorScheme.onBackground
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val version = "v${LocalContext.current.appVersionName()}"
    val name: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            "Gearslip",
            style = if (landscape) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold,
            modifier = modifier,
        )
    }
    val versionLine: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            if (debug) stringResource(R.string.home_debug_build, version) else version,
            style = MaterialTheme.typography.labelLarge,
            color = if (debug) content else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
    }
    Surface(color = if (debug) DebugYellow else Color.Transparent, contentColor = content) {
        if (landscape) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
                name(Modifier.alignByBaseline())
                Spacer(Modifier.width(12.dp))
                versionLine(Modifier.alignByBaseline())
            }
        } else {
            Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 16.dp, bottom = 12.dp)) {
                name(Modifier.padding(vertical = 4.dp))
                versionLine(Modifier)
            }
        }
    }
}

/** Bluetooth audio is chosen, but the phone isn't connected to the car. See [BluetoothAudioCheck]. */
/**
 * CarPlay was chosen and no certificate is set up, but a car came over the cable. A cable is
 * always Android Auto, which needs a certificate: say so and open the certificate settings.
 */
@Composable
private fun CableNeedsCertCard(status: SessionStatus.Snapshot, onOpenCarGroup: (CarGroup) -> Unit) {
    val context = LocalContext.current
    CarSettings.carSystem.collectAsStateWithLifecycle().value
    // Gearslip doesn't answer the cable in this case, so look for the car on it every few seconds.
    var plugged by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            plugged = app.seb3thehacker.gearslip.AppSettings.usbWaitsForCert(context) &&
                app.seb3thehacker.gearslip.CableLink.attached(context) != null
            kotlinx.coroutines.delay(2_000)
        }
    }
    if (!plugged) return
    val dark = gearslipDark()
    val container = warningContainer(dark)
    val content = onWarningContainer(dark)
    Spacer(Modifier.height(16.dp))
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.home_cable_cert_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.home_cable_cert_body), style = MaterialTheme.typography.bodyMedium)
            Button(
                colors = ButtonDefaults.buttonColors(containerColor = content, contentColor = container),
                onClick = { onOpenCarGroup(CarGroup.CONNECTION) },
                modifier = Modifier.padding(top = 4.dp),
            ) { Text(stringResource(R.string.status_cert_button)) }
        }
    }
}

@Composable
private fun BluetoothMissingCard() {
    val missing by BluetoothAudioCheck.missing.collectAsStateWithLifecycle()
    val usb by CarSettings.pipeAudio.collectAsStateWithLifecycle()
    val warn by CarSettings.bluetoothWarning.collectAsStateWithLifecycle()
    if (!missing || usb || !warn) return
    val context = LocalContext.current
    // Yellow, not the theme's error red: music is missing, but nothing is broken. Material has no
    // warning colour, so these are fixed amber tones for light and dark.
    val dark = gearslipDark()
    val container = warningContainer(dark)
    val content = onWarningContainer(dark)
    Spacer(Modifier.height(16.dp))
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.home_bt_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.home_bt_body),
                style = MaterialTheme.typography.bodyMedium,
            )
            Button(
                colors = ButtonDefaults.buttonColors(containerColor = content, contentColor = container),
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                },
                modifier = Modifier.padding(top = 4.dp),
            ) { Text(stringResource(R.string.bluetooth_settings)) }
            if (BluetoothAudioCheck.canPlayThroughGearslip) {
                OutlinedButton(
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = content),
                    border = androidx.compose.foundation.BorderStroke(1.dp, content),
                    onClick = BluetoothAudioCheck::playThroughGearslip,
                ) { Text(stringResource(R.string.bt_play_through_gearslip)) }
            }
        }
    }
}

/**
 * Asks for "Allow all the time" location, shown only while a car is connected (issue #99).
 * Without it, a car that connects with the phone locked leaves the car's map without GPS
 * until Gearslip is opened. Once granted, the location service starts at once.
 */
@Composable
private fun BackgroundLocationCard() {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(app.seb3thehacker.gearslip.host.LocationKeepAlive.allowedInBackground(context)) }
    var dismissed by remember { mutableStateOf(false) }
    if (allowed || dismissed) return
    fun recheck() {
        allowed = app.seb3thehacker.gearslip.host.LocationKeepAlive.allowedInBackground(context)
        if (allowed) app.seb3thehacker.gearslip.host.LocationKeepAlive.retry(context)
    }
    // On Android 11 and later this opens the app's location settings, where "Allow all the time" is.
    val askBackground = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { recheck() }
    // Android only offers all the time once the ordinary location permission is granted.
    val askForeground = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (result[android.Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            askBackground.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }
    val dark = gearslipDark()
    val container = warningContainer(dark)
    val content = onWarningContainer(dark)
    Spacer(Modifier.height(16.dp))
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.home_location_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.home_location_body), style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = content, contentColor = container),
                    onClick = {
                        val fine = context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                            android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (fine) askBackground.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                        else askForeground.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
                    },
                ) { Text(stringResource(R.string.home_location_allow)) }
                androidx.compose.material3.TextButton(
                    colors = ButtonDefaults.textButtonColors(contentColor = content),
                    onClick = { dismissed = true },
                ) { Text(stringResource(R.string.home_location_not_now)) }
            }
        }
    }
}

/**
 * The car's map app needs location all the time too, not only Gearslip: with it allowed only
 * while in use, the map freezes soon after the phone locks (issue #131). Gearslip can't grant it,
 * so the card opens the app's App info. It shows with or without a car, since the fix is best made
 * parked, and checks again whenever Home comes back, so it goes away once fixed.
 */
@Composable
private fun MapAppLocationCard() {
    val context = LocalContext.current
    var found by remember { mutableStateOf<app.seb3thehacker.gearslip.host.MapAppLocation.Found?>(null) }
    var checks by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { checks++ }
    LaunchedEffect(checks) {
        found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            app.seb3thehacker.gearslip.host.MapAppLocation.check(context)
        }
    }
    val map = found ?: return
    val approximate = map.problem == app.seb3thehacker.gearslip.host.MapAppLocation.Problem.APPROXIMATE
    val dark = gearslipDark()
    val container = warningContainer(dark)
    val content = onWarningContainer(dark)
    Spacer(Modifier.height(16.dp))
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(if (approximate) R.string.home_map_precise_title else R.string.home_map_location_title, map.label),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                stringResource(if (approximate) R.string.home_map_precise_body else R.string.home_map_location_body, map.label),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = content, contentColor = container),
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", map.packageName, null))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    },
                ) { Text(stringResource(R.string.home_map_location_open)) }
                androidx.compose.material3.TextButton(
                    colors = ButtonDefaults.textButtonColors(contentColor = content),
                    onClick = {
                        app.seb3thehacker.gearslip.host.MapAppLocation.notNow(context, map.packageName)
                        found = null
                    },
                ) { Text(stringResource(R.string.home_location_not_now)) }
            }
        }
    }
}

/** While the voice models download, how far along they are; nothing otherwise. */
@Composable
private fun VoiceDownloadCard() {
    val progress by SpeechModels.progress.collectAsStateWithLifecycle()
    val percent = progress ?: return
    Spacer(Modifier.height(16.dp))
    SettingsCard {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.home_voice_downloading, percent), style = MaterialTheme.typography.bodyLarge)
            LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Arrow() = Icon(
    Icons.AutoMirrored.Filled.KeyboardArrowRight,
    contentDescription = null,
    tint = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun StatusCard(status: SessionStatus.Snapshot, onOpenCarGroup: (CarGroup) -> Unit, onOpenHelp: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when (status.phase) {
        SessionStatus.Phase.PROJECTING -> scheme.primaryContainer to scheme.onPrimaryContainer
        SessionStatus.Phase.CONNECTING -> scheme.secondaryContainer to scheme.onSecondaryContainer
        SessionStatus.Phase.FAILED -> scheme.errorContainer to scheme.onErrorContainer
        SessionStatus.Phase.IDLE, SessionStatus.Phase.DISCONNECTED ->
            scheme.surfaceContainerHigh to scheme.onSurface
    }

    val live = status.phase == SessionStatus.Phase.CONNECTING || status.phase == SessionStatus.Phase.PROJECTING
    val context = LocalContext.current
    val grapheneOs = remember { UsageStats.isGrapheneOs(context) }
    val noCar = chargingWithNoCar(status.phase == SessionStatus.Phase.IDLE)
    // Switched off under Connection, no car connects, so the card says so instead of promising
    // that Gearslip opens by itself.
    val enabled by remember { app.seb3thehacker.gearslip.AppSettings.gearslipEnabledFlow(context) }.collectAsStateWithLifecycle()
    val off = enabled == false &&
        (status.phase == SessionStatus.Phase.IDLE || status.phase == SessionStatus.Phase.DISCONNECTED)
    val quiet = status.phase == SessionStatus.Phase.IDLE || status.phase == SessionStatus.Phase.DISCONNECTED
    val carSystem by CarSettings.carSystem.collectAsStateWithLifecycle()
    val carPlay = carSystem == app.seb3thehacker.gearslip.car.CarSystem.CARPLAY
    val ready = rememberConnectReady()
    val needCert = !ready.cert && !carPlay
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.extraLarge) {
      Column(Modifier.fillMaxWidth().padding(24.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (status.phase == SessionStatus.Phase.CONNECTING) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp, color = content)
            } else {
                Surface(
                    modifier = Modifier.size(14.dp),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = if (status.phase == SessionStatus.Phase.IDLE ||
                        status.phase == SessionStatus.Phase.DISCONNECTED
                    ) { if (ready.onCable && !off) scheme.primary else content.copy(alpha = 0.4f) } else content,
                ) {}
            }
            Column {
                // The steady states read from strings.xml; a stage or a failure comes with its own text.
                val headline = if (off) stringResource(R.string.status_off)
                else if (quiet && needCert) stringResource(R.string.status_almost_ready)
                else if (quiet && ready.onCable) stringResource(R.string.status_on_cable)
                else when (status.phase) {
                    SessionStatus.Phase.IDLE -> stringResource(R.string.status_idle)
                    SessionStatus.Phase.CONNECTING -> stringResource(R.string.status_connecting)
                    SessionStatus.Phase.PROJECTING -> stringResource(R.string.status_projecting)
                    SessionStatus.Phase.DISCONNECTED -> stringResource(R.string.status_disconnected)
                    SessionStatus.Phase.FAILED -> status.headline
                }
                val detail = if (off) stringResource(R.string.status_off_detail)
                else if (quiet && needCert) stringResource(R.string.status_almost_ready_detail)
                else if (quiet && ready.onCable) stringResource(R.string.status_on_cable_detail)
                else when (status.phase) {
                    // A cable starts by itself, so it only gets a mention where it would work.
                    SessionStatus.Phase.IDLE -> stringResource(
                        if (ready.cert && ready.cableOn) R.string.status_idle_cable else R.string.status_idle_wireless,
                    )
                    SessionStatus.Phase.PROJECTING -> stringResource(R.string.status_projecting_detail)
                    SessionStatus.Phase.DISCONNECTED -> stringResource(R.string.status_disconnected_detail)
                    SessionStatus.Phase.CONNECTING -> when (status.stuckOn) {
                        SessionStatus.Link.CABLE -> stringResource(R.string.status_stuck_cable)
                        SessionStatus.Link.WIRELESS -> stringResource(R.string.status_stuck_wireless)
                        SessionStatus.Link.CARPLAY_SILENT -> stringResource(R.string.status_stuck_carplay)
                        null -> status.detail
                    }
                    else -> status.detail
                }
                Text(headline, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                // How the phone reaches the car, while there is a car.
                val route = status.route.takeIf { live || status.phase == SessionStatus.Phase.FAILED }
                if (route != null) {
                    Text(
                        stringResource(
                            when (route) {
                                SessionStatus.Route.ANDROID_AUTO_USB -> R.string.status_route_android_auto_usb
                                SessionStatus.Route.ANDROID_AUTO_WIFI -> R.string.status_route_android_auto_wifi
                                SessionStatus.Route.CARPLAY_WIFI -> R.string.status_route_carplay_wifi
                            },
                        ),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(detail, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (status.stuckOn == SessionStatus.Link.CARPLAY_SILENT && !off) {
            Spacer(Modifier.height(12.dp))
            androidx.compose.material3.FilledTonalButton(
                onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text(stringResource(R.string.apple_setup_pair_open), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        }
        // A car that wouldn't connect may have turned the certificate down; it's set up under Connection.
        // CarPlay uses none.
        val trouble = status.phase == SessionStatus.Phase.FAILED || status.stuckOn != null
        if (trouble && status.route != SessionStatus.Route.CARPLAY_WIFI &&
            (!carPlay || status.route == SessionStatus.Route.ANDROID_AUTO_USB)
        ) {
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.status_cert_hint), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.FilledTonalButton(
                onClick = { onOpenCarGroup(CarGroup.CONNECTION) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text(stringResource(R.string.status_cert_button), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        }
        // Off, the connect buttons would do nothing; turning Gearslip back on is the one thing to do.
        if (off) {
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = { app.seb3thehacker.gearslip.AppSettings.setGearslipEnabled(context, true) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text(stringResource(R.string.status_turn_on), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        }
        if (!live && !off) {
            Spacer(Modifier.height(20.dp))
            ConnectControls(ready, carPlay)
        }
        // The longer advice waits behind a button, below the others, so a new driver sees one line and a button.
        if (quiet && !off && !needCert) {
            var tips by rememberSaveable { mutableStateOf(false) }
            Spacer(Modifier.height(8.dp))
            CardButton(onClick = { tips = !tips }) { CardButtonText(R.string.status_not_working) }
            if (tips) {
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(
                        when {
                            carPlay -> R.string.status_tips_carplay
                            !noCar -> R.string.status_tips
                            grapheneOs -> R.string.status_no_car_graphene
                            else -> R.string.status_no_car
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                // GrapheneOS keeps its USB-C port setting under Security & privacy.
                if (noCar && grapheneOs && !carPlay) {
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.material3.FilledTonalButton(
                        onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    ) { Text(stringResource(R.string.status_open_settings), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
                }
                Spacer(Modifier.height(8.dp))
                CardButton(onClick = onOpenHelp) { CardButtonText(R.string.connection_help) }
            }
        } else if (trouble || (needCert && !off)) {
            // Failed, stuck, or no certificate yet: help is one tap away.
            Spacer(Modifier.height(8.dp))
            CardButton(onClick = onOpenHelp) { CardButtonText(R.string.connection_help) }
        }
      }
    }
}

/**
 * True once the phone has charged over a cable for [NO_CAR_MS] while Gearslip sat idle. With
 * USB data blocked, by a charge-only cable or GrapheneOS's port setting, Android never tells
 * Gearslip a car is there, so charging with no car is the only sign there is. A wall charger
 * looks the same, which is why the hint only asks the driver to check.
 */
@Composable
private fun chargingWithNoCar(idle: Boolean): Boolean {
    val context = LocalContext.current
    var plugged by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val how = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                plugged = how == BatteryManager.BATTERY_PLUGGED_USB || how == BatteryManager.BATTERY_PLUGGED_AC
            }
        }
        // The battery broadcast is sticky, so registering hands back the current state at once.
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { receiver.onReceive(context, it) }
        onDispose { context.unregisterReceiver(receiver) }
    }
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(idle && plugged) {
        waited = false
        if (idle && plugged) { delay(NO_CAR_MS); waited = true }
    }
    return idle && plugged && waited
}

private const val NO_CAR_MS = 10_000L

/** The version shown on screen, straight from the manifest - one place to bump per release. */
private fun Context.appVersionName(): String =
    runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"

/** What the connect card needs to know: a certificate is set up, the cable is switched on, and a car is on it. */
private data class ConnectReady(val cert: Boolean, val cableOn: Boolean, val plugged: Boolean) {
    /** A car on the cable that Gearslip can answer. A cable always speaks Android Auto, so it needs the certificate. */
    val onCable: Boolean get() = cert && cableOn && plugged
}

private fun connectReady(context: Context): ConnectReady {
    val cableOn = app.seb3thehacker.gearslip.AppSettings.cableEnabled(context)
    return ConnectReady(
        cert = app.seb3thehacker.gearslip.CertProvider.hasAnyCert(context),
        cableOn = cableOn,
        plugged = cableOn && app.seb3thehacker.gearslip.CableLink.attached(context) != null,
    )
}

/** Looks again every two seconds, since nothing announces a car on the cable that Gearslip isn't answering. */
@Composable
private fun rememberConnectReady(): ConnectReady {
    val context = LocalContext.current
    var ready by remember { mutableStateOf(connectReady(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000)
            ready = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { connectReady(context) }
        }
    }
    return ready
}

/**
 * One main button that names what it does: set up the certificate, connect the car on the cable,
 * or connect wirelessly. The cable starts by itself and only speaks Android Auto, so the one
 * choice here is what wireless uses. The link buttons keep their dialogs, and this asks for them
 * by counting up a request.
 */
@Composable
private fun ConnectControls(ready: ConnectReady, carPlay: Boolean) {
    // Reset on a switch, or the other link's button would act on an old tap as it appears.
    var cable by remember(carPlay) { mutableStateOf(0) }
    var wireless by remember(carPlay) { mutableStateOf(0) }
    val openCertSetup = LocalOpenCertSetup.current
    val needCert = !ready.cert && !carPlay
    Button(
        onClick = {
            when {
                needCert -> openCertSetup()
                ready.onCable -> cable++
                else -> wireless++
            }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
    ) {
        Text(
            stringResource(
                when {
                    needCert -> R.string.connect_set_up_cert
                    ready.onCable -> R.string.cable_connect
                    else -> R.string.wireless_connect
                },
            ),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
        )
        if (carPlay && !ready.onCable) {
            Spacer(Modifier.width(10.dp))
            AlphaBadge()
        }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (ready.onCable) {
            Spacer(Modifier.height(8.dp))
            CardButton(onClick = { wireless++ }) { CardButtonText(R.string.connect_wireless_instead) }
        } else {
            Spacer(Modifier.height(8.dp))
            WirelessUsesMenu(carPlay)
            // With a car plugged in, CableNeedsCertCard says this louder.
            if (carPlay && !ready.cert && ready.cableOn && !ready.plugged) {
                Text(
                    stringResource(R.string.connect_cable_is_aa),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                androidx.compose.material3.TextButton(onClick = openCertSetup) { Text(stringResource(R.string.connect_set_up_cert)) }
            }
        }
    }
    // The link buttons stay in the tree for their dialogs and permission prompts.
    if (carPlay) AppleCarButton(main = true, request = wireless, showButton = false)
    else WirelessButton(request = wireless, showButton = false)
    CableButton(request = cable, showButton = false)
}

/** The connect card's second-rank button: full width and easy to hit, but quieter than Connect. */
@Composable
private fun CardButton(onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    androidx.compose.material3.FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        content = content,
    )
}

@Composable
private fun CardButtonText(text: Int) =
    Text(stringResource(text), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

/** What a wireless connection speaks: Android Auto or the CarPlay protocol. The same choice as under Connection. */
@Composable
private fun WirelessUsesMenu(carPlay: Boolean) {
    var menu by remember { mutableStateOf(false) }
    Box {
        CardButton(onClick = { menu = true }) {
            Text(
                stringResource(R.string.connect_wireless_uses, stringResource(if (carPlay) R.string.apple_connect else R.string.setup_system_aa)),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        androidx.compose.material3.DropdownMenu(menu, onDismissRequest = { menu = false }) {
            WirelessUsesItem(R.string.setup_system_aa, R.string.connect_uses_aa_note, selected = !carPlay) {
                CarSettings.setCarSystem(app.seb3thehacker.gearslip.car.CarSystem.ANDROID_AUTO); menu = false
            }
            WirelessUsesItem(R.string.apple_connect, R.string.connect_uses_carplay_note, selected = carPlay, alpha = true) {
                CarSettings.setCarSystem(app.seb3thehacker.gearslip.car.CarSystem.CARPLAY); menu = false
            }
        }
    }
}

@Composable
private fun WirelessUsesItem(name: Int, note: Int, selected: Boolean, alpha: Boolean = false, onClick: () -> Unit) {
    androidx.compose.material3.DropdownMenuItem(
        text = {
            Column(Modifier.padding(vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(name))
                    if (alpha) AlphaBadge()
                }
                Text(stringResource(note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        trailingIcon = if (selected) { { Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.connect_uses_chosen)) } } else null,
        onClick = onClick,
    )
}

package app.seb3thehacker.gearslip.ui

import androidx.compose.material.icons.filled.Star
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.offset
import androidx.annotation.StringRes
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.car.theme.DarkStyle
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Checkbox
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Delete
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.car.AppTheme
import app.seb3thehacker.gearslip.car.AssistantApps
import app.seb3thehacker.gearslip.car.AssistantChoice
import app.seb3thehacker.gearslip.host.GearslipAppInfo
import app.seb3thehacker.gearslip.car.CarApps
import app.seb3thehacker.gearslip.car.LauncherMode
import app.seb3thehacker.gearslip.car.CarSettings
import app.seb3thehacker.gearslip.car.LauncherCache
import app.seb3thehacker.gearslip.car.NavBarMode
import app.seb3thehacker.gearslip.car.NavBarPosition
import app.seb3thehacker.gearslip.car.NightMode
import app.seb3thehacker.gearslip.car.Units
import app.seb3thehacker.gearslip.car.TouchScale
import app.seb3thehacker.gearslip.car.VideoBitrate
import app.seb3thehacker.gearslip.car.VideoQuality
import app.seb3thehacker.gearslip.car.theme.GsThemes
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The car's setting groups, each opening its own screen from the phone's home screen. */
enum class CarGroup(@param:StringRes val title: Int) {
    APPS(R.string.crumb_apps),
    FAVOURITES(R.string.favourites_title),
    SCREEN(R.string.car_group_screen),
    NAV_BAR(R.string.car_group_nav_bar),
    SOUND(R.string.car_group_sound),
    NOTIFICATIONS(R.string.notif_title),
    CONNECTION(R.string.settings_connection),
    PLACES(R.string.places_title),
    BROWSER(R.string.app_browser),
    WARNINGS(R.string.car_group_warnings),
    MORE(R.string.car_group_more),

    // Gearslip's own settings, listed in Home's App card rather than the Car one.
    UPDATES(R.string.settings_updates),
    PERMISSIONS(R.string.perm_section),
    USAGE(R.string.settings_usage_notes),
    ABOUT(R.string.settings_about),
    ;

    val isApp: Boolean get() = this == UPDATES || this == PERMISSIONS || this == USAGE || this == ABOUT
}

/** The icon beside each group on Home. */
private val CarGroup.icon: androidx.compose.ui.graphics.vector.ImageVector
    get() = when (this) {
        CarGroup.APPS -> HomeIcons.Apps
        CarGroup.FAVOURITES -> androidx.compose.material.icons.Icons.Filled.Favorite
        CarGroup.SCREEN -> HomeIcons.Screen
        CarGroup.NAV_BAR -> HomeIcons.Dock
        CarGroup.SOUND -> HomeIcons.Sound
        CarGroup.NOTIFICATIONS -> androidx.compose.material.icons.Icons.Filled.Notifications
        CarGroup.CONNECTION -> HomeIcons.Car
        CarGroup.PLACES -> androidx.compose.material.icons.Icons.Filled.Place
        CarGroup.BROWSER -> HomeIcons.Web
        CarGroup.WARNINGS -> androidx.compose.material.icons.Icons.Filled.Warning
        CarGroup.MORE -> HomeIcons.Tune
        CarGroup.UPDATES -> androidx.compose.material.icons.Icons.Filled.CheckCircle
        CarGroup.PERMISSIONS -> androidx.compose.material.icons.Icons.Filled.Lock
        CarGroup.USAGE, CarGroup.ABOUT -> androidx.compose.material.icons.Icons.Filled.Info
    }

@Composable
private fun sizeChoices() = listOf(0.65f to stringResource(R.string.choice_size_xsmall), 0.8f to stringResource(R.string.choice_size_small), 1f to stringResource(R.string.choice_size_normal), 1.25f to stringResource(R.string.choice_size_large), 1.5f to stringResource(R.string.choice_size_xlarge))

/** Marks the menu's Custom entry, which opens [CustomDensityDialog] instead of choosing. */
private const val DENSITY_CUSTOM = -1

/** The presets, a typed-in value when that's what's set, and Custom to type one. */
@Composable
private fun densityChoices(current: Int): List<Pair<Int, String>> {
    val values = CarSettings.DENSITIES.let { if (current != CarSettings.DENSITY_FROM_CAR && current !in it) (it + current).sorted() else it }
    return listOf(CarSettings.DENSITY_FROM_CAR to stringResource(R.string.choice_density_car)) +
        values.map { it to stringResource(R.string.choice_density_dpi, it) } +
        (DENSITY_CUSTOM to stringResource(R.string.choice_density_custom))
}

@Composable
private fun mapSizeChoices(): List<Pair<Int, String>> =
    listOf(CarSettings.MAP_SIZE_AUTO to stringResource(R.string.choice_map_size_auto)) +
        CarSettings.MAP_SIZES.map { it to stringResource(R.string.choice_map_size_percent, it) }

/** Types in any density in [CarSettings.CUSTOM_DENSITIES] (issue #82). */
@Composable
private fun CustomDensityDialog(current: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var text by remember { mutableStateOf(current.takeIf { it != CarSettings.DENSITY_FROM_CAR }?.toString().orEmpty()) }
    val value = text.toIntOrNull()?.takeIf { it in CarSettings.CUSTOM_DENSITIES }
    val range = CarSettings.CUSTOM_DENSITIES
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.density_custom_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.density_custom_note, range.first, range.last))
                OutlinedTextField(
                    text, { text = it.filter(Char::isDigit).take(3) },
                    label = { Text(stringResource(R.string.density_custom_label)) },
                    singleLine = true,
                    isError = text.isNotEmpty() && value == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        },
        confirmButton = { TextButton(onClick = { value?.let(onSave) }, enabled = value != null) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
@Composable
private fun videoQualityChoices() = listOf(
    VideoQuality.LIGHT to stringResource(R.string.choice_video_light),
    VideoQuality.STANDARD to stringResource(R.string.choice_video_standard),
    VideoQuality.HIGH to stringResource(R.string.choice_video_high),
)
@Composable
private fun videoBitrateChoices() = listOf(
    VideoBitrate.AUTO to stringResource(R.string.choice_bitrate_auto),
    VideoBitrate.HIGHER to stringResource(R.string.choice_bitrate_higher),
    VideoBitrate.HIGHEST to stringResource(R.string.choice_bitrate_highest),
)
@Composable
private fun touchChoices() = listOf(
    TouchScale.AUTO to stringResource(R.string.choice_touch_auto),
    TouchScale.AS_SENT to stringResource(R.string.choice_touch_as_sent),
    TouchScale.SCALED to stringResource(R.string.choice_touch_scaled),
)

/** A server the driver runs: its address, or Off, with a dialog to change it. */
@Composable
private fun ServerRow(
    title: String,
    note: String,
    hint: String,
    example: String,
    server: CarSettings.Server,
    onSave: (CarSettings.Server) -> Unit,
    startOpen: Boolean = false,
) {
    var editing by remember { mutableStateOf(startOpen) }
    SettingsRow(
        title,
        Modifier.clickable { editing = true },
        subtitle = note,
        trailing = {
            Text(
                if (server.on) server.url.removePrefix("http://").removePrefix("https://") else stringResource(R.string.server_off),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
            )
        },
    )
    if (!editing) return
    var url by remember { mutableStateOf(server.url) }
    var model by remember { mutableStateOf(server.model) }
    var key by remember { mutableStateOf(server.key) }
    AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(hint, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    url, { url = it.trim() },
                    label = { Text(stringResource(R.string.server_address)) },
                    placeholder = { Text(example) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(model, { model = it }, label = { Text(stringResource(R.string.server_model)) }, singleLine = true)
                OutlinedTextField(
                    key, { key = it.trim() },
                    label = { Text(stringResource(R.string.server_key)) },
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }
        },
        confirmButton = {
            TextButton({
                onSave(CarSettings.Server(url, model, key))
                editing = false
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            Row {
                if (server.on) TextButton({
                    onSave(CarSettings.Server("", "", ""))
                    editing = false
                }) { Text(stringResource(R.string.server_clear)) }
                TextButton({ editing = false }) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

/** Who answers what Gearslip has no command for: nobody, the driver's AI server, or another app. */
@Composable
private fun VoiceAssistantRows() {
    val context = LocalContext.current
    val choice by CarSettings.voiceAssistant.collectAsState()
    val aiServer by CarSettings.aiServer.collectAsState()
    var apps by remember { mutableStateOf<List<GearslipAppInfo>>(emptyList()) }
    var picking by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<GearslipAppInfo?>(null) }
    var serverPicked by remember { mutableStateOf(false) }
    // Again each time the window opens, for an app installed or removed since.
    LaunchedEffect(picking) {
        val saved = CarSettings.voiceAssistant.value
        val usable = withContext(Dispatchers.IO) {
            apps = AssistantApps.installed(context)
            saved !is AssistantChoice.App || AssistantApps.status(context, saved) == AssistantApps.Status.OK
        }
        if (!usable && CarSettings.voiceAssistant.value == saved) CarSettings.setVoiceAssistant(AssistantChoice.None)
    }

    val none = stringResource(R.string.assistant_none)
    val server = stringResource(R.string.car_ai_server)
    SettingsRow(
        stringResource(R.string.car_voice_assistant),
        Modifier.clickable { picking = true },
        subtitle = stringResource(R.string.car_voice_assistant_note),
        trailing = {
            Text(
                when (val c = choice) {
                    AssistantChoice.None -> none
                    AssistantChoice.Server -> server
                    is AssistantChoice.App -> c.label
                },
                Modifier.widthIn(max = 140.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.End,
            )
        },
    )
    if (choice == AssistantChoice.Server) {
        SettingsDivider()
        ServerRow(
            server, stringResource(R.string.car_ai_server_note), stringResource(R.string.ai_server_hint), "http://192.168.1.20:11434", aiServer,
            onSave = {
                CarSettings.setAiServer(it)
                if (!it.on) CarSettings.setVoiceAssistant(AssistantChoice.None)
            },
            startOpen = serverPicked && !aiServer.on,
        )
    }

    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(R.string.car_voice_assistant)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AssistantOption(none, null, choice == AssistantChoice.None) {
                        CarSettings.setVoiceAssistant(AssistantChoice.None)
                        picking = false
                    }
                    AssistantOption(server, null, choice == AssistantChoice.Server) {
                        serverPicked = true
                        CarSettings.setVoiceAssistant(AssistantChoice.Server)
                        picking = false
                    }
                    apps.forEach { info ->
                        val current = (choice as? AssistantChoice.App)?.component == info.component.flattenToString()
                        AssistantOption(info.label, info, current) {
                            if (!current) asking = info
                            picking = false
                        }
                    }
                }
            },
            confirmButton = { TextButton({ picking = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    asking?.let { info ->
        AlertDialog(
            onDismissRequest = { asking = null },
            icon = { AssistantIcon(info, 48) },
            title = { Text(stringResource(R.string.assistant_app_title, info.label)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Any app can take any name; the package is harder to pass off as another's.
                    Text(info.component.packageName, style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.assistant_app_body))
                }
            },
            confirmButton = {
                TextButton({
                    AssistantApps.choice(context, info)?.let(CarSettings::setVoiceAssistant)
                    asking = null
                }) { Text(stringResource(R.string.assistant_app_turn_on)) }
            },
            dismissButton = { TextButton({ asking = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun AssistantOption(label: String, app: GearslipAppInfo?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RadioButton(selected, onClick = null)
        app?.let { AssistantIcon(it, 32) }
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun AssistantIcon(app: GearslipAppInfo, size: Int) {
    val icon = remember(app) { app.icon?.toBitmap(144, 144)?.asImageBitmap() } ?: return
    Image(icon, contentDescription = null, Modifier.size(size.dp))
}

@Composable
private fun themeChoices() = listOf(AppTheme.PHONE to stringResource(R.string.choice_theme_phone), AppTheme.AUTO to stringResource(R.string.choice_auto), AppTheme.LIGHT to stringResource(R.string.choice_theme_light), AppTheme.DARK to stringResource(R.string.choice_theme_dark))
@Composable
private fun darkChoices() = listOf(
    DarkStyle.BLACK to stringResource(R.string.choice_dark_black),
    DarkStyle.BLACK_COLOUR to stringResource(R.string.choice_dark_black_colour),
    DarkStyle.DEEP_COLOUR to stringResource(R.string.choice_dark_deep_colour),
    DarkStyle.GREY to stringResource(R.string.choice_dark_grey),
)
@Composable
private fun nightChoices() = listOf(NightMode.AUTO to stringResource(R.string.choice_auto), NightMode.DAY to stringResource(R.string.choice_night_day), NightMode.NIGHT to stringResource(R.string.choice_night_night))
@Composable
private fun unitChoices() = listOf(Units.AUTO to stringResource(R.string.choice_auto), Units.IMPERIAL to stringResource(R.string.choice_units_imperial), Units.UK to stringResource(R.string.choice_units_uk), Units.METRIC to stringResource(R.string.choice_units_metric))
@Composable
private fun navPositionChoices() = listOf(
    NavBarPosition.BOTTOM to stringResource(R.string.choice_nav_bottom),
    NavBarPosition.LEFT to stringResource(R.string.car_left),
    NavBarPosition.RIGHT to stringResource(R.string.car_right),
)

@Composable
private fun navSizeChoices() = listOf(CarSettings.SIZE_AS_SCREEN to stringResource(R.string.choice_size_same)) + sizeChoices()

@Composable
private fun navBarChoices() = listOf(
    NavBarMode.SHOW to stringResource(R.string.choice_nav_show),
    NavBarMode.HIDE_NAVIGATING to stringResource(R.string.choice_nav_hide_navigating),
    NavBarMode.HIDE to stringResource(R.string.choice_nav_hide),
)
@Composable
private fun openChoices(): List<Pair<String, String>> {
    val context = LocalContext.current
    val apps = remember(context) { CarApps.shown(LauncherMode.enabled(context), LauncherMode.canCall(context)) }
    return listOf(CarSettings.HOME to stringResource(R.string.choice_open_home)) + apps.map { it.id to stringResource(it.labelRes) }
}

/**
 * The car's settings on the phone's home screen: one card per group with a summary of where it
 * stands, each opening a screen of its own. They are the same settings as the car's own Settings
 * app, so a change in either shows in both; the phone is just the easier place when parked.
 */
@Composable
internal fun HomeCarSettings(onOpen: (CarGroup) -> Unit, modifier: Modifier = Modifier) {
    val scale by CarSettings.scale.collectAsState()
    val open by CarSettings.openOnConnect.collectAsState()
    val navBar by CarSettings.navBarMode.collectAsState()
    val navBarPosition by CarSettings.navBarPosition.collectAsState()
    val pipeAudio by CarSettings.pipeAudio.collectAsState()
    val shizukuAudio by CarSettings.shizukuAudio.collectAsState()
    val speakDirections by CarSettings.speakDirections.collectAsState()
    val bluetoothWarning by CarSettings.bluetoothWarning.collectAsState()
    val locationWarning by CarSettings.locationWarning.collectAsState()
    val playerLeft by CarSettings.playerLeft.collectAsState()
    val doNotDisturb by CarSettings.doNotDisturb.collectAsState()
    val hideMessageText by CarSettings.hideMessageText.collectAsState()
    val theme by CarSettings.appTheme.collectAsState()
    val experimental by CarSettings.experimentalFeaturesEnabled.collectAsState()
    val browserEngine by app.seb3thehacker.gearslip.browser.BrowserSettings.searchEngine.collectAsState()
    val browserAdBlock by app.seb3thehacker.gearslip.browser.BrowserSettings.adBlock.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val resources = LocalResources.current
    // Home's status card can turn Gearslip back on, so the Connection summary follows the switch.
    val gearslipEnabled by androidx.compose.runtime.remember { app.seb3thehacker.gearslip.AppSettings.gearslipEnabledFlow(context) }.collectAsState()

    val opens = openChoices()
    val sizes = sizeChoices()
    val themes = themeChoices()
    val navBars = navBarChoices()
    val navPositions = navPositionChoices()
    fun str(id: Int) = resources.getString(id)
    // Read again each time Home shows, so a place saved a moment ago is listed.
    val places = androidx.compose.runtime.remember { app.seb3thehacker.gearslip.car.SavedPlaces.all(context) }
    androidx.compose.runtime.LaunchedEffect(Unit) { app.seb3thehacker.gearslip.call.Favourites.load(context) }
    val favourites by app.seb3thehacker.gearslip.call.Favourites.list.collectAsState()
    fun summary(group: CarGroup) = when (group) {
        CarGroup.APPS -> listOf(str(R.string.car_apps_sub))
        CarGroup.FAVOURITES -> favourites.map { it.name.substringBefore(' ').ifBlank { it.number } }
            .ifEmpty { listOf(str(R.string.favourites_sub)) }
        CarGroup.SCREEN -> listOf(opens.label(open), sizes.label(scale), themes.label(theme))
        CarGroup.NAV_BAR -> listOf(
            navBars.label(navBar),
            if (navBarPosition != NavBarPosition.BOTTOM) navPositions.label(navBarPosition)
            else str(if (playerLeft) R.string.summary_player_left else R.string.summary_player_right),
        )
        CarGroup.SOUND -> listOf(
            str(
                when (CarSettings.audioRoute(pipeAudio, shizukuAudio)) {
                    CarSettings.AudioRoute.BLUETOOTH -> R.string.summary_bluetooth_audio
                    CarSettings.AudioRoute.GEARSLIP -> R.string.summary_usb_audio
                    CarSettings.AudioRoute.SHIZUKU -> R.string.summary_shizuku_audio
                },
            ),
            str(if (speakDirections) R.string.summary_directions_on else R.string.summary_directions_off),
        )
        CarGroup.NOTIFICATIONS -> listOf(
            str(if (doNotDisturb) R.string.notif_dnd_on else R.string.summary_dnd_off),
            str(if (hideMessageText) R.string.summary_text_hidden else R.string.summary_text_shown),
        )
        CarGroup.CONNECTION -> connectionSummary(context, gearslipEnabled != false)
        CarGroup.PLACES -> places.mapIndexedNotNull { i, place ->
            when {
                place.address.isBlank() -> null
                i == app.seb3thehacker.gearslip.car.SavedPlaces.HOME -> str(R.string.places_home)
                i == app.seb3thehacker.gearslip.car.SavedPlaces.WORK -> str(R.string.places_work)
                else -> place.label.ifBlank { resources.getString(R.string.places_other, i - app.seb3thehacker.gearslip.car.SavedPlaces.WORK) }
            }
        }.ifEmpty { listOf(str(R.string.places_sub)) }
        CarGroup.WARNINGS -> listOf(
            str(if (bluetoothWarning && !pipeAudio) R.string.summary_bluetooth_on else R.string.summary_bluetooth_off),
            str(if (locationWarning) R.string.summary_location_on else R.string.summary_location_off),
        )
        CarGroup.BROWSER -> listOf(
            if (browserEngine == app.seb3thehacker.gearslip.browser.SearchEngine.CUSTOM) str(R.string.browser_search_custom) else browserEngine.label,
            str(if (browserAdBlock) R.string.summary_adblock_on else R.string.summary_adblock_off),
        )
        CarGroup.UPDATES, CarGroup.PERMISSIONS, CarGroup.USAGE, CarGroup.ABOUT -> emptyList()
        CarGroup.MORE -> listOf(
            str(if (experimental) R.string.summary_experimental_shown else R.string.summary_experimental_hidden),
        )
    }.filter { it.isNotEmpty() }.joinToString(" · ")

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(R.string.home_car),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(start = 4.dp),
        )
        SettingsCard {
            CarGroup.entries.filter { !it.isApp }.forEachIndexed { i, group ->
                if (i > 0) SettingsDivider()
                SettingsRow(
                    stringResource(group.title),
                    Modifier.clickable { onOpen(group) },
                    subtitle = summary(group),
                    icon = group.icon,
                    trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                )
            }
        }
    }
}

/** Which link Gearslip tries first, and any that are switched off. */
private fun connectionSummary(context: android.content.Context, gearslipEnabled: Boolean): List<String> {
    val cable = app.seb3thehacker.gearslip.AppSettings.cableEnabled(context)
    val wireless = app.seb3thehacker.gearslip.AppSettings.wirelessAutoConnect(context)
    val cableFirst = app.seb3thehacker.gearslip.AppSettings.connectionOrder(context) ==
        app.seb3thehacker.gearslip.AppSettings.ConnectionOrder.CABLE_FIRST
    return when {
        !gearslipEnabled -> listOf(context.getString(R.string.summary_gearslip_off))
        cable && wireless -> listOf(context.getString(if (cableFirst) R.string.summary_cable_first else R.string.summary_wireless_first))
        cable -> listOf(context.getString(R.string.summary_cable_only))
        wireless -> listOf(context.getString(R.string.summary_wireless_only))
        else -> listOf(context.getString(R.string.summary_no_link))
    }
}

/**
 * The certificate settings, hidden while CarPlay is chosen, which uses none. A cable is always
 * Android Auto, so they stay for a car on the cable that is waiting for one, or one that failed.
 */
@Composable
private fun ConnectionCertificate() {
    val context = LocalContext.current
    val system by CarSettings.carSystem.collectAsState()
    val status by app.seb3thehacker.gearslip.SessionStatus.state.collectAsState()
    fun cableWaits() = app.seb3thehacker.gearslip.AppSettings.usbWaitsForCert(context) &&
        app.seb3thehacker.gearslip.CableLink.attached(context) != null
    // Once shown it stays, so it doesn't vanish as soon as the certificate it asked for loads.
    var forCable by remember(system) { mutableStateOf(cableWaits()) }
    LaunchedEffect(system) {
        while (!forCable) {
            kotlinx.coroutines.delay(2_000)
            forCable = cableWaits()
        }
    }
    if (system != app.seb3thehacker.gearslip.car.CarSystem.CARPLAY || forCable ||
        status.route == app.seb3thehacker.gearslip.SessionStatus.Route.ANDROID_AUTO_USB
    ) CertificateSection()
}

/** One group of the car's settings, on a screen of its own. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun CarGroupScreen(group: CarGroup, onBack: () -> Unit, onOpenRecommendedApps: () -> Unit = {}, onReplayTutorial: () -> Unit = {}) {
    androidx.compose.material3.Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = { Text(stringResource(group.title)) },
                navigationIcon = {
                    androidx.compose.material3.IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 24.dp)
                .verticalScroll(androidx.compose.foundation.rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!group.isApp) SettingsCard { GroupRows(group) }
            // The bigger pieces each keep their own card: the car screen's size and the preview's,
            // and the two voice models with their downloads.
            when (group) {
                CarGroup.APPS -> SettingsCard {
                    SettingsRow(
                        stringResource(R.string.recommended_title),
                        Modifier.clickable(onClick = onOpenRecommendedApps),
                        icon = androidx.compose.material.icons.Icons.Filled.Star,
                        trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
                    )
                }
                CarGroup.SCREEN -> CarScreenSection()
                CarGroup.CONNECTION -> ConnectionCertificate()
                CarGroup.UPDATES -> UpdatePage()
                CarGroup.PERMISSIONS -> PermissionsSection(titled = false)
                CarGroup.USAGE -> {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    SettingsSection(null, header = usageStatsIntro(context)) { UsageStatsRows() }
                }
                CarGroup.ABOUT -> {
                    AboutSection(onReplayTutorial)
                    if (app.seb3thehacker.gearslip.BuildConfig.DEV_BUILD) DebugSection()
                }
                CarGroup.SOUND -> {
                    CarAudioSection()
                    VoiceModelSection()
                }
                else -> Unit
            }
            // The car's own Settings has no list of apps, and connecting is set up on the phone.
            if (!group.isApp && group != CarGroup.APPS && group != CarGroup.CONNECTION && group != CarGroup.FAVOURITES) Text(
                stringResource(R.string.car_group_same),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

/**
 * Who's at the top of the car's Phone app. Added through Android's contact picker, which hands
 * over just the one number chosen, so no contacts permission is needed to add someone.
 */
@Composable
private fun FavouriteRows() {
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) { app.seb3thehacker.gearslip.call.Favourites.load(context) }
    val people by app.seb3thehacker.gearslip.call.Favourites.list.collectAsState()
    val confirm by app.seb3thehacker.gearslip.call.Favourites.confirm.collectAsState()
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        app.seb3thehacker.gearslip.call.Favourites.addFromPicker(context, uri)
    }
    people.forEachIndexed { i, person ->
        if (i > 0) SettingsDivider()
        SettingsRow(
            person.name.ifBlank { person.number },
            subtitle = person.number,
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (i > 0) androidx.compose.material3.IconButton({ app.seb3thehacker.gearslip.call.Favourites.moveUp(context, person) }) {
                        Icon(androidx.compose.material.icons.Icons.Filled.KeyboardArrowUp, stringResource(R.string.favourites_move_up, person.name))
                    }
                    androidx.compose.material3.IconButton({ app.seb3thehacker.gearslip.call.Favourites.remove(context, person) }) {
                        Icon(androidx.compose.material.icons.Icons.Filled.Delete, stringResource(R.string.favourites_remove, person.name))
                    }
                }
            },
        )
    }
    if (people.size < app.seb3thehacker.gearslip.call.Favourites.MAX) {
        if (people.isNotEmpty()) SettingsDivider()
        SettingsRow(
            stringResource(R.string.favourites_add),
            Modifier.clickable {
                runCatching {
                    pick.launch(android.content.Intent(android.content.Intent.ACTION_PICK, android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
                }
            },
            subtitle = stringResource(R.string.favourites_add_note, app.seb3thehacker.gearslip.call.Favourites.MAX - people.size),
            icon = androidx.compose.material.icons.Icons.Filled.Add,
        )
    }
    SettingsDivider()
    Toggle(
        stringResource(R.string.favourites_confirm), confirm,
        { app.seb3thehacker.gearslip.call.Favourites.setConfirm(context, it) },
        stringResource(R.string.favourites_confirm_note),
    )
}

@Composable
private fun GroupRows(group: CarGroup) {
    val scale by CarSettings.scale.collectAsState()
    val density by CarSettings.carDensity.collectAsState()
    val mapSize by CarSettings.mapAppSize.collectAsState()
    val open by CarSettings.openOnConnect.collectAsState()
    val night by CarSettings.nightMode.collectAsState()
    val units by CarSettings.units.collectAsState()
    val navBar by CarSettings.navBarMode.collectAsState()
    val navBarPosition by CarSettings.navBarPosition.collectAsState()
    val navBarSize by CarSettings.navBarSize.collectAsState()
    val pipeAudio by CarSettings.pipeAudio.collectAsState()
    val directionsOverMusic by CarSettings.directionsOverMusic.collectAsState()
    val speakDirections by CarSettings.speakDirections.collectAsState()
    val turnGlow by CarSettings.turnGlow.collectAsState()
    val turnChime by CarSettings.turnChime.collectAsState()
    val lockedPhoneApps by CarSettings.lockedPhoneApps.collectAsState()
    val systemSpeech by CarSettings.systemSpeech.collectAsState()
    val bluetoothWarning by CarSettings.bluetoothWarning.collectAsState()
    val locationWarning by CarSettings.locationWarning.collectAsState()
    val autoplay by CarSettings.autoplay.collectAsState()
    val playerTitle by CarSettings.playerTitle.collectAsState()
    val playerLeft by CarSettings.playerLeft.collectAsState()
    val navMic by CarSettings.navMic.collectAsState()
    val seeThrough by CarSettings.seeThrough.collectAsState()
val appColors by CarSettings.appColors.collectAsState()
    val theme by CarSettings.appTheme.collectAsState()
    val uiTheme by CarSettings.uiTheme.collectAsState()
    val darkStyle by CarSettings.darkStyle.collectAsState()
    val experimental by CarSettings.experimentalFeaturesEnabled.collectAsState()
    val carSensors by CarSettings.carSensorsEnabled.collectAsState()
    val adaptiveVideo by CarSettings.adaptiveVideoEnabled.collectAsState()
    val clusterVideo by CarSettings.clusterVideoEnabled.collectAsState()
    val videoQuality by CarSettings.videoQuality.collectAsState()
    val videoBitrate by CarSettings.videoBitrate.collectAsState()
    val touchScale by CarSettings.touchScale.collectAsState()
    val speechServer by CarSettings.speechServer.collectAsState()
    val appCommands by CarSettings.appCommands.collectAsState()

    when (group) {
        CarGroup.APPS -> AppRows()
        CarGroup.FAVOURITES -> FavouriteRows()
        CarGroup.SCREEN -> {
            Choice(stringResource(R.string.car_open_on_connect), openChoices(), open, CarSettings::setOpenOnConnect)
            SettingsDivider()
            Choice(stringResource(R.string.car_size), sizeChoices(), scale, CarSettings::setScale)
            SettingsDivider()
            var customDensity by remember { mutableStateOf(false) }
            Choice(
                stringResource(R.string.car_density), densityChoices(density), density,
                { if (it == DENSITY_CUSTOM) customDensity = true else CarSettings.setCarDensity(it) },
                note = stringResource(R.string.car_density_note),
            )
            if (customDensity) {
                CustomDensityDialog(density, onDismiss = { customDensity = false }) {
                    CarSettings.setCarDensity(it)
                    customDensity = false
                }
            }
            SettingsDivider()
            Choice(
                stringResource(R.string.car_map_size), mapSizeChoices(), mapSize, CarSettings::setMapAppSize,
                note = stringResource(R.string.car_map_size_note),
            )
            SettingsDivider()
            Choice(stringResource(R.string.car_app_theme), themeChoices(), theme, CarSettings::setAppTheme)
            SettingsDivider()
            if (theme != AppTheme.LIGHT) {
                Choice(stringResource(R.string.car_dark_mode), darkChoices(), darkStyle, CarSettings::setDarkStyle)
                SettingsDivider()
            }
            Choice(stringResource(R.string.car_buttons), GsThemes.builtIn.map { it.id to it.name }, uiTheme, CarSettings::setUiTheme)
            SettingsDivider()
            Toggle(stringResource(R.string.car_see_through), seeThrough, CarSettings::setSeeThrough, note = stringResource(R.string.car_see_through_note))
            SettingsDivider()
            Choice(stringResource(R.string.car_map_day_night), nightChoices(), night, CarSettings::setNightMode)
            SettingsDivider()
            Choice(stringResource(R.string.car_units), unitChoices(), units, CarSettings::setUnits)
            SettingsDivider()
            Choice(stringResource(R.string.car_video_quality), videoQualityChoices(), videoQuality, CarSettings::setVideoQuality, note = stringResource(R.string.car_video_quality_note))
            SettingsDivider()
            Choice(stringResource(R.string.car_video_bitrate), videoBitrateChoices(), videoBitrate, CarSettings::setVideoBitrate, note = stringResource(R.string.car_video_bitrate_note))
            SettingsDivider()
            Choice(stringResource(R.string.car_touch_scale), touchChoices(), touchScale, CarSettings::setTouchScale, note = stringResource(R.string.car_touch_scale_note))
            SettingsDivider()
            WallpaperRows()
        }
        CarGroup.NAV_BAR -> {
            Choice(stringResource(R.string.car_nav_bar), navBarChoices(), navBar, CarSettings::setNavBarMode)
            SettingsDivider()
            Choice(
                stringResource(R.string.car_nav_bar_position), navPositionChoices(), navBarPosition, CarSettings::setNavBarPosition,
                note = if (navBarPosition != NavBarPosition.BOTTOM) stringResource(R.string.car_nav_bar_position_note) else null,
            )
            SettingsDivider()
            Choice(stringResource(R.string.car_nav_bar_size), navSizeChoices(), navBarSize, CarSettings::setNavBarSize)
            SettingsDivider()
            Toggle(stringResource(R.string.car_app_colors), appColors, CarSettings::setAppColors, note = stringResource(R.string.car_app_colors_note))
            SettingsDivider()
            Toggle(stringResource(R.string.car_nav_mic), navMic, CarSettings::setNavMic, note = stringResource(R.string.car_nav_mic_note))
            SettingsDivider()
            BarItemRows()
            SettingsDivider()
            if (navBarPosition == NavBarPosition.BOTTOM) {
                Choice(stringResource(R.string.car_player_nav_bar), listOf(false to stringResource(R.string.car_skip_buttons), true to stringResource(R.string.car_song_title)), playerTitle, CarSettings::setPlayerTitle)
                SettingsDivider()
            }
            Choice(stringResource(R.string.car_player_beside_map), listOf(false to stringResource(R.string.car_right), true to stringResource(R.string.car_left)), playerLeft, CarSettings::setPlayerLeft, note = stringResource(R.string.car_player_beside_map_note))
            SettingsDivider()
            Toggle(stringResource(R.string.car_autoplay), autoplay, CarSettings::setAutoplay, note = stringResource(R.string.car_autoplay_note))
        }
        CarGroup.SOUND -> {
            Toggle(
                stringResource(R.string.car_spoken_directions),
                speakDirections,
                CarSettings::setSpeakDirections,
                note = stringResource(R.string.car_spoken_directions_note),
            )
            if (speakDirections) {
                SettingsDivider()
                Toggle(
                    stringResource(R.string.car_directions_over_music),
                    directionsOverMusic,
                    CarSettings::setDirectionsOverMusic,
                    note = stringResource(R.string.car_directions_over_music_note),
                )
            }
            SettingsDivider()
            Toggle(
                stringResource(R.string.car_phone_speech),
                systemSpeech,
                CarSettings::setSystemSpeech,
                note = stringResource(R.string.car_phone_speech_note),
            )
            SettingsDivider()
            ServerRow(stringResource(R.string.car_speech_server), stringResource(R.string.car_speech_server_note), stringResource(R.string.speech_server_hint), "http://192.168.1.20:8080", speechServer, CarSettings::setSpeechServer)
            SettingsDivider()
            VoiceAssistantRows()
            SettingsDivider()
            Toggle(stringResource(R.string.car_app_commands), appCommands, CarSettings::setAppCommands, note = stringResource(R.string.car_app_commands_note))
        }
        CarGroup.NOTIFICATIONS -> {
            val doNotDisturb by CarSettings.doNotDisturb.collectAsState()
            val hideMessageText by CarSettings.hideMessageText.collectAsState()
            Toggle(stringResource(R.string.notif_dnd), doNotDisturb, CarSettings::setDoNotDisturb, note = stringResource(R.string.notif_dnd_note))
            SettingsDivider()
            Toggle(stringResource(R.string.car_hide_message_text), hideMessageText, CarSettings::setHideMessageText, note = stringResource(R.string.car_hide_message_text_note))
            SettingsDivider()
            val autoSend by CarSettings.autoSendReplies.collectAsState()
            Toggle(stringResource(R.string.car_auto_send), autoSend, CarSettings::setAutoSendReplies, note = stringResource(R.string.car_auto_send_note))
        }
        CarGroup.UPDATES, CarGroup.PERMISSIONS, CarGroup.USAGE, CarGroup.ABOUT -> Unit
        CarGroup.CONNECTION -> {
            // CarPlay or Android Auto, as chosen in setup. Only wireless can use either.
            androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(stringResource(R.string.connection_wireless_uses), style = MaterialTheme.typography.titleMedium)
                androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
                CarSystemSwitch()
                CarSystemHint()
            }
            SettingsDivider()
            ConnectionRows()
            SettingsDivider()
            Toggle(
                stringResource(R.string.car_adaptive_video),
                adaptiveVideo,
                CarSettings::setAdaptiveVideoEnabled,
                note = stringResource(R.string.car_adaptive_video_note),
            )
        }
        CarGroup.PLACES -> Unit
        CarGroup.WARNINGS -> {
            if (!pipeAudio) {
                Toggle(stringResource(R.string.car_warn_bluetooth), bluetoothWarning, CarSettings::setBluetoothWarning)
                SettingsDivider()
            }
            Toggle(stringResource(R.string.car_warn_location), locationWarning, CarSettings::setLocationWarning)
        }
        CarGroup.BROWSER -> BrowserSettingsRows { WebPageRow() }
        CarGroup.MORE -> {
            Toggle(
                stringResource(R.string.car_cluster_video),
                clusterVideo,
                CarSettings::setClusterVideoEnabled,
                note = stringResource(R.string.car_cluster_video_note),
            )
            SettingsDivider()
            Toggle(stringResource(R.string.car_experimental), experimental, CarSettings::setExperimentalFeaturesEnabled, note = stringResource(R.string.car_experimental_note))
            if (experimental) {
                SettingsDivider()
                Toggle(
                    stringResource(R.string.car_vehicle_data),
                    carSensors,
                    CarSettings::setCarSensorsEnabled,
                    note = stringResource(R.string.car_vehicle_data_note),
                )
                SettingsDivider()
                Toggle(stringResource(R.string.car_turn_chime), turnChime, CarSettings::setTurnChime, note = stringResource(R.string.car_turn_chime_note))
                SettingsDivider()
                Toggle(stringResource(R.string.car_turn_glow), turnGlow, CarSettings::setTurnGlow, note = stringResource(R.string.car_turn_glow_note))
                SettingsDivider()
                PassengerUnlockToggle()
                SettingsDivider()
                Toggle(stringResource(R.string.car_locked_phone_apps), lockedPhoneApps, CarSettings::setLockedPhoneApps, note = stringResource(R.string.car_locked_phone_apps_note))
            }
        }
    }
}

/** One row per tile the installed apps put in the car's drawer, ticked while it shows there. */
@Composable
private fun AppRows() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val apps by LauncherCache.state.collectAsState()
    val hidden by CarSettings.hiddenApps.collectAsState()
    // Its own scan, so an app installed since the last drive is here to choose.
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { LauncherCache.load(context, force = true) } }
    val rows = apps.orEmpty().mapNotNull { entry -> entry.componentId?.let { it to entry } }
    if (rows.isEmpty()) SettingsRow(stringResource(if (apps == null) R.string.car_apps_finding else R.string.car_apps_none))
    val custom by app.seb3thehacker.gearslip.host.CustomCarApps.state.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    fun rescan() = scope.launch { withContext(Dispatchers.IO) { LauncherCache.load(context, force = true) } }
    rows.forEachIndexed { i, (id, entry) ->
        val shown = id !in hidden
        val pkg = entry.media?.component?.packageName ?: entry.messaging?.packageName
        val added = pkg != null && custom.orEmpty().any { it.packageName == pkg }
        if (i > 0) SettingsDivider()
        SettingsRow(
            entry.label,
            Modifier.toggleable(shown, role = Role.Checkbox) { CarSettings.setAppHidden(id, !it) },
            subtitle = if (added) stringResource(R.string.car_apps_added_by_you) else null,
            leading = {
                Box {
                    entry.icon?.let { Image(it, contentDescription = null, Modifier.size(40.dp)) }
                    // The same red X the car shows, so it's clear why the app starts unticked.
                    if (app.seb3thehacker.gearslip.car.markedBroken(context, entry)) {
                        app.seb3thehacker.gearslip.car.BrokenBadge(
                            16.dp,
                            Modifier.align(Alignment.BottomEnd)
                                .offset(x = 4.dp, y = 3.dp)
                                .border(2.dp, MaterialTheme.colorScheme.surfaceContainerHigh, androidx.compose.foundation.shape.CircleShape),
                        )
                    }
                }
            },
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (added && pkg != null) {
                        androidx.compose.material3.IconButton({
                            app.seb3thehacker.gearslip.host.CustomCarApps.remove(context, pkg)
                            rescan()
                        }) { Icon(androidx.compose.material.icons.Icons.Filled.Delete, stringResource(R.string.car_apps_remove, entry.label)) }
                    }
                    Checkbox(checked = shown, onCheckedChange = null)
                }
            },
        )
    }
    if (apps != null) {
        SettingsDivider()
        SettingsRow(
            stringResource(R.string.car_apps_add),
            Modifier.clickable { adding = true },
            subtitle = stringResource(R.string.car_apps_add_note),
            icon = androidx.compose.material.icons.Icons.Filled.Add,
        )
    }
    if (adding) {
        AddCarAppDialog(
            listed = rows.mapNotNull { (_, e) -> e.media?.component?.packageName ?: e.messaging?.packageName ?: e.template?.component?.packageName }.toSet(),
            onDismiss = { adding = false },
        ) { pkg, kind ->
            app.seb3thehacker.gearslip.host.CustomCarApps.add(context, pkg, kind)
            adding = false
            rescan()
        }
    }
}

/** The names that more than one app in [labels] goes by, in lower case, so the picker can tell them apart. */
internal fun repeatedLabels(labels: List<String>): Set<String> =
    labels.groupingBy { it.lowercase() }.eachCount().filterValues { it > 1 }.keys

/**
 * Picks an installed app the car doesn't list, then whether it's music or messages (issue #84).
 * Music plays through Gearslip's player from the app's playback session; messages show from its
 * notifications. Neither needs the app to support Android Auto.
 */
@Composable
private fun AddCarAppDialog(
    listed: Set<String>,
    onDismiss: () -> Unit,
    onAdd: (String, app.seb3thehacker.gearslip.host.CustomCarApps.Kind) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var picked by remember { mutableStateOf<Pair<String, String>?>(null) }
    val candidates by androidx.compose.runtime.produceState<List<Triple<String, String, androidx.compose.ui.graphics.ImageBitmap?>>?>(null) {
        value = withContext(Dispatchers.IO) {
            val manager = context.packageManager
            manager.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName to it.loadLabel(manager).toString() }
                .distinctBy { it.first }
                .filter { (pkg, _) -> pkg != context.packageName && pkg !in listed }
                .sortedBy { it.second.lowercase() }
                .map { (pkg, label) ->
                    val icon = runCatching { manager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
                    Triple(pkg, label, icon)
                }
        }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(picked?.let { stringResource(R.string.car_apps_add_as, it.second) } ?: stringResource(R.string.car_apps_add_pick)) },
        text = {
            val choice = picked
            if (choice == null) {
                val list = candidates
                if (list == null) {
                    Text(stringResource(R.string.car_apps_finding))
                } else {
                    val repeated = remember(list) { repeatedLabels(list.map { it.second }) }
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(list.size) { i ->
                            val (pkg, label, icon) = list[i]
                            Row(
                                Modifier.fillMaxWidth().clickable { picked = pkg to label }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                icon?.let { Image(it, contentDescription = null, Modifier.size(36.dp)) }
                                Column {
                                    Text(label, style = MaterialTheme.typography.bodyLarge)
                                    // Several apps can share a name, such as a phone's three cameras.
                                    if (label.lowercase() in repeated) {
                                        Text(pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    KindRow(stringResource(R.string.car_apps_as_media), stringResource(R.string.car_apps_as_media_note)) {
                        onAdd(choice.first, app.seb3thehacker.gearslip.host.CustomCarApps.Kind.MEDIA)
                    }
                    KindRow(stringResource(R.string.car_apps_as_messaging), stringResource(R.string.car_apps_as_messaging_note)) {
                        onAdd(choice.first, app.seb3thehacker.gearslip.host.CustomCarApps.Kind.MESSAGING)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            androidx.compose.material3.TextButton({ if (picked != null) picked = null else onDismiss() }) {
                Text(stringResource(if (picked != null) R.string.back else R.string.cancel))
            }
        },
    )
}

@Composable
private fun KindRow(title: String, note: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
        Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun <T> List<Pair<T, String>>.label(value: T): String = firstOrNull { it.first == value }?.second.orEmpty()

/** A setting with a few named choices: its current one shown, the rest a tap away. */
@Composable
private fun <T> Choice(title: String, choices: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, note: String? = null) {
    var menu by remember { mutableStateOf(false) }
    SettingsRow(
        title,
        Modifier.clickable { menu = true },
        subtitle = note,
        trailing = {
            // The menu hangs from the value it changes, at the row's end.
            Box {
                // A long value wraps within part of the row, so the title and its note keep room.
                Text(
                    choices.label(selected), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.End,
                    modifier = Modifier.layout { measurable, constraints ->
                        val max = if (constraints.hasBoundedWidth) (constraints.maxWidth * 0.4f).toInt() else constraints.maxWidth
                        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = max))
                        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                    },
                )
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    choices.forEach { (value, label) ->
                        DropdownMenuItem(
                            text = { Text(label, fontWeight = if (value == selected) FontWeight.Bold else FontWeight.Normal) },
                            onClick = {
                                onSelect(value)
                                menu = false
                            },
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun Toggle(title: String, on: Boolean, onChange: (Boolean) -> Unit, note: String? = null) {
    SettingsRow(
        title,
        Modifier.toggleable(on, role = Role.Switch, onValueChange = onChange),
        subtitle = note,
        trailing = { Switch(checked = on, onCheckedChange = null) },
    )
}

/** The page the car's Browser app opens, typed here instead of on the car's keyboard. */
@Composable
private fun WebPageRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var url by remember { mutableStateOf(app.seb3thehacker.gearslip.AppSettings.startupUrl(context)) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        androidx.compose.material3.OutlinedTextField(
            url,
            {
                url = it
                app.seb3thehacker.gearslip.AppSettings.setStartupUrl(context, it)
            },
            label = { Text(stringResource(R.string.web_page)) },
            placeholder = { Text("DuckDuckGo") },
            singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            stringResource(R.string.web_page_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/**
 * How music reaches the car, one choice of three: Bluetooth as usual, through Gearslip with
 * Android's capture (a prompt each drive), or through Gearslip recorded by Shizuku (no prompt,
 * every app). The same choice as setup and the car's own Settings.
 */
@Composable
internal fun CarAudioSection() {
    val pipe by CarSettings.pipeAudio.collectAsState()
    val shizukuAudio by CarSettings.shizukuAudio.collectAsState()
    val shizuku by app.seb3thehacker.gearslip.shizuku.ShizukuSetup.state.collectAsState()
    val route = CarSettings.audioRoute(pipe, shizukuAudio)
    LaunchedEffect(Unit) { app.seb3thehacker.gearslip.shizuku.ShizukuSetup.refresh() }
    SettingsSection(
        stringResource(R.string.car_audio),
        footer = stringResource(
            when (route) {
                CarSettings.AudioRoute.BLUETOOTH -> R.string.car_audio_bt_footer
                CarSettings.AudioRoute.GEARSLIP -> R.string.car_audio_bt_footer
                CarSettings.AudioRoute.SHIZUKU -> R.string.car_audio_bt_footer
            },
        ),
    ) {
        listOf(
            Triple(CarSettings.AudioRoute.BLUETOOTH, R.string.car_audio_bt, R.string.car_audio_bt_sub),
            Triple(CarSettings.AudioRoute.GEARSLIP, R.string.guide_audio_usb, R.string.car_audio_usb_sub),
            Triple(CarSettings.AudioRoute.SHIZUKU, R.string.audio_shizuku, R.string.audio_shizuku_sub),
        ).forEachIndexed { i, (value, title, sub) ->
            if (i > 0) SettingsDivider()
            val chosen = route == value
            SettingsRow(
                stringResource(title),
                Modifier.selectable(chosen, role = androidx.compose.ui.semantics.Role.RadioButton) { CarSettings.setAudioRoute(value) },
                subtitle = stringResource(sub),
                trailing = { androidx.compose.material3.RadioButton(selected = chosen, onClick = null) },
            )
        }
        // Through Gearslip: the two commands that end the prompt, right under it.
        if (route == CarSettings.AudioRoute.GEARSLIP) {
            UsbAudioGrants(Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        }
        // Shizuku chosen: what it still needs, right under it.
        if (route == CarSettings.AudioRoute.SHIZUKU) {
            val only by CarSettings.shizukuOnly.collectAsState()
            Toggle(stringResource(R.string.audio_shizuku_only), only, CarSettings::setShizukuOnly, note = stringResource(R.string.audio_shizuku_only_note))
            if (shizuku == app.seb3thehacker.gearslip.shizuku.ShizukuSetup.State.MISSING) {
                Text(
                    stringResource(R.string.audio_shizuku_missing),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            } else {
                ShizukuGrantButton(Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }
        }
    }
}

/** The Apps page background: off, the driver's photos, or the weather drawn live. */
@Composable
private fun WallpaperRows() {
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.remember(context) { app.seb3thehacker.gearslip.car.CarWallpaper.apply { init(context) } }
    val mode by app.seb3thehacker.gearslip.car.CarWallpaper.mode.collectAsState()
    val samePhoto by app.seb3thehacker.gearslip.car.CarWallpaper.samePhoto.collectAsState()
    Choice(
        stringResource(R.string.car_wallpaper),
        listOf(
            app.seb3thehacker.gearslip.car.CarWallpaper.Mode.OFF to stringResource(R.string.choice_wallpaper_off),
            app.seb3thehacker.gearslip.car.CarWallpaper.Mode.PHOTO to stringResource(R.string.choice_wallpaper_photo),
        ) + if (app.seb3thehacker.gearslip.BuildConfig.DEV_BUILD) {
            // The live weather isn't finished, so only debug builds offer it for now. The demo
            // isn't translated: it's for checking every scene.
            listOf(
                app.seb3thehacker.gearslip.car.CarWallpaper.Mode.WEATHER to stringResource(R.string.choice_wallpaper_weather),
                app.seb3thehacker.gearslip.car.CarWallpaper.Mode.DEMO to "Weather demo",
            )
        } else emptyList(),
        mode,
        { app.seb3thehacker.gearslip.car.CarWallpaper.setMode(context, it) },
        // The note describes the live weather, which release builds don't offer yet.
        note = if (app.seb3thehacker.gearslip.BuildConfig.DEV_BUILD) stringResource(R.string.car_wallpaper_note) else null,
    )
    if (mode == app.seb3thehacker.gearslip.car.CarWallpaper.Mode.PHOTO) {
        SettingsDivider()
        Toggle(
            stringResource(R.string.car_wallpaper_same), samePhoto,
            { app.seb3thehacker.gearslip.car.CarWallpaper.setSamePhoto(context, it) },
            note = stringResource(R.string.car_wallpaper_same_note),
        )
        SettingsDivider()
        WallpaperPhotoRow(dark = false, single = samePhoto)
        if (!samePhoto) {
            SettingsDivider()
            WallpaperPhotoRow(dark = true, single = false)
        }
    }
}

@Composable
private fun WallpaperPhotoRow(dark: Boolean, single: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val version by app.seb3thehacker.gearslip.car.CarWallpaper.photos.collectAsState()
    val chosen = androidx.compose.runtime.remember(version, dark) { app.seb3thehacker.gearslip.car.CarWallpaper.hasPhoto(context, dark) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            app.seb3thehacker.gearslip.car.CarWallpaper.savePhoto(context, uri, dark)
        }
    }
    SettingsRow(
        stringResource(if (single) R.string.car_wallpaper_single else if (dark) R.string.car_wallpaper_dark else R.string.car_wallpaper_light),
        Modifier.clickable {
            pick.launch(
                androidx.activity.result.PickVisualMediaRequest(
                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly,
                ),
            )
        },
        subtitle = stringResource(if (chosen) R.string.car_wallpaper_chosen else R.string.car_wallpaper_none),
        trailing = if (chosen) {
            {
                androidx.compose.material3.TextButton(onClick = { app.seb3thehacker.gearslip.car.CarWallpaper.removePhoto(context, dark) }) {
                    Text(stringResource(R.string.car_wallpaper_remove))
                }
            }
        } else null,
    )
}

/** Passenger unlock, which asks the driver to accept a warning before it turns on. */
@Composable
private fun PassengerUnlockToggle() {
    val on by CarSettings.passengerUnlock.collectAsState()
    var warning by remember { mutableStateOf(false) }
    Toggle(
        stringResource(R.string.car_passenger_unlock),
        on,
        { want -> if (want) warning = true else CarSettings.setPassengerUnlock(false) },
        note = stringResource(R.string.car_passenger_unlock_typing),
    )
    if (warning) {
        AlertDialog(
            onDismissRequest = { warning = false },
            title = { Text(stringResource(R.string.passenger_unlock_warning_title)) },
            text = { Text(stringResource(R.string.passenger_unlock_warning_body)) },
            confirmButton = {
                TextButton(onClick = {
                    CarSettings.setPassengerUnlock(true)
                    warning = false
                }) { Text(stringResource(R.string.passenger_unlock_warning_confirm)) }
            },
            dismissButton = { TextButton(onClick = { warning = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

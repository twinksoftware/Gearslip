package app.seb3thehacker.gearslip.car

import androidx.compose.ui.res.stringResource
import app.seb3thehacker.gearslip.R

import app.seb3thehacker.gearslip.car.theme.DarkStyle
import app.seb3thehacker.gearslip.car.theme.*
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.car.theme.GsColors
import app.seb3thehacker.gearslip.car.theme.GsIconBox
import app.seb3thehacker.gearslip.car.theme.GsThemes
import app.seb3thehacker.gearslip.AppSettings

/**
 * Settings that make sense while sitting in the car. The web page URL is edited here, with the
 * car's own on-screen keyboard ([CarKeyboard]); certificate management still needs a real
 * keyboard and file picker, so it stays on the phone's Settings screen.
 */
@Composable
fun CarSettingsScreen() {
    val scale by CarSettings.scale.collectAsState()
    val open by CarSettings.openOnConnect.collectAsState()
    val launcher by LauncherMode.active.collectAsState()
    val night by CarSettings.nightMode.collectAsState()
    val doNotDisturb by CarSettings.doNotDisturb.collectAsState()
    val hideMessageText by CarSettings.hideMessageText.collectAsState()
    val autoSendReplies by CarSettings.autoSendReplies.collectAsState()
    val units by CarSettings.units.collectAsState()
    val navBar by CarSettings.navBarMode.collectAsState()
    val navBarPosition by CarSettings.navBarPosition.collectAsState()
    val navBarSize by CarSettings.navBarSize.collectAsState()
    val screenSize by CarSettings.screenSize.collectAsState()
    val screenFit by CarSettings.screenFit.collectAsState()
    val whatsNew by CarSettings.whatsNewAfterUpdates.collectAsState()
    val pipeAudio by CarSettings.pipeAudio.collectAsState()
    val shizukuAudio by CarSettings.shizukuAudio.collectAsState()
    val speakDirections by CarSettings.speakDirections.collectAsState()
    val turnGlow by CarSettings.turnGlow.collectAsState()
    val turnChime by CarSettings.turnChime.collectAsState()
    val experimental by CarSettings.experimentalFeaturesEnabled.collectAsState()
    val directionsOverMusic by CarSettings.directionsOverMusic.collectAsState()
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
    val clusterVideo by CarSettings.clusterVideoEnabled.collectAsState()
    val display by CarEnvironment.display.collectAsState()
    val vehicle by CarEnvironment.vehicle.collectAsState()
    val context = LocalContext.current

    // A rail of the groups down the left, and the chosen group's settings beside it: five short
    // lists instead of one long scroll.
    var chosen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    androidx.compose.runtime.LaunchedEffect(chosen) { listState.scrollToItem(0) }
    Row(Modifier.fillMaxSize().padding(start = 16.dp, top = 12.dp)) {
    SettingsRail(listOf(stringResource(R.string.car_group_screen), stringResource(R.string.car_group_nav_bar), stringResource(R.string.carset_sound_player), stringResource(R.string.notif_title), stringResource(R.string.car_group_more)), chosen) { chosen = it }
        LazyColumn(
            Modifier.weight(1f).fillMaxHeight(),
            state = listState,
            // Built as it scrolls into view rather than all at once: every row here is a set of
            // buttons, and building the whole screen made opening Settings visibly slow.
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            when (chosen) {
                0 -> {
                    item { Group(stringResource(R.string.car_group_screen)) }
                    item {
                        ChoiceRow(
                            stringResource(R.string.car_app_theme),
                            listOf(AppTheme.PHONE to stringResource(R.string.choice_theme_phone), AppTheme.AUTO to stringResource(R.string.choice_auto), AppTheme.LIGHT to stringResource(R.string.choice_theme_light), AppTheme.DARK to stringResource(R.string.choice_theme_dark)),
                            theme,
                        ) { CarSettings.setAppTheme(it) }
                    }
                    if (theme != AppTheme.LIGHT) item {
                        ChoiceRow(
                            stringResource(R.string.car_dark_mode),
                            listOf(
                                DarkStyle.BLACK to stringResource(R.string.choice_dark_black),
                                DarkStyle.BLACK_COLOUR to stringResource(R.string.choice_dark_black_colour),
                                DarkStyle.DEEP_COLOUR to stringResource(R.string.choice_dark_deep_colour),
                                DarkStyle.GREY to stringResource(R.string.choice_dark_grey),
                            ),
                            darkStyle,
                        ) { CarSettings.setDarkStyle(it) }
                    }
                    item {
                        ChoiceRow(
                            stringResource(R.string.car_buttons),
                            GsThemes.builtIn.map { it.id to it.name },
                            uiTheme,
                        ) { CarSettings.setUiTheme(it) }
                    }
                    item {
                        SwitchRow(stringResource(R.string.car_app_colors), stringResource(R.string.car_app_colors_note), appColors) { CarSettings.setAppColors(it) }
                    }
                    item {
                        SwitchRow(stringResource(R.string.car_see_through), stringResource(R.string.car_see_through_note), seeThrough) { CarSettings.setSeeThrough(it) }
                    }
                    item {
                        ChoiceRow(
                            stringResource(R.string.car_size),
                            listOf(0.65f to stringResource(R.string.choice_size_xsmall), 0.8f to stringResource(R.string.choice_size_small), 1f to stringResource(R.string.choice_size_normal), 1.25f to stringResource(R.string.choice_size_large), 1.5f to stringResource(R.string.choice_size_xlarge)),
                            scale,
                        ) { CarSettings.setScale(it) }
                    }
                    item {
                        ChoiceRow(
                            stringResource(R.string.car_map_day_night),
                            listOf(NightMode.AUTO to stringResource(R.string.choice_auto), NightMode.DAY to stringResource(R.string.choice_night_day), NightMode.NIGHT to stringResource(R.string.choice_night_night)),
                            night,
                        ) { CarSettings.setNightMode(it) }
                    }
                    item {
                        ChoiceRow(
                            stringResource(R.string.car_units),
                            listOf(Units.AUTO to stringResource(R.string.choice_auto), Units.IMPERIAL to stringResource(R.string.carset_imperial), Units.UK to stringResource(R.string.carset_uk), Units.METRIC to stringResource(R.string.carset_metric)),
                            units,
                        ) { CarSettings.setUnits(it) }
                    }
                    // Fixes for a head unit that gets its own screen wrong (issue #12), together
                    // and last, since most cars never need them.
                    item { SubGroup(stringResource(R.string.carset_advanced)) }
                    item {
                        ChoiceRow(
                            stringResource(R.string.carset_screen_size),
                            listOf<ScreenSize?>(null).plus(SCREEN_PRESETS).plus(screenSize).distinct()
                                .map { it to (it?.toString() ?: stringResource(R.string.screen_from_car)) },
                            screenSize,
                        ) { CarSettings.setScreenSize(it) }
                    }
                    if (screenSize != null) item {
                        ChoiceRow(
                            stringResource(R.string.carset_fit),
                            listOf(ScreenFit.CROP to stringResource(R.string.screen_crop), ScreenFit.SQUASH to stringResource(R.string.screen_squash)),
                            screenFit,
                        ) { CarSettings.setScreenFit(it) }
                    }
                    item { ScreenFit(vehicle) }
                }
                1 -> {
                    item { Group(stringResource(R.string.car_group_nav_bar)) }
                    item {
                        ChoiceRow(
                            stringResource(R.string.car_nav_bar),
                            listOf(
                                NavBarMode.SHOW to stringResource(R.string.choice_nav_show),
                                NavBarMode.HIDE_NAVIGATING to stringResource(R.string.choice_nav_hide_navigating),
                                NavBarMode.HIDE to stringResource(R.string.choice_nav_hide),
                            ),
                            navBar,
                        ) { CarSettings.setNavBarMode(it) }
                    }
                    item {
                        ChoiceRow(
                            stringResource(R.string.car_nav_bar_position),
                            listOf(
                                NavBarPosition.BOTTOM to stringResource(R.string.choice_nav_bottom),
                                NavBarPosition.LEFT to stringResource(R.string.car_left),
                                NavBarPosition.RIGHT to stringResource(R.string.car_right),
                            ),
                            navBarPosition,
                        ) { CarSettings.setNavBarPosition(it) }
                    }
                    if (navBarPosition != NavBarPosition.BOTTOM) item { Note(stringResource(R.string.car_nav_bar_position_note)) }
                    item {
                        ChoiceRow(
                            stringResource(R.string.car_nav_bar_size),
                            listOf(CarSettings.SIZE_AS_SCREEN to stringResource(R.string.choice_size_same), 0.65f to stringResource(R.string.choice_size_xsmall), 0.8f to stringResource(R.string.choice_size_small), 1f to stringResource(R.string.choice_size_normal), 1.25f to stringResource(R.string.choice_size_large), 1.5f to stringResource(R.string.choice_size_xlarge)),
                            navBarSize,
                        ) { CarSettings.setNavBarSize(it) }
                    }
                    item {
                        SwitchRow(stringResource(R.string.car_nav_mic), stringResource(R.string.car_nav_mic_note), navMic) { CarSettings.setNavMic(it) }
                    }
                }
                2 -> {
                    item { Group(stringResource(R.string.carset_sound_player)) }
                    item {
                        ChoiceRow(
                            stringResource(R.string.car_audio),
                            listOf(
                                CarSettings.AudioRoute.BLUETOOTH to stringResource(R.string.guide_audio_bluetooth),
                                CarSettings.AudioRoute.GEARSLIP to stringResource(R.string.guide_audio_usb),
                                CarSettings.AudioRoute.SHIZUKU to stringResource(R.string.audio_shizuku),
                            ),
                            CarSettings.audioRoute(pipeAudio, shizukuAudio),
                        ) { CarSettings.setAudioRoute(it) }
                    }
                    item { Note(stringResource(R.string.carset_audio_note)) }
                    item { SubGroup(stringResource(R.string.carset_player)) }
                    item {
                        SwitchRow(stringResource(R.string.car_autoplay), stringResource(R.string.car_autoplay_note), autoplay) { CarSettings.setAutoplay(it) }
                    }
                    // A side bar holds no player.
                    if (navBarPosition == NavBarPosition.BOTTOM) {
                        item {
                            ChoiceRow(
                                stringResource(R.string.car_player_nav_bar),
                                listOf(false to stringResource(R.string.car_skip_buttons), true to stringResource(R.string.car_song_title)),
                                playerTitle,
                            ) { CarSettings.setPlayerTitle(it) }
                        }
                    }
                    item {
                        ChoiceRow(
                            stringResource(R.string.car_player_beside_map),
                            listOf(false to stringResource(R.string.car_right), true to stringResource(R.string.car_left)),
                            playerLeft,
                        ) { CarSettings.setPlayerLeft(it) }
                    }
                    item { Note(stringResource(R.string.car_player_beside_map_note)) }
                    item { SubGroup(stringResource(R.string.carset_directions)) }
                    item {
                        SwitchRow(stringResource(R.string.car_spoken_directions), stringResource(R.string.carset_directions_note), speakDirections) { CarSettings.setSpeakDirections(it) }
                    }
                    if (speakDirections) item {
                        SwitchRow(stringResource(R.string.car_directions_over_music), stringResource(R.string.car_directions_over_music_note), directionsOverMusic) { CarSettings.setDirectionsOverMusic(it) }
                    }
                    // Turn cues are experimental: they show here only once the phone turned those on.
                    if (experimental) item {
                        SwitchRow(stringResource(R.string.car_turn_chime), stringResource(R.string.car_turn_chime_note), turnChime) { CarSettings.setTurnChime(it) }
                    }
                    if (experimental) item {
                        SwitchRow(stringResource(R.string.car_turn_glow), stringResource(R.string.car_turn_glow_note), turnGlow) { CarSettings.setTurnGlow(it) }
                    }
                }
                3 -> {
                    item { Group(stringResource(R.string.notif_title)) }
                    item {
                        SwitchRow(stringResource(R.string.notif_dnd), stringResource(R.string.notif_dnd_note), doNotDisturb) { CarSettings.setDoNotDisturb(it) }
                    }
                    item {
                        SwitchRow(stringResource(R.string.car_hide_message_text), stringResource(R.string.car_hide_message_text_note), hideMessageText) { CarSettings.setHideMessageText(it) }
                    }
                    item {
                        SwitchRow(stringResource(R.string.car_auto_send), stringResource(R.string.car_auto_send_note), autoSendReplies) { CarSettings.setAutoSendReplies(it) }
                    }
                    item { SubGroup(stringResource(R.string.car_group_warnings)) }
                    if (!pipeAudio) item {
                        SwitchRow(stringResource(R.string.car_warn_bluetooth), null, bluetoothWarning) { CarSettings.setBluetoothWarning(it) }
                    }
                    item {
                        SwitchRow(stringResource(R.string.car_warn_location), null, locationWarning) { CarSettings.setLocationWarning(it) }
                    }
                }
                else -> {
                    // Set-up settings (speech, the browser's start page, experimental features)
                    // stay on the phone: they're set once, parked, not glanced at while driving.
                    item { Group(stringResource(R.string.car_group_more)) }
                    item {
                        ChoiceRow(
                            stringResource(R.string.car_open_on_connect),
                            listOf(CarSettings.HOME to stringResource(R.string.choice_open_home)) + CarApps.shown(launcher, LauncherMode.canCall(context)).map { it.id to stringResource(it.labelRes) },
                            open,
                        ) { CarSettings.setOpenOnConnect(it) }
                    }
                    item {
                        SwitchRow(stringResource(R.string.car_cluster_video), stringResource(R.string.car_cluster_video_note), clusterVideo) { CarSettings.setClusterVideoEnabled(it) }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SwitchRow(
                                stringResource(R.string.carset_whats_new_after),
                                stringResource(R.string.carset_whats_new_after_sub),
                                whatsNew,
                            ) { CarSettings.setWhatsNewAfterUpdates(it) }
                            GsButton(onClick = CarSettings::openWhatsNew, tone = GsTone.Tonal, modifier = Modifier.height(56.dp)) {
                                Text(stringResource(R.string.settings_whats_new), style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SubGroup(stringResource(R.string.settings_connection))
                            // The certificate is managed on the phone, which shows it in full.
                            val none = stringResource(R.string.status_idle)
                            Info(stringResource(R.string.carset_phone), "${Build.MANUFACTURER} ${Build.MODEL}")
                            Info(stringResource(R.string.carset_vehicle), vehicle.ifEmpty { none })
                            Info(stringResource(R.string.carset_video), display.ifEmpty { none })
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SubGroup(stringResource(R.string.settings_about))
                            Info(stringResource(R.string.carset_version), app.seb3thehacker.gearslip.BuildConfig.VERSION_NAME)
                            Info(stringResource(R.string.carset_build), app.seb3thehacker.gearslip.BuildConfig.VERSION_CODE.toString())
                        }
                    }
                }
            }
            // The phone app has more: connection, which apps show, the browser, the certificate.
            item { Note(stringResource(R.string.carset_more_on_phone)) }
        }
    }
}

/** A heading inside a group, for a few settings that belong together. */
@Composable
private fun SubGroup(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

/** What a setting above it does, in a sentence or two. */
@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    // On a wide screen the name sits beside its choices, which halves how far there is to scroll.
    // Every row the same way, five choices too: Size alone dropped below its name, out of line
    // with the rows around it.
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 720.dp) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(0.3f))
                Box(Modifier.weight(0.7f)) { ChoiceButtons(options, selected, onSelect) }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                ChoiceButtons(options, selected, onSelect)
            }
        }
    }
}

/** The groups, with the chosen one lit: a card down the left of Settings. */
@Composable
private fun SettingsRail(groups: List<String>, chosen: Int, onChoose: (Int) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    Surface(
        Modifier.width(250.dp).padding(bottom = 12.dp).fillMaxHeight().gsPanelShadow(shape),
        shape = shape,
        color = scheme.surfaceContainer,
    ) {
        Column(
            Modifier.padding(10.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 14.dp, top = 6.dp, bottom = 10.dp),
            )
            groups.forEachIndexed { i, name ->
                val on = i == chosen
                GsIconBox(
                    onClick = { onChoose(i) },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = if (on) GsColors(scheme.primaryContainer, scheme.onPrimaryContainer)
                    else GsColors(Color.Transparent, scheme.onSurface),
                    latched = on,
                ) {
                    Text(
                        name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    )
                }
            }
        }
    }
}

/** A group of settings: a heading, so a long list reads as a few short ones. */
@Composable
private fun Group(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp),
    )
}

/** One row of buttons of the same width, or more rows of them when a label wouldn't fit its button. */
@Composable
private fun <T> ChoiceButtons(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val style = MaterialTheme.typography.titleMedium
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val perRow = remember(options, width, style, density) {
            // Measured in bold, as the chosen one is, so choosing another never moves the buttons.
            val bold = style.copy(fontWeight = FontWeight.Bold)
            fun fits(columns: Int): Boolean = with(density) {
                val room = (width - CHOICE_GAP.roundToPx() * (columns - 1)) / columns - CHOICE_PADDING.roundToPx() * 2
                room > 0 && options.all { (_, label) ->
                    val text = measurer.measure(label, bold, constraints = Constraints(maxWidth = room, maxHeight = CHOICE_HEIGHT.roundToPx()))
                    // Two lines at most, and no word broken in the middle.
                    text.lineCount <= 2 && !text.hasVisualOverflow && text.multiParagraph.intrinsics.minIntrinsicWidth <= room
                }
            }
            val most = (options.size downTo 2).firstOrNull(::fits) ?: 1
            // As even as the rows can be: eight choices read better as four and four than five and three.
            val rows = (options.size + most - 1) / most
            (options.size + rows - 1) / rows
        }
        Column(verticalArrangement = Arrangement.spacedBy(CHOICE_GAP)) {
            options.chunked(perRow).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CHOICE_GAP)) {
                    row.forEach { (value, label) -> ChoiceButton(label, value == selected, Modifier.weight(1f)) { onSelect(value) } }
                    // A short last row keeps its buttons as wide as the ones above.
                    repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private val CHOICE_GAP = 12.dp
private val CHOICE_HEIGHT = 64.dp
private val CHOICE_PADDING = 8.dp

@Composable
private fun ChoiceButton(label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    GsIconBox(
        onClick = onClick,
        modifier = modifier.height(CHOICE_HEIGHT),
        colors = if (on) GsColors(scheme.primaryContainer, scheme.onPrimaryContainer)
        else GsColors(scheme.surfaceContainerHigh, scheme.onSurface),
        latched = on,
    ) {
        // Centred however many lines it takes: "Black and colour" wrapped to the left.
        Text(
            label,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = CHOICE_PADDING),
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    description: String?,
    checked: Boolean,
    warning: Boolean = false,
    onCheckedChange: (Boolean) -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (description != null) Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (warning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            GsSwitch(checked, onCheckedChange)
        }
    }
}

@Composable
private fun Info(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 4.dp))
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * Nudges how much of the frame the UI keeps clear at the top and bottom, live, so a car's
 * display can be fitted from the driver's seat. Save writes it to this vehicle's profile.
 */
@Composable
private fun ScreenFit(vehicle: String) {
    val insets by CarEnvironment.insets.collectAsState()
    val context = LocalContext.current.applicationContext
    var saved by remember { mutableStateOf<String?>(null) }
    val known = vehicle.isNotEmpty() && vehicle != "Unknown vehicle"

    fun change(new: app.seb3thehacker.gearslip.Insets) {
        saved = null
        CarEnvironment.setInsets(new)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.carset_screen_fit), style = MaterialTheme.typography.titleMedium)
        Stepper(stringResource(R.string.carset_top), insets.top) { change(insets.copy(top = (insets.top + it).coerceAtLeast(0))) }
        Stepper(stringResource(R.string.carset_bottom), insets.bottom) { change(insets.copy(bottom = (insets.bottom + it).coerceAtLeast(0))) }
        Text(
            stringResource(R.string.carset_usable_height, 480 - insets.top - insets.bottom),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // With no car to name, a greyed-out button only said what couldn't be done.
        if (known) GsButton(
            onClick = {
                val ok = app.seb3thehacker.gearslip.VehicleProfiles.saveInsets(context, vehicle, insets)
                saved = if (ok) context.getString(R.string.carset_saved_to, vehicle) else context.getString(R.string.carset_save_failed)
            },
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { Text(stringResource(R.string.carset_save_vehicle)) }
        else Note(stringResource(R.string.carset_fit_needs_car))
        saved?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun Stepper(label: String, value: Int, onStep: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1.1f))
        StepButton("−5", Modifier.weight(1f)) { onStep(-5) }
        StepButton("−1", Modifier.weight(1f)) { onStep(-1) }
        Text(
            stringResource(R.string.carset_px, value),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1.3f),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        StepButton("+1", Modifier.weight(1f)) { onStep(1) }
        StepButton("+5", Modifier.weight(1f)) { onStep(5) }
    }
}

@Composable
private fun StepButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    GsIconBox(
        onClick = onClick,
        modifier = modifier.height(64.dp),
        colors = GsColors(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface),
        shape = MaterialTheme.shapes.large,
    ) {
        Text(text, style = MaterialTheme.typography.titleLarge)
    }
}

/** Common car screen sizes; Settings on the phone takes any other. */
private val SCREEN_PRESETS = listOf(
    ScreenSize(800, 480), ScreenSize(1024, 600), ScreenSize(1280, 480), ScreenSize(1280, 720),
    ScreenSize(1440, 540), ScreenSize(1920, 720), ScreenSize(1920, 1080),
)

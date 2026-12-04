package app.seb3thehacker.gearslip.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AccountBox
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.seb3thehacker.gearslip.car.CarSettings
import app.seb3thehacker.gearslip.car.CarWallpaper
import app.seb3thehacker.gearslip.call.Favourites
import app.seb3thehacker.gearslip.shizuku.ShizukuSetup
import app.seb3thehacker.gearslip.update.UpdateChecker
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The release intro: a short tour of what changed, played from a card on Home. It never runs on
 * its own. The card stays on Home until the driver hides it, and hiding lasts for this release.
 */
object Intro {
    private const val PREFS = "intro"
    private const val KEY_HIDDEN = "hidden_release"

    /** The release this intro is about. A later release with its own intro shows the card again. */
    const val release: String = "0.5"

    private val hiddenFlow = MutableStateFlow(false)
    val hidden: StateFlow<Boolean> = hiddenFlow

    fun init(context: Context) {
        hiddenFlow.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HIDDEN, null) == release
    }

    fun hide(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_HIDDEN, release).apply()
        hiddenFlow.value = true
    }
}

private enum class IntroStep { WELCOME, VOICE, WALLPAPER, SOUND, CALLS, UPDATES, DEV, DONE }

/**
 * A soft shadow along the bottom edge while the list can still scroll down, so it's clear there
 * is more below. Put it before `verticalScroll`, on the same [state].
 */
internal fun Modifier.moreBelow(state: androidx.compose.foundation.ScrollState): Modifier = composed {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    val shadow = Color.Black.copy(alpha = if (dark) .55f else .2f)
    val amount by androidx.compose.animation.core.animateFloatAsState(if (state.canScrollForward) 1f else 0f, label = "moreBelow")
    drawWithContent {
        drawContent()
        if (amount > 0f) {
            val h = 36.dp.toPx()
            drawRect(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(Color.Transparent, shadow.copy(alpha = shadow.alpha * amount)),
                    startY = size.height - h, endY = size.height,
                ),
                topLeft = Offset(0f, size.height - h), size = Size(size.width, h),
            )
        }
    }
}

private val Rise = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

/** Sizes and tones for one page; every size is a share of the screen's width, as in the mockup. */
private class Ui(
    val c: IntroColors, val width: Dp, val density: Density,
    val tone: Color, val onTone: Color, val card: Color,
) {
    fun cq(n: Float): Dp = width * (n / 100f)
    fun sp(n: Float): TextUnit = with(density) { cq(n).toSp() }
}

@Composable
fun IntroScreen(
    index: Int, onIndexChange: (Int) -> Unit, onDone: () -> Unit,
    onOpenCarGroup: (CarGroup) -> Unit, onOpenWhatsNew: () -> Unit,
) {
    val c = introColors()
    val m = MaterialTheme.colorScheme
    val steps = remember { IntroStep.entries.toList() }
    // Held by the caller, so a trip to Settings from a page comes back to that page.
    val step = steps[index.coerceIn(0, steps.lastIndex)]
    BackHandler { if (index > 0) onIndexChange(index - 1) else onDone() }

    // Page tones go round the phone's own container colours.
    val tones = listOf(c.primaryC to c.onPrimaryC, c.secondaryC to c.onSecondaryC, c.tertiaryC to c.onTertiaryC)
    val (tone, onTone) = tones[index % tones.size]

    BoxWithConstraints(Modifier.fillMaxSize().background(c.surface)) {
        val ui = Ui(c, maxWidth, LocalDensity.current, tone, onTone, m.surfaceVariant)
        with(ui) {
            Column(Modifier.fillMaxSize().padding(horizontal = cq(6f))) {
                Spacer(Modifier.height(cq(3f)))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Skip", color = c.primary, style = TextStyle(fontSize = sp(3.8f), fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.clip(CircleShape).clickable(onClick = onDone).padding(horizontal = cq(3.2f), vertical = cq(2.4f)),
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (step) {
                        IntroStep.WELCOME -> Welcome()
                        IntroStep.VOICE -> Page(step, null, "Voice", "Bring your own AI.",
                            "Ask the car anything. Gearslip runs its own commands and passes every other question to a chat model you host, such as Ollama.") {
                            VoiceCard { onOpenCarGroup(CarGroup.SOUND) }
                        }
                        IntroStep.WALLPAPER -> Page(step, Icons.Filled.AccountBox, "Wallpaper", "A wallpaper for your apps.",
                            "Pick a photo from your phone to sit behind the car's app grid.") { WallpaperCard() }
                        IntroStep.SOUND -> Page(step, Icons.Filled.PlayArrow, "Sound", "Pick how music reaches the car.",
                            "Each car remembers its own choice, so your car and a rental can differ.") { SoundCard() }
                        IntroStep.CALLS -> Page(step, Icons.Filled.Call, "Calls", "Your people, one tap away.",
                            "Up to eight favourites sit at the top of the car's Phone app. Calls also ring on the car when another app screens them.") { CallsCard() }
                        IntroStep.UPDATES -> Page(step, Icons.Filled.Lock, "Updates", "You decide when Gearslip updates.",
                            "Pick how you hear about new versions.") { UpdatesCard() }
                        IntroStep.DEV -> Page(step, null, "For developers", "Make an app for the car.",
                            "Add a small library, describe each screen, and Gearslip draws it in the car's own style.",
                            custom = { GearslipLogo(Modifier.size(cq(24f))) }) { DevCard() }
                        IntroStep.DONE -> Page(step, Icons.Filled.Check, "That's 0.5", "Thank you. Let's drive.",
                            "Gearslip has been downloaded 10,000 times. Everyone who tried it, reported a bug, or sent a trace from your car made it better. Everything you picked here can change later on Home.") { DoneCard(onOpenWhatsNew) }
                    }
                }
                Spacer(Modifier.height(cq(3f)))
                Dots(c, steps.size, index, ui::cq, Modifier.align(Alignment.CenterHorizontally))
                Spacer(Modifier.height(cq(2.4f)))
                Row(
                    Modifier.align(Alignment.CenterHorizontally),
                    horizontalArrangement = Arrangement.spacedBy(cq(2f)), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${index + 1} of ${steps.size}", color = c.onVariant, style = TextStyle(fontSize = sp(3.4f), fontWeight = FontWeight.SemiBold))
                }
                Spacer(Modifier.height(cq(3.4f)))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(cq(3f))) {
                    if (index > 0) {
                        Text(
                            "Back", color = c.primary, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            style = TextStyle(fontSize = sp(4.4f), fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.weight(1f).clip(CircleShape).border(BorderStroke(1.5.dp, c.outline), CircleShape)
                                .clickable { onIndexChange(index - 1) }.padding(vertical = cq(3.8f)),
                        )
                    }
                    Text(
                        if (index == steps.lastIndex) "Start" else "Next", color = c.onPrimary,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        style = TextStyle(fontSize = sp(4.4f), fontWeight = FontWeight.SemiBold),
                        modifier = Modifier.weight(1f).clip(CircleShape).background(c.primary)
                            .clickable { if (index < steps.lastIndex) onIndexChange(index + 1) else onDone() }
                            .padding(vertical = cq(3.8f)),
                    )
                }
                // Clear of the gesture bar or three-button nav bar, plus a little air.
                Spacer(Modifier.height(cq(5f)))
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                Spacer(Modifier.height(cq(4f)))
            }
        }
    }
}

@Composable
private fun Ui.Chip(text: String, bg: Color, fg: Color) {
    Text(
        text, color = fg, style = TextStyle(fontSize = sp(3f), fontWeight = FontWeight.Bold),
        modifier = Modifier.clip(RoundedCornerShape(cq(2.4f))).background(bg).padding(horizontal = cq(2.4f), vertical = cq(.6f)),
    )
}

/** One page: the badge and label, a headline, a line of words, and the real setting pinned at the bottom. */
@Composable
private fun Ui.Page(
    key: Any, icon: ImageVector?, label: String, title: String, body: String,
    custom: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val spin by rememberInfiniteTransition(label = "spin").animateFloat(
        0f, 360f, infiniteRepeatable(tween(18_000, easing = LinearEasing)), label = "spin",
    )
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().moreBelow(scroll).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(cq(3.2f))) {
        Row(Modifier.up(entrance(key, 0, 500), cq(5f)), horizontalArrangement = Arrangement.spacedBy(cq(3f)), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(cq(24f)).pop(entrance(key, 50, 800)), contentAlignment = Alignment.Center) {
                if (custom != null) custom() else {
                Cookie(tone, Modifier.fillMaxSize().graphicsLayer { rotationZ = spin })
                if (icon != null) Icon(icon, null, tint = onTone, modifier = Modifier.size(cq(11.5f)))
                else MicBadge()
                }
            }
            Text(label.uppercase(), color = c.onVariant, style = TextStyle(fontSize = sp(4.8f), fontWeight = FontWeight.Bold, letterSpacing = sp(.25f)))
        }
        Text(
            title, color = c.onSurface,
            style = TextStyle(fontSize = sp(9.4f), fontWeight = FontWeight.Black, letterSpacing = sp(-.3f), lineHeight = sp(9.6f)),
            modifier = Modifier.up(entrance(key, 120, 600), cq(5f)),
        )
        Text(
            body, color = c.onVariant, style = TextStyle(fontSize = sp(4f), lineHeight = sp(5.7f)),
            modifier = Modifier.up(entrance(key, 220, 600), cq(5f)),
        )
        Spacer(Modifier.height(cq(1f)))
        Column(
            Modifier.fillMaxWidth().up(entrance(key, 320, 600), cq(5f)).clip(RoundedCornerShape(cq(7f))).background(card).padding(cq(4.2f)),
            verticalArrangement = Arrangement.spacedBy(cq(3f)),
        ) {
            // Plain text in these cards (Shizuku's messages, say) follows the theme, not black.
            CompositionLocalProvider(LocalContentColor provides c.onVariant) { content() }
        }
        Spacer(Modifier.height(cq(2f)))
    }
}

@Composable
private fun Ui.MicBadge() = Box(Modifier.size(cq(12.5f))) { MicIcon(onTone) }

@Composable
private fun Ui.Label(title: String, note: String?, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(cq(3f)), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(cq(.5f))) {
            Text(title, color = c.onSurface, style = TextStyle(fontSize = sp(3.9f), fontWeight = FontWeight.Medium))
            if (note != null) Text(note, color = c.onVariant, style = TextStyle(fontSize = sp(3.15f), lineHeight = sp(4.3f)))
        }
        trailing?.invoke()
    }
}

@Composable
private fun Ui.SwitchRow(title: String, note: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    Label(title, note) { Switch(checked = on, onCheckedChange = onChange) }
}

/** A row of pills, one lit. */
@Composable
private fun <T> Ui.Pills(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(CircleShape).border(BorderStroke(1.dp, c.outline), CircleShape)) {
        options.forEach { (value, text) ->
            val on = value == selected
            Text(
                text, color = if (on) onTone else c.onSurface, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                style = TextStyle(fontSize = sp(3.4f), fontWeight = FontWeight.SemiBold),
                modifier = Modifier.weight(1f).background(if (on) tone else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { onSelect(value) }.padding(vertical = cq(2.2f)),
            )
        }
    }
}

@Composable
private fun Ui.Option(selected: Boolean, title: String, body: String, tag: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(cq(5f)))
            .background(if (selected) tone else c.surface)
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(cq(3f)),
        horizontalArrangement = Arrangement.spacedBy(cq(2f)), verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected, onClick = null, modifier = Modifier.padding(top = cq(.6f)))
        Column(verticalArrangement = Arrangement.spacedBy(cq(.6f))) {
            Row(horizontalArrangement = Arrangement.spacedBy(cq(2f)), verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = if (selected) onTone else c.onSurface, style = TextStyle(fontSize = sp(3.8f), fontWeight = FontWeight.Medium), modifier = Modifier.weight(1f, fill = false))
                if (tag != null) Chip(tag, if (selected) c.surface else tone, if (selected) c.onSurface else onTone)
            }
            Text(body, color = if (selected) onTone else c.onVariant, style = TextStyle(fontSize = sp(3.15f), lineHeight = sp(4.3f)))
        }
    }
}

@Composable
private fun Ui.Bubble(text: String, mine: Boolean, key: Any, delay: Int, extra: String? = null) {
    Box(Modifier.fillMaxWidth().up(entrance(key, delay, 450), cq(4f)), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.fillMaxWidth(.82f).clip(RoundedCornerShape(cq(4f))).background(if (mine) tone else c.surface).padding(horizontal = cq(3.2f), vertical = cq(2f)),
        ) {
            Text(text, color = if (mine) onTone else c.onSurface, style = TextStyle(fontSize = sp(3.4f), lineHeight = sp(4.5f)))
            if (extra != null) Text(extra, color = c.onVariant, style = TextStyle(fontSize = sp(2.7f)))
        }
    }
}

@Composable
private fun Ui.Rule() = Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline.copy(alpha = .35f)))

@Composable
private fun Ui.OutlineButton(text: String, onClick: () -> Unit) {
    Text(
        text, color = c.primary, style = TextStyle(fontSize = sp(3.4f), fontWeight = FontWeight.SemiBold),
        modifier = Modifier.clip(CircleShape).border(BorderStroke(1.dp, c.outline), CircleShape).clickable(onClick = onClick)
            .padding(horizontal = cq(3.6f), vertical = cq(1.8f)),
    )
}

@Composable
private fun Ui.VoiceCard(onSetUp: () -> Unit) {
    val speech by CarSettings.speechServer.collectAsState()
    val ai by CarSettings.aiServer.collectAsState()
    Bubble("“How long should I boil an egg?”", true, "voice", 400)
    Bubble("About ten minutes for hard-boiled.", false, "voice", 1100, extra = "Your server answered. Gearslip reads it aloud.")
    Rule()
    Label(
        "Hearing you", "Your phone turns speech into text. A server such as whisper.cpp can do it instead.",
    ) { Chip(if (speech.on) "Your server" else "Phone", tone, onTone) }
    Label(
        "Answering you", "A chat server such as Ollama. It gets only what you said, and nothing goes to us.",
    ) { Chip(if (ai.on) "On" else "Off", if (ai.on) tone else c.surface, if (ai.on) onTone else c.onVariant) }
    OutlineButton("Set up in Settings", onSetUp)
}

@Composable
private fun Ui.WallpaperCard() {
    val context = LocalContext.current
    remember(context) { CarWallpaper.init(context) }
    val mode by CarWallpaper.mode.collectAsState()
    val same by CarWallpaper.samePhoto.collectAsState()
    val version by CarWallpaper.photos.collectAsState()
    Label("Wallpaper", null) {}
    Pills(
        listOf(CarWallpaper.Mode.OFF to "Off", CarWallpaper.Mode.PHOTO to "Photo"),
        if (mode == CarWallpaper.Mode.PHOTO) mode else CarWallpaper.Mode.OFF,
    ) { CarWallpaper.setMode(context, it) }
    if (mode == CarWallpaper.Mode.PHOTO) {
        SwitchRow(
            "Different photo at night",
            if (same) "Turn this on to pick a second photo for when the car's screen is dark." else "The car switches photos with its light and dark mode.",
            !same,
        ) { CarWallpaper.setSamePhoto(context, !it) }
        PhotoPick(if (same) "Choose photo" else "Day photo", false, version)
        if (!same) PhotoPick("Night photo", true, version)
    } else {
        Text("The app grid keeps the car's plain background.", color = c.onVariant, style = TextStyle(fontSize = sp(3.15f)))
    }
}

@Composable
private fun Ui.PhotoPick(label: String, dark: Boolean, version: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val chosen = remember(version, dark) { CarWallpaper.hasPhoto(context, dark) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) { CarWallpaper.savePhoto(context, uri, dark) }
    }
    Label(label, if (chosen) "Picked" else "None picked yet") {
        OutlineButton(if (chosen) "Change" else "Pick") {
            pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }
}

@Composable
private fun Ui.SoundCard() {
    val pipe by CarSettings.pipeAudio.collectAsState()
    val shizuku by CarSettings.shizukuAudio.collectAsState()
    val route = CarSettings.audioRoute(pipe, shizuku)
    Column(verticalArrangement = Arrangement.spacedBy(cq(2f))) {
        Option(route == CarSettings.AudioRoute.BLUETOOTH, "Bluetooth", "Always works, and Android never asks.") { CarSettings.setAudioRoute(CarSettings.AudioRoute.BLUETOOTH) }
        Option(
            route == CarSettings.AudioRoute.GEARSLIP, "Through Gearslip",
            "Sound goes over the same cable or Wi-Fi as the picture. Android asks to share the screen each drive.",
        ) { CarSettings.setAudioRoute(CarSettings.AudioRoute.GEARSLIP) }
        Option(
            route == CarSettings.AudioRoute.SHIZUKU, "Through Gearslip with Shizuku",
            "No question each drive, and your map app's voice comes through too. The free Shizuku app has to be running.", tag = "Optional",
        ) {
            CarSettings.setAudioRoute(CarSettings.AudioRoute.SHIZUKU)
            // Ask Shizuku for its permission right here, then do the one-time steps, if it's running.
            ShizukuSetup.setUp()
        }
        if (route == CarSettings.AudioRoute.SHIZUKU) ShizukuGrantButton(required = true)
    }
}

@Composable
private fun Ui.CallsCard() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { Favourites.load(context) }
    val people by Favourites.list.collectAsState()
    // Android's own contact picker hands over only the one contact chosen, so no permission is asked.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        Favourites.addFromPicker(context, uri)
    }
    val add = {
        runCatching {
            pick.launch(android.content.Intent(android.content.Intent.ACTION_PICK, android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
        }
        Unit
    }
    val size = cq(11f)
    if (people.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(cq(2.4f))) {
            people.forEach { person ->
                Column(Modifier.width(size + cq(4f)), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(cq(.8f))) {
                    Box(Modifier.size(size).clip(CircleShape).background(tone), contentAlignment = Alignment.Center) {
                        Text(Favourites.initials(person.name), color = onTone, style = TextStyle(fontSize = sp(3.8f), fontWeight = FontWeight.Bold))
                    }
                    Text(
                        person.name.ifBlank { person.number }, color = c.onVariant, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = TextStyle(fontSize = sp(2.8f)),
                    )
                }
            }
        }
    }
    if (people.size < Favourites.MAX) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(cq(3f))).clickable(onClick = add),
            horizontalArrangement = Arrangement.spacedBy(cq(3f)), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(size).border(BorderStroke(1.5.dp, c.outline), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Add, "Add a favourite", tint = c.primary, modifier = Modifier.size(cq(5f)))
            }
            Label("Add a favourite", "You pick each number, so Gearslip never reads your contacts. ${Favourites.MAX - people.size} spots left.")
        }
    } else {
        Text("That's all eight. Change them later in the car settings.", color = c.onVariant, style = TextStyle(fontSize = sp(3.15f)))
    }
}

@Composable
private fun Ui.UpdatesCard() {
    val context = LocalContext.current
    var auto by remember { mutableStateOf(UpdateChecker.silentEnabled(context)) }
    // Installing by itself needs Android's "install unknown apps" switch for Gearslip, so choosing it opens that page.
    val askInstall = rememberInstallPermissionGate { allowed ->
        auto = allowed
        UpdateChecker.setSilentEnabled(context, allowed)
        UpdateChecker.setAutoCheckEnabled(context, true)
    }
    Column(verticalArrangement = Arrangement.spacedBy(cq(2f))) {
        Option(!auto, "Tell me first", "A notification says a new version is ready.") {
            auto = false; UpdateChecker.setSilentEnabled(context, false); UpdateChecker.setAutoCheckEnabled(context, true)
        }
        Option(auto, "Install automatically", "Three days after release, on Wi-Fi with no car connected.") { askInstall() }
    }
    Text(
        "Every update comes from Gearslip's GitHub releases and is checked before it installs.",
        color = c.onVariant, style = TextStyle(fontSize = sp(3.1f), lineHeight = sp(4.3f)),
    )
}

private const val GEAR_PATH = "M54 36.18 58.64 30.7 67.2 34.24 66.6 41.4 71.82 54 77.3 58.64 73.76 67.2 66.6 66.6 67.2 73.76 58.64 77.3 54 71.82 49.36 77.3 40.8 73.76 41.4 66.6 34.24 67.2 30.7 58.64 36.18 54 30.7 49.36 34.24 40.8 41.4 41.4 40.8 34.24 49.36 30.7ZM54 46.08A7.92 7.92 0 1 1 53.99 46.08Z"
private const val LOGO_GEAR_PATH = "M54 27 61.02 18.69 74 24.07 73.09 34.91 81 54 89.31 61.02 83.93 74 73.09 73.09 74 83.93 61.02 89.31 54 81 46.98 89.31 34 83.93 34.91 73.09 24.07 74 18.69 61.02 27 54 18.69 46.98 24.07 34 34.91 34.91 34 24.07 46.98 18.69Z"

/** The app icon: a dark disc, a grey gear, and the red slip. */
@Composable
private fun GearslipLogo(modifier: Modifier) {
    val gear = remember { PathParser().parsePathString(LOGO_GEAR_PATH).toPath() }
    Canvas(modifier) {
        val k = size.width / 108f
        drawCircle(Color(0xFF131415), 52f * k, Offset(54f * k, 54f * k))
        scale(k, k, Offset.Zero) {
            drawPath(gear, Color(0xFF8B9096))
            val slip = androidx.compose.ui.graphics.Path().apply {
                moveTo(91.29f, 33.84f); lineTo(101.43f, 37.78f); lineTo(100.58f, 51.8f); lineTo(90.03f, 54.47f); close()
            }
            drawPath(slip, Color(0xFF8C1F1F))
            drawCircle(Color(0xFF0C0C0D), 12f, Offset(54f, 54f))
        }
    }
}

/** The black Works with Gearslip badge, the same one apps put in their README. */
@Composable
private fun Ui.WideBadge() {
    val gear = remember { PathParser().parsePathString(GEAR_PATH).toPath().apply { fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd } }
    val w = cq(50f)
    Box(Modifier.width(w).height(w * 54f / 180f)) {
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / 180f
            drawRoundRect(Color.Black, Offset.Zero, size, androidx.compose.ui.geometry.CornerRadius(8f * k))
            drawRoundRect(
                Color(0xFFA6A6A6), Offset(.5f * k, .5f * k), Size(size.width - k, size.height - k),
                androidx.compose.ui.geometry.CornerRadius(7.5f * k), style = androidx.compose.ui.graphics.drawscope.Stroke(k),
            )
            translate(12f * k, 8.5f * k) {
                scale(.64f * k, .64f * k, Offset.Zero) {
                    translate(-29.5f, -25.5f) {
                        drawPath(gear, Color.White)
                        val slip = androidx.compose.ui.graphics.Path().apply {
                            moveTo(78.61f, 40.7f); lineTo(85.31f, 43.29f); lineTo(84.74f, 52.55f); lineTo(77.78f, 54.31f); close()
                        }
                        drawPath(slip, Color(0xFFC44545))
                    }
                }
            }
        }
        Text("WORKS WITH", color = Color.White, style = TextStyle(fontSize = sp(2.8f), fontWeight = FontWeight.Medium, letterSpacing = sp(.3f)),
            modifier = Modifier.offset(x = w * (58f / 180f), y = w * (9f / 180f)))
        Text("Gearslip", color = Color.White, style = TextStyle(fontSize = sp(6.6f), fontWeight = FontWeight.SemiBold),
            modifier = Modifier.offset(x = w * (57f / 180f), y = w * (17f / 180f)))
    }
}

/** The flat badge for a row of README shields, in the same black as the wide one. */
@Composable
private fun Ui.FlatBadge() {
    val gear = remember { PathParser().parsePathString(GEAR_PATH).toPath().apply { fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd } }
    val w = cq(44f)
    Box(Modifier.width(w).height(w * 20f / 140f).clip(RoundedCornerShape(w * 3f / 140f)), contentAlignment = Alignment.CenterStart) {
        Canvas(Modifier.fillMaxSize()) {
            val k = size.width / 140f
            drawRect(Color(0xFF131415), Offset.Zero, Size(85f * k, size.height))
            drawRect(Color(0xFF8C1F1F), Offset(85f * k, 0f), Size(55f * k, size.height))
            translate(5f * k, 3.5f * k) {
                scale(.228f * k, .228f * k, Offset.Zero) {
                    translate(-29.5f, -25.5f) { drawPath(gear, Color.White) }
                }
            }
        }
        Text("works with", color = Color.White, maxLines = 1, style = TextStyle(fontSize = sp(3f)), modifier = Modifier.padding(start = w * (21f / 140f)))
        Text("Gearslip", color = Color.White, maxLines = 1, style = TextStyle(fontSize = sp(3f)), modifier = Modifier.padding(start = w * (90f / 140f)))
    }
}

private val AGENT_PROMPT = """You are helping me build an Android app for the car screen of Gearslip.

Read these first:
- https://github.com/twinksoftware/gearslip/blob/main/docs/BUILDING_APPS.md (section "Gearslip apps")
- https://github.com/twinksoftware/gearslip-sdk (README)

Rules:
- Add the SDK from JitPack (com.github.twinksoftware:gearslip-sdk).
- Extend GearslipAppService and describe each screen as a list, grid, pane, or message. Show at most 12 rows.
- Use only the built-in icon names. Do not draw anything custom and do not send images. Gearslip does not support that yet.
- Declare the service in the manifest with the BIND_APP permission and version 1.
- Add the works_with meta-data to the application, and add the Works with Gearslip badge to the README.

Start by asking me what the app should do in the car, then build one screen and show me the code."""

@Composable
private fun Ui.DevCard() {
    val context = LocalContext.current
    var showPrompt by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    listOf(
        "Add the SDK" to "One line from JitPack: gearslip-sdk. Free to use in closed or open apps.",
        "Describe a screen" to "A list, a grid, a pane, or a message. Test it in the car preview.",
        "Add the badge" to "Two manifest lines and the badge below. Gearslip marks your app in its list.",
    ).forEachIndexed { i, (title, note) ->
        Row(Modifier.up(entrance("dev$i", 150 + i * 120, 450), cq(4f)), horizontalArrangement = Arrangement.spacedBy(cq(3f)), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(cq(6f)).clip(CircleShape).background(tone), contentAlignment = Alignment.Center) {
                Text("${i + 1}", color = onTone, style = TextStyle(fontSize = sp(3.3f), fontWeight = FontWeight.Bold))
            }
            Column(Modifier.weight(1f)) { Label(title, note) }
        }
    }
    WideBadge()
    Text("Wide, for a website or the top of your README.", color = c.onVariant, style = TextStyle(fontSize = sp(3f)))
    FlatBadge()
    Text("Flat, for a row of README badges.", color = c.onVariant, style = TextStyle(fontSize = sp(3f)))
    Rule()
    Label("Templates only, for now.", "Apps use these four templates. They can't draw their own pixels or send images yet.")
    OutlineButton(if (showPrompt) "Hide the prompt" else "Prompt for your AI agent") { showPrompt = !showPrompt }
    if (showPrompt) {
        Text(
            AGENT_PROMPT, color = c.onSurface,
            style = TextStyle(fontSize = sp(2.6f), lineHeight = sp(3.6f), fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth().height(cq(60f)).clip(RoundedCornerShape(cq(3f))).background(c.surface)
                .let { m -> val s = rememberScrollState(); m.moreBelow(s).verticalScroll(s) }.padding(cq(2.4f)),
        )
        OutlineButton(if (copied) "Copied" else "Copy prompt") {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Gearslip app prompt", AGENT_PROMPT))
            copied = true
        }
    }
}

@Composable
private fun Ui.ThanksCard() {
    Text(
        "10,000", color = c.primary,
        style = TextStyle(fontSize = sp(21f), fontWeight = FontWeight.Black, letterSpacing = sp(-1f)),
        modifier = Modifier.pop(entrance("thanks", 200, 800)),
    )
    Text("DOWNLOADS", color = c.onVariant, style = TextStyle(fontSize = sp(3.6f), fontWeight = FontWeight.Bold, letterSpacing = sp(.2f)))
    Row(horizontalArrangement = Arrangement.spacedBy(cq(1.6f))) {
        repeat(6) { i -> Box(Modifier.size(cq(4.4f)).pop(entrance("thanks$i", 500 + i * 90, 500)).clip(CircleShape).background(tone)) }
    }
}

@Composable
private fun Ui.DoneCard(onOpenWhatsNew: () -> Unit) {
    ThanksCard()
    Rule()
    // Padded inside the rounded clip, so the words and chip never touch the edge.
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(cq(3f))).clickable(onClick = onOpenWhatsNew).padding(horizontal = cq(2.4f), vertical = cq(2f))) {
        Label("What's new", "Every change in 0.5, and in each release before it.") { Chip("Open", tone, onTone) }
    }
}

// The welcome page: a big spinning cookie, a tilted ticker, the version, and a burst of confetti.

@Composable
private fun Ui.Welcome() {
    val key = IntroStep.WELCOME
    val spin by rememberInfiniteTransition(label = "spin").animateFloat(
        0f, 360f, infiniteRepeatable(tween(18_000, easing = LinearEasing)), label = "spin",
    )
    val scroll by rememberInfiniteTransition(label = "ticker").animateFloat(
        0f, 1f, infiniteRepeatable(tween(20_000, easing = LinearEasing)), label = "ticker",
    )
    val enter = entrance(key, 400, 800)
    Box(Modifier.fillMaxSize()) {
        Cookie(c.primaryC, Modifier.size(cq(118f)).offset(x = cq(28f), y = -cq(18f)).align(Alignment.TopEnd).graphicsLayer { rotationZ = spin; alpha = .9f })
        Box(
            Modifier.align(Alignment.TopCenter).padding(top = cq(18f)).fillMaxWidth()
                .graphicsLayer {
                    rotationZ = 3f; scaleX = 1.2f
                    val e = Rise.transform(enter)
                    alpha = e; translationX = (1 - e) * -cq(30f).toPx()
                }
                .background(c.secondaryC).padding(vertical = cq(2.6f)),
        ) {
            Text(
                "YOUR CAR, YOUR RULES ✦ OPEN SOURCE ✦ NO ACCOUNT ✦ ".repeat(4),
                color = c.onSecondaryC, maxLines = 1, softWrap = false,
                style = TextStyle(fontSize = sp(5f), fontWeight = FontWeight.ExtraBold),
                modifier = Modifier.wrapContentWidth(Alignment.Start, unbounded = true)
                    .graphicsLayer { translationX = -(size.width / 2f) * scroll },
            )
        }
        Column(Modifier.align(Alignment.CenterStart).padding(top = cq(30f))) {
            Text("Welcome to", color = c.onVariant, style = TextStyle(fontSize = sp(4.4f), fontWeight = FontWeight.SemiBold), modifier = Modifier.up(entrance(key, 100), cq(7f)))
            Text(
                Intro.release, color = c.primary,
                style = TextStyle(fontSize = sp(44f), fontWeight = FontWeight.Black, letterSpacing = sp(-2.4f), lineHeight = sp(38f)),
                modifier = Modifier.offset(x = -cq(1.5f)).pop(entrance(key, 250, 900)),
            )
            Text(
                "alpha", color = c.onTertiaryC,
                style = TextStyle(fontSize = sp(3.8f), fontWeight = FontWeight.Bold),
                modifier = Modifier.padding(top = cq(3f)).up(entrance(key, 700), cq(7f))
                    .clip(CircleShape).background(c.tertiaryC).padding(horizontal = cq(4f), vertical = cq(1.8f)),
            )
            Text(
                "A few pages on what's new, with the settings you might want to change. Skip whenever you like.",
                color = c.onVariant, style = TextStyle(fontSize = sp(4.1f), lineHeight = sp(5.8f)),
                modifier = Modifier.padding(top = cq(4f)).fillMaxWidth(.85f).up(entrance(key, 850), cq(5f)),
            )
        }
        Confetti(key, Modifier.fillMaxSize())
    }
}

/** Material shapes thrown once from behind the version number. */
@Composable
private fun Ui.Confetti(key: Any, modifier: Modifier) {
    val p = entrance(key, 450, 1300)
    val bits = remember {
        val r = Random(7)
        List(22) { i ->
            val a = i / 22f * 2 * PI.toFloat() + r.nextFloat() * .4f
            val d = 30f + r.nextFloat() * 45f
            Triple(Offset(cos(a) * d, sin(a) * d * 1.2f), r.nextInt(-270, 270).toFloat(), i)
        }
    }
    if (p <= 0f || p >= 1f) return
    val tones = listOf(c.primary, c.primaryC, c.tertiaryC, c.secondaryC)
    Canvas(modifier) {
        val unit = size.width / 100f
        val e = CubicBezierEasing(.15f, .7f, .3f, 1f).transform(p)
        val alpha = if (p < .7f) 1f else 1f - (p - .7f) / .3f
        val origin = Offset(size.width * .3f, size.height * .55f)
        bits.forEach { (d, spin, i) ->
            val at = origin + Offset(d.x * unit * e, d.y * unit * e)
            val s = 3.6f * unit * (.3f + .7f * e)
            rotate(spin * e, at) {
                val color = tones[i % 4].copy(alpha = alpha)
                when (i % 3) {
                    0 -> drawCircle(color, s / 2, at)
                    1 -> drawRoundRect(color, at - Offset(s / 2, s / 2), Size(s, s), androidx.compose.ui.geometry.CornerRadius(unit))
                    else -> drawRoundRect(color, at - Offset(s / 2, s / 4), Size(s, s / 2), androidx.compose.ui.geometry.CornerRadius(s / 4))
                }
            }
        }
    }
}

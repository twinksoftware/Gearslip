package app.seb3thehacker.gearslip.car

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import app.seb3thehacker.gearslip.R
import app.seb3thehacker.gearslip.car.theme.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import app.seb3thehacker.gearslip.AppSettings
import kotlinx.coroutines.launch
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import app.seb3thehacker.gearslip.host.KnownApps
import app.seb3thehacker.gearslip.host.CarAppCatalog
import app.seb3thehacker.gearslip.host.TemplateApp
import app.seb3thehacker.gearslip.media.MediaApp
import app.seb3thehacker.gearslip.media.MediaCatalog
import app.seb3thehacker.gearslip.notify.MessagingApp
import app.seb3thehacker.gearslip.notify.MessagingCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One tile on the launcher: either a phone app's own icon or a built-in glyph. */
private class Tile(
    val label: String,
    val icon: ImageBitmap? = null,
    val glyph: ImageVector? = null,
    /** Known not to work; drawn with a red X instead of being left off the launcher. */
    val broken: Boolean = false,
    val onLongClick: (() -> Unit)? = null,
    /** The entry's [Entry.componentId], for finding the app opened last. */
    val id: String? = null,
    val onClick: () -> Unit,
)

/** A launcher app's data, kept apart from [Tile] so it can be cached without capturing click state. */
internal class Entry(
    val label: String,
    val icon: ImageBitmap?,
    val template: TemplateApp? = null,
    val media: MediaApp? = null,
    val builtIn: BuiltInApp? = null,
    val messaging: MessagingApp? = null,
    /** An app that speaks the Gearslip app protocol rather than Android Auto's. */
    val gearslip: app.seb3thehacker.gearslip.host.GearslipAppInfo? = null,
    /** A phone app, opened through Shizuku. */
    val phoneApp: app.seb3thehacker.gearslip.mirror.PhoneApp? = null,
) {
    /** What a pin or a nav-bar shortcut remembers this entry as; null for nothing pinnable. */
    val componentId: String?
        get() = builtIn?.let { BUILT_IN_PREFIX + it.id }
            ?: messaging?.let { MESSAGING_PREFIX + it.packageName }
            ?: gearslip?.let { GEARSLIP_APP_PREFIX + it.component.flattenToString() }
            ?: phoneApp?.let { NATIVE_APP_PREFIX + it.packageName }
            ?: (template?.component ?: media?.component)?.flattenToString()

    val packageName: String?
        get() = template?.component?.packageName ?: media?.component?.packageName ?: messaging?.packageName
            ?: gearslip?.component?.packageName ?: phoneApp?.packageName
}

/** A phone app as an entry, for the pin menu and the nav bar; the launcher draws these itself. */
internal fun phoneEntry(app: app.seb3thehacker.gearslip.mirror.PhoneApp) = Entry(app.label, app.icon, phoneApp = app)

/** The phone app a pinned id names, if it is one and the phone's app list has it. */
internal fun phoneEntryFor(id: String): Entry? {
    if (!id.startsWith(NATIVE_APP_PREFIX)) return null
    val pkg = id.substringAfter(':')
    return app.seb3thehacker.gearslip.mirror.PhoneApps.cached()?.find { it.packageName == pkg }?.let { phoneEntry(it) }
}

/** A messaging app has no component of its own to open, so its pin carries the package instead. */
internal const val MESSAGING_PREFIX = "messages:"

/**
 * The installed car and media apps with their icons. Scanning the package manager and decoding
 * icons is slow, so [Prefetch] does it ahead of time and again at the start of each car session,
 * which is when new installs are picked up.
 */
internal object LauncherCache {
    /** Observed, not read once: the nav bar is drawn before the car session's rescan finishes,
     * and an app installed since the last scan has to show up there when it does. */
    private val flow = MutableStateFlow<List<Entry>?>(null)
    val state: StateFlow<List<Entry>?> = flow.asStateFlow()

    val entries: List<Entry>? get() = flow.value

    /** Returns the scan if there is one; [force] rescans. Synchronized so two callers share one scan. */
    @Synchronized
    fun load(context: Context, force: Boolean = false): List<Entry> {
        if (!force) entries?.let { return it }
        fun iconOf(pkg: String) = runCatching {
            context.packageManager.getApplicationIcon(pkg).toBitmap(128, 128).asImageBitmap()
        }.getOrNull()

        val carApps = CarAppCatalog.installed(context).associateBy { it.component.packageName }
        val mediaApps = MediaCatalog.installed(context).associateBy { it.component.packageName }
        val messagingApps = MessagingCatalog.installed(context).associateBy { it.packageName }

        // One decision per app over everything it offers a car - a car screen, a player, car
        // notifications - rather than a filter per kind that has to know about the others.
        val tiles = (carApps.keys + mediaApps.keys + messagingApps.keys).flatMap { pkg ->
            val icon by lazy { iconOf(pkg) }
            tilesFor(carApps[pkg], mediaApps[pkg], messagingApps[pkg], context.getString(R.string.media_browse)).map { tile ->
                when (tile) {
                    is AppTile.Screen -> Entry(tile.label, icon, template = tile.app)
                    is AppTile.Player -> Entry(tile.app.label, icon, media = tile.app)
                    is AppTile.Messages -> Entry(tile.app.label, icon, messaging = tile.app)
                }
            }
        }
        // Apps written for Gearslip itself: one tile per service, under the name it chose.
        val gearslipApps = app.seb3thehacker.gearslip.host.GearslipAppCatalog.installed(context).map { app ->
            val icon = app.icon?.let { runCatching { it.toBitmap(128, 128).asImageBitmap() }.getOrNull() }
            Entry(app.label, icon, gearslip = app)
        }
        CarSettings.hideOnFirstSight(tiles.mapNotNull { entry ->
            val pkg = (entry.template?.component ?: entry.media?.component)?.packageName ?: entry.messaging?.packageName
            entry.componentId?.takeIf { pkg != null && KnownApps.startsHidden(context, pkg, entry.messaging != null) }
        })
        return (tiles + gearslipApps).sortedBy { it.label.lowercase() }.also { flow.value = it }
    }
}

/** What one app gets on the launcher. */
private sealed interface AppTile {
    class Screen(val app: TemplateApp, val label: String) : AppTile
    class Player(val app: app.seb3thehacker.gearslip.media.MediaApp) : AppTile
    class Messages(val app: app.seb3thehacker.gearslip.notify.MessagingApp) : AppTile
}

/**
 * The tiles for one app, from what it offers.
 *
 * - A car screen that is something other than media or messaging (RF Sentinel's POI screen) is
 *   the app: its media service only makes sound, and its notifications are alerts, so it gets the
 *   one tile under its own name.
 * - A media app with both a car screen and a player (Spotify) gets both, the screen labelled
 *   "· Browse", since they really are different screens - unless the screen is known to refuse
 *   Gearslip while the player works, when the Browse tile would only report that.
 * - A messenger's own car screen (Google Messages) won't start under Gearslip, and Gearslip's
 *   Messages screen does the job, so it gets only that - and a messenger that is also a media
 *   app keeps only its player.
 */
private fun tilesFor(
    car: TemplateApp?,
    media: app.seb3thehacker.gearslip.media.MediaApp?,
    messaging: app.seb3thehacker.gearslip.notify.MessagingApp?,
    browse: String,
): List<AppTile> {
    if (car != null && !car.isMediaScreen && car.kind != "messaging") return listOf(AppTile.Screen(car, car.label))
    val pkg = car?.component?.packageName ?: media?.component?.packageName ?: messaging?.packageName ?: return emptyList()
    return buildList {
        val screenRefused = KnownApps.screenBroken(pkg) && KnownApps.playerWorks(pkg)
        val messengerScreen = messaging != null && (car?.kind == "messaging" || car?.kind == "app")
        if (car != null && !messengerScreen && !(media != null && screenRefused)) {
            add(AppTile.Screen(car, if (media != null) "${car.label} · $browse" else car.label))
        }
        if (media != null) add(AppTile.Player(media))
        else if (messaging != null) add(AppTile.Messages(messaging))
    }
}

/** Every app the launcher knows: Gearslip's own and the installed ones, rescans included. */
@Composable
internal fun rememberAllEntries(): List<Entry> {
    val context = LocalContext.current
    val installed by LauncherCache.state.collectAsState()
    val launcher by LauncherMode.active.collectAsState()
    LaunchedEffect(context) {
        if (LauncherCache.entries == null) withContext(Dispatchers.IO) { LauncherCache.load(context) }
    }
    return remember(installed, launcher) {
        BuiltInApps.entries(launcher, LauncherMode.canCall(context)) + installed.orEmpty()
    }
}

/** The launcher's groups, in the order they're laid out. */
private enum class AppGroup { PHONE, MAPS, MUSIC, MESSAGING, WEB, SCREEN_SHARING, OTHER, SETTINGS, EXIT }

private fun groupOf(entry: Entry, mediaPackages: Set<String>): AppGroup {
    entry.builtIn?.let {
        return when (it) {
            BuiltInApps.Phone -> AppGroup.PHONE
            BuiltInApps.Web -> AppGroup.WEB
            BuiltInApps.ScreenSharing -> AppGroup.SCREEN_SHARING
            BuiltInApps.Exit -> AppGroup.EXIT
            else -> AppGroup.SETTINGS
        }
    }
    if (entry.media != null) return AppGroup.MUSIC
    if (entry.messaging != null) return AppGroup.MESSAGING
    val app = entry.template ?: return AppGroup.OTHER
    // A media app's "· Browse" tile sits next to its player.
    if (app.component.packageName in mediaPackages) return AppGroup.MUSIC
    return when (app.kind) {
        "calling" -> AppGroup.PHONE
        "navigation", "poi", "parking", "charging" -> AppGroup.MAPS
        // Template-only media apps may have no legacy browser/player tile to identify them.
        "media" -> AppGroup.MUSIC
        "messaging" -> AppGroup.MESSAGING
        "settings" -> AppGroup.SETTINGS
        else -> AppGroup.OTHER
    }
}

/**
 * The launcher's tiles in the order they're drawn: grouped by [AppGroup], alphabetical inside a
 * group with Settings last of all, then with the driver's own moves from [custom] laid over it.
 * Moved apps only trade places among themselves, so an app installed later still lands in its group.
 * [hidden] leaves tiles out of the drawer only: a pinned app stays on the nav bar.
 */
internal fun launcherOrder(all: List<Entry>, showVehicleData: Boolean, custom: List<String>, hidden: Set<String>): List<Entry> {
    val shown = all.filter { (it.builtIn !== BuiltInApps.VehicleData || showVehicleData) && it.componentId !in hidden }
    val mediaPackages = shown.mapNotNull { it.media?.component?.packageName }.toSet()
    val grouped = shown.sortedWith(
        compareBy<Entry>({ groupOf(it, mediaPackages) }, { it.builtIn === BuiltInApps.Settings }, { it.label.lowercase() }),
    )
    if (custom.isEmpty()) return grouped
    val rank = custom.withIndex().associate { (i, id) -> id to i }
    fun Entry.rank() = componentId?.let { rank[it] }
    val moved = grouped.filter { it.rank() != null }.sortedBy { it.rank() }.iterator()
    return grouped.map { if (it.rank() != null) moved.next() else it }
}

/** An app by the id a pin or the running list knows it by, built-in or installed. */
internal fun findEntry(id: String): Entry? =
    BuiltInApps.everyEntry.find { it.componentId == id } ?: LauncherCache.entries?.find { it.componentId == id } ?: phoneEntryFor(id)

/** Rescans the car and media apps now, replacing the cached list; the launcher keeps showing the old one meanwhile. */
fun warmLauncherApps(context: Context) { LauncherCache.load(context, force = true) }

/**
 * Connects or opens [entry] - what tapping its tile does, shared with the nav bar's pinned
 * shortcuts and its open-app icon so there is exactly one place that knows how to launch either
 * kind of app.
 */
internal fun launchEntry(entry: Entry, navigator: CarNavigator, frame: CarEnvironment.Frame) {
    entry.builtIn?.let { it.open(navigator); return }
    entry.template?.let {
        if (it.isNavigation) {
            CarServices.connectNav(it, frame)
            navigator.home()
        } else {
            CarServices.connectBrowse(it, frame)
            navigator.browse(entry.label)
        }
    }
    entry.media?.let { CarServices.openMedia(it); navigator.media() }
    entry.messaging?.let { navigator.messages(it.packageName, it.label) }
    entry.componentId?.takeIf { entry.gearslip != null }?.let { navigator.open(it) }
    if (entry.phoneApp != null) entry.componentId?.let { navigator.open(it) }
}

/** The app launcher: every app as an icon grid, grouped Phone, Maps, Music, Messaging, Web, Screen sharing, Settings. */
@Composable
fun CarLauncher() {
    val context = LocalContext.current
    val resources = LocalResources.current
    val navigator = LocalCarNavigator.current
    val frame by CarEnvironment.frame.collectAsState()

    // Painted from the cache at once; scanned only if [Prefetch] has not got there first.
    val all = rememberAllEntries()
    val running = rememberRunningApps()
    val showVehicleData = rememberVehicleDataShown()

    fun tileOf(entry: Entry): Tile {
        val id = entry.componentId
        return Tile(
            entry.builtIn?.let { resources.getString(it.labelRes) } ?: entry.label, entry.icon, entry.builtIn?.glyph,
            broken = markedBroken(context, entry),
            onLongClick = id?.let { { navigator.showAppMenu(it) } },
            id = id,
        ) {
            id?.let { AppSettings.putString(context, KEY_LAST_APP, it) }
            openApp(entry, id?.let { running[it] }, navigator, frame)
        }
    }

    val appOrder by CarSettings.appOrder.collectAsState()
    val hidden by CarSettings.hiddenApps.collectAsState()
    // Built once per change, not on every recomposition: the broken-app check reads signatures.
    val tiles = remember(all, showVehicleData, appOrder, hidden, running, frame) {
        launcherOrder(all, showVehicleData, appOrder, hidden).map(::tileOf)
    }
    val shizukuReady = app.seb3thehacker.gearslip.shizuku.ShizukuSetup.state.collectAsState().value ==
        app.seb3thehacker.gearslip.shizuku.ShizukuSetup.State.READY
    val phoneApps = rememberPhoneApps(shizukuReady)
    // Each tile's colour comes from its icon. Read them all off the main thread now, so a tile
    // scrolling into view finds its colour waiting instead of sampling its icon mid-scroll.
    LaunchedEffect(all, phoneApps) {
        withContext(Dispatchers.Default) {
            all.forEach { AppBackdrop.of(it.icon) }
            phoneApps.forEach { AppBackdrop.of(it.icon) }
        }
    }

    // With the knob, the first move on this screen lands on the app opened last rather than on
    // the first button anywhere on screen (issue #74). After that the knob moves as usual, out to
    // the nav bar and back; nudging up or down already jumps a row.
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val lastFocus = remember { FocusRequester() }
    val lastId = remember { AppSettings.getString(context, KEY_LAST_APP, "") }
    val lastIndex = tiles.indexOfFirst { it.id == lastId }.coerceAtLeast(0)
    val focusIndex by rememberUpdatedState(lastIndex)
    DisposableEffect(Unit) {
        var used = false
        val taker = CarKeys.KnobTaker { event ->
            if (used || event == CarKeys.KnobEvent.Back || (event is CarKeys.KnobEvent.Key && !event.down)) {
                return@KnobTaker false
            }
            used = true
            scope.launch {
                gridState.scrollToItem(focusIndex)
                withFrameNanos { }
                runCatching { lastFocus.requestFocus() }
            }
            true
        }
        CarKeys.knobTaker = taker
        onDispose { if (CarKeys.knobTaker === taker) CarKeys.knobTaker = null }
    }

    // The phone apps' first letters, and the grid position each starts at, for the letter bar.
    val showLetters = shizukuReady && phoneApps.size >= LETTER_BAR_MIN
    val letters = remember(phoneApps, tiles.size) {
        val firstPhoneApp = tiles.size + 1 // after the tiles and the "Phone apps" heading
        val out = LinkedHashMap<Char, Int>()
        phoneApps.forEachIndexed { i, app -> out.getOrPut(letterOf(app.label)) { firstPhoneApp + i } }
        out
    }

    // The letter under the driver's finger on the letter bar: its apps stay bright, the rest dim.
    var railLetter by remember { mutableStateOf<Char?>(null) }

    Box(Modifier.fillMaxSize()) {
    AppsWallpaper()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 108.dp),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, top = 20.dp, bottom = 20.dp, end = if (showLetters) LETTER_BAR_WIDTH + 8.dp else 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(tiles, key = { i, tile -> "tile:$i:${tile.id ?: tile.label}" }, contentType = { _, _ -> "tile" }) { i, tile ->
            AppTile(tile, if (i == lastIndex) Modifier.focusRequester(lastFocus) else Modifier)
        }
        if (shizukuReady && phoneApps.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    stringResource(R.string.launcher_phone_apps),
                    Modifier.padding(top = 12.dp, start = 4.dp),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            items(phoneApps, key = { "native:" + it.packageName }, contentType = { "tile" }) { app ->
                val id = NATIVE_APP_PREFIX + app.packageName
                val dim = railLetter != null && letterOf(app.label) != railLetter
                AppTile(
                    Tile(app.label, app.icon, onLongClick = { navigator.showAppMenu(id) }, id = id) { navigator.open(id) },
                    Modifier.graphicsLayer { alpha = if (dim) DIMMED_ALPHA else 1f },
                )
            }
        }
    }
    if (showLetters) {
        LetterBar(
            letters.keys.toList(),
            Modifier.align(Alignment.CenterEnd).padding(vertical = 12.dp, horizontal = 4.dp),
            onActive = { railLetter = it },
        ) { letter -> letters[letter]?.let { scope.launch { gridState.scrollToItem(it) } } }
    }
    }
}

private const val LETTER_BAR_MIN = 20
private const val DIMMED_ALPHA = 0.25f
private val LETTER_BAR_WIDTH = 40.dp

/** The letter an app files under in the letter bar: A to Z, or # for anything else. */
private fun letterOf(label: String): Char {
    val c = label.trim().firstOrNull()?.uppercaseChar() ?: return '#'
    return if (c in 'A'..'Z') c else '#'
}

/**
 * A strip of letters down the right edge: tap one to jump to the phone apps starting with it, or
 * slide along it to run through them. The letter under the finger shows large beside the strip.
 */
@Composable
private fun LetterBar(
    letters: List<Char>,
    modifier: Modifier = Modifier,
    onActive: (Char?) -> Unit = {},
    onPick: (Char) -> Unit,
) {
    var active by remember { mutableStateOf<Char?>(null) }
    val report by rememberUpdatedState(onActive)
    LaunchedEffect(active) { report(active) }
    var height by remember { mutableIntStateOf(1) }
    val pick by rememberUpdatedState(onPick)
    val list by rememberUpdatedState(letters)
    fun at(y: Float): Char? {
        val l = list
        if (l.isEmpty()) return null
        return l[(y / height * l.size).toInt().coerceIn(0, l.lastIndex)]
    }
    fun choose(c: Char?) {
        if (c != null && c != active) pick(c)
        active = c
    }
    Box(modifier.fillMaxHeight()) {
        Column(
            Modifier
                .fillMaxHeight()
                .width(LETTER_BAR_WIDTH)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (CarSettings.seeThrough.collectAsState().value) 0.85f else 1f), RoundedCornerShape(LETTER_BAR_WIDTH / 2))
                .onSizeChanged { height = it.height.coerceAtLeast(1) }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        choose(at(down.position.y))
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            choose(at(change.position.y))
                        }
                        active = null
                    }
                }
                .padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            letters.forEach { c ->
                Text(
                    c.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (c == active) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (c == active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        active?.let { c ->
            Box(
                Modifier
                    .align(Alignment.Center)
                    .offset(x = -(LETTER_BAR_WIDTH + 48.dp))
                    .size(72.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(c.toString(), style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
    }
}

/**
 * Behind the Apps page's icons: the driver's photo for the car's light or dark mode, or the
 * weather outside, drawn live. Nothing when the setting is off. A photo gets a light veil in the
 * screen's own background colour, so section headings stay readable on a busy picture.
 */
@Composable
private fun AppsWallpaper() {
    val context = LocalContext.current
    remember(context) { CarWallpaper.apply { init(context) } }
    val mode by CarWallpaper.mode.collectAsState()
    val background = MaterialTheme.colorScheme.background
    val dark = background.luminance() < 0.5f
    when (mode) {
        CarWallpaper.Mode.OFF -> Unit
        CarWallpaper.Mode.PHOTO -> {
            val version by CarWallpaper.photos.collectAsState()
            val photo by androidx.compose.runtime.produceState<ImageBitmap?>(null, dark, version) {
                value = withContext(Dispatchers.IO) {
                    // One photo for both modes, or each mode's own, with the other standing in when only one exists.
                    CarWallpaper.shown(context, dark)?.let { android.graphics.BitmapFactory.decodeFile(it.path)?.asImageBitmap() }
                }
            }
            photo?.let {
                Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                Box(Modifier.fillMaxSize().background(background.copy(alpha = 0.3f)))
            }
        }
        CarWallpaper.Mode.DEMO -> {
            // Every scene by day, then by night, two seconds each, named in the corner.
            val steps = remember { listOf(true, false).flatMap { day -> SkyScene.entries.map { it to day } } }
            var step by remember { mutableStateOf(0) }
            LaunchedEffect(Unit) {
                while (true) {
                    kotlinx.coroutines.delay(2_000)
                    step = (step + 1) % steps.size
                }
            }
            val (scene, day) = steps[step]
            WeatherScene(scene, day, dark, Modifier.fillMaxSize())
            SkyIcon(codeOf(scene), day)
            Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.BottomStart) {
                Text(
                    "${scene.name.lowercase().replace('_', ' ')} · ${if (day) "day" else "night"} · ${if (dark) "dark" else "light"} mode",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        CarWallpaper.Mode.WEATHER -> {
            val weather by Weather.state.collectAsState()
            LaunchedEffect(Unit) { Weather.refresh(context) }
            val data = (weather as? WeatherState.Ready)?.data
            val hour = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
            val isDay = data?.isDay ?: (hour in 6..18)
            WeatherScene(
                scene = data?.let { skySceneOf(it.code) } ?: SkyScene.CLEAR,
                isDay = isDay,
                dark = dark,
                modifier = Modifier.fillMaxSize(),
            )
            data?.let { SkyIcon(it.code, isDay) }
        }
    }
}

/**
 * The conditions' animated icon, large, in the bottom corner: the grid fills from the top, so
 * that's the corner most often left clear.
 */
@Composable
private fun SkyIcon(code: Int, isDay: Boolean) {
    Box(Modifier.fillMaxSize().padding(bottom = 8.dp, end = 24.dp), contentAlignment = Alignment.BottomEnd) {
        WeatherIcon(code, isDay, size = 150.dp, animate = true)
    }
}

/**
 * Every phone app, for the launcher's Phone apps section (issue #124). Empty until Shizuku is
 * running and allowed, since only Shizuku can put them on the car screen.
 */
@Composable
private fun rememberPhoneApps(ready: Boolean): List<app.seb3thehacker.gearslip.mirror.PhoneApp> {
    val context = LocalContext.current
    val apps by androidx.compose.runtime.produceState(app.seb3thehacker.gearslip.mirror.PhoneApps.cached().orEmpty(), ready) {
        if (ready && value.isEmpty()) {
            value = withContext(Dispatchers.IO) {
                app.seb3thehacker.gearslip.mirror.PhoneApps.installed(context).also { app.seb3thehacker.gearslip.mirror.PhoneApps.warm(context) }
            }
        }
    }
    return if (ready) apps else emptyList()
}

/** A red disc with a white X: marks a tile known not to work with Gearslip yet. */
/**
 * Whether [entry] gets the red X, in the car and in the phone's app list alike. Only apps that
 * don't work get one, and a patched copy that does (Waze through Morphe) never does, since
 * [KnownApps.isBroken] knows it by its signer. The X rates an app's own car screens; a messenger
 * shown on Gearslip's own Messages screen has none, so it gets one only when it's one of
 * Google's apps, which never work (Google Maps lists itself only as a messenger).
 */
internal fun markedBroken(context: android.content.Context, entry: Entry): Boolean {
    val pkg = entry.packageName ?: return false
    if (entry.messaging != null) return KnownApps.brokenAsMessenger(context, pkg)
    return KnownApps.isBroken(context, pkg) || (entry.template != null && KnownApps.screenBroken(pkg))
}

@Composable
internal fun BrokenBadge(size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).background(Color(0xFFD32F2F), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.launcher_broken), tint = Color.White, modifier = Modifier.size(size * 0.66f))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppTile(tile: Tile, modifier: Modifier = Modifier) {
    val shape = MaterialTheme.shapes.extraLarge
    // The whole tile wears the colour its icon is drawn on; the label flips to black or white to stay readable.
    val backdrop = rememberBackdrop(tile.icon)
    val tileColors = if (backdrop != null) GsColors(backdrop, if (backdrop.luminance() > 0.5f) Color.Black else Color.White)
    else GsColors(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
    // A long press opens the app's menu (pin, close) - the same gesture everywhere apps are
    // shown, here and on the nav bar. GsIconBox marks it in the theme's style.
    GsIconBox(
        onClick = tile.onClick,
        onLongClick = tile.onLongClick,
        holdOpen = tile.id != null && LocalCarNavigator.current.appMenu == tile.id,
        modifier = modifier.height(120.dp),
        colors = tileColors,
        shape = shape,
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box {
                    TileIcon(tile)
                    if (tile.broken) {
                        // Pinned to the icon's lower corner, ringed in the tile's colour so it
                        // reads as sitting on top of the icon.
                        BrokenBadge(
                            22.dp,
                            Modifier.align(Alignment.BottomEnd).offset(x = 6.dp, y = 4.dp)
                                .border(2.dp, tileColors.container, CircleShape),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                TileLabel(tile)
            }
        }
    }
}

@Composable
private fun TileIcon(tile: Tile) {
    when {
        tile.icon != null -> Image(tile.icon, contentDescription = null, modifier = Modifier.size(52.dp))
        tile.glyph != null -> Icon(tile.glyph, contentDescription = null, modifier = Modifier.size(52.dp))
    }
}

@Composable
private fun TileLabel(tile: Tile, maxLines: Int = 2, modifier: Modifier = Modifier) {
    Text(
        tile.label,
        modifier = modifier,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The app opened from the launcher last, where the knob starts on the Apps screen. */
private const val KEY_LAST_APP = "car_last_app"

package app.seb3thehacker.gearslip.car

import app.seb3thehacker.gearslip.BuildConfig
import app.seb3thehacker.gearslip.GearslipLog
import app.seb3thehacker.gearslip.car.theme.DarkStyle
import android.content.Context
import app.seb3thehacker.gearslip.AppSettings
import app.seb3thehacker.gearslip.audio.CarAudio
import app.seb3thehacker.gearslip.car.theme.GsTheme
import app.seb3thehacker.gearslip.car.theme.GsThemes
import app.seb3thehacker.gearslip.notify.CarNotifications
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class NightMode { AUTO, DAY, NIGHT }

/**
 * Distances, speeds and temperatures. [AUTO] goes by the phone's region. [UK] is the British
 * mix: miles and mph on the road, yards for the last stretch, but °C for the weather.
 */
enum class Units { AUTO, IMPERIAL, UK, METRIC }

/** What each kind of reading is shown in, once [Units.AUTO] has been settled. */
data class UnitSystem(
    /** Miles and mph rather than km and km/h. */
    val miles: Boolean,
    /** Short distances in yards rather than feet. Only means anything with [miles]. */
    val yards: Boolean,
    val fahrenheit: Boolean,
) {
    companion object {
        val METRIC = UnitSystem(miles = false, yards = false, fahrenheit = false)
        val US = UnitSystem(miles = true, yards = false, fahrenheit = true)
        val UK = UnitSystem(miles = true, yards = true, fahrenheit = false)

        /** Countries that still drive in miles with feet and °F. */
        private val US_REGIONS = setOf("US", "LR", "MM")

        /** The UK and the Crown Dependencies: miles and yards on the road signs, °C on the forecast. */
        private val UK_REGIONS = setOf("GB", "IM", "JE", "GG")

        /**
         * The units for a [country] (ISO 3166 code). [temperaturePref] is the locale's "mu"
         * extension ("celsius", "fahrenhe"), which Android 14's regional preferences set when
         * the user picks a temperature unit; it wins over the region's own habit.
         */
        fun forRegion(country: String, temperaturePref: String? = null): UnitSystem {
            val base = when (country.uppercase()) {
                in US_REGIONS -> US
                in UK_REGIONS -> UK
                else -> METRIC
            }
            return when (temperaturePref?.lowercase()) {
                "celsius", "kelvin" -> base.copy(fahrenheit = false)
                "fahrenhe" -> base.copy(fahrenheit = true)
                else -> base
            }
        }

        fun forLocale(locale: java.util.Locale): UnitSystem =
            forRegion(locale.country, runCatching { locale.getUnicodeLocaleType("mu") }.getOrNull())
    }
}

/** Where a new message shows: [NAV_BAR] turns the clock button into it, [CARD] floats a card top right. */

/** The car UI's own colours. Separate from [NightMode], which is about the light outside (the map). */
enum class AppTheme { PHONE, AUTO, LIGHT, DARK }

/** A screen's width and height in pixels, as someone typed it: "1280x480". */
data class ScreenSize(val width: Int, val height: Int) {
    override fun toString() = "${width}x$height"

    companion object {
        fun parse(text: String?): ScreenSize? {
            val parts = text?.lowercase()?.split('x', '×', ' ')?.filter { it.isNotBlank() } ?: return null
            if (parts.size != 2) return null
            val w = parts[0].trim().toIntOrNull() ?: return null
            val h = parts[1].trim().toIntOrNull() ?: return null
            return if (w in 100..8000 && h in 100..8000) ScreenSize(w, h) else null
        }
    }
}

/**
 * How a head unit puts our frame on a screen of another shape. [CROP] cuts the edges off, as
 * a car's own margins do; [SQUASH] shrinks the whole frame to fit, stretching everything.
 */
enum class ScreenFit { CROP, SQUASH }

/** What size the phone's car preview draws: the last car's, this device's whole screen, or one typed in. */
enum class PreviewSize { LAST_CAR, FILL, CUSTOM }

/**
 * How much the phone puts into the car's video. [LIGHT] caps it at 720p, 30 fps and a lower
 * bitrate, for a phone that runs hot or kills apps; [STANDARD] takes up to 1080p; [HIGH] takes
 * the biggest size the car offers and 60 fps over Wi-Fi too.
 */
enum class VideoQuality(val maxShortSide: Int) { LIGHT(720), STANDARD(1080), HIGH(2160) }

/**
 * How much of the picture's data budget the car gets, on top of the quality above. [AUTO] is the
 * usual rate; [HIGHER] and [HIGHEST] raise it by half and by double, for a dark or AMOLED map that
 * shows blocks. The encoder's own limit still applies, and a Wi-Fi link that can't keep up still
 * makes the rate back off.
 */
/**
 * What the car's screen speaks. [ANDROID_AUTO] works over a cable or Wi-Fi and needs a car
 * certificate. [CARPLAY] is wireless only and needs none, since the phone checks the car rather
 * than the other way round. CarPlay is a beta.
 */
enum class CarSystem { ANDROID_AUTO, CARPLAY }

enum class VideoBitrate(val share: Float) { AUTO(1f), HIGHER(1.5f), HIGHEST(2f) }

/**
 * How the car's taps map onto the screen. [AUTO] sends them as the car reports them, the way the
 * 2018 Uconnect needs, until one lands outside the picture, which shows the car is reporting in
 * its touch panel's own size; from then on they're scaled. [AS_SENT] and [SCALED] fix the choice.
 */
enum class TouchScale { AUTO, AS_SENT, SCALED }

/** When the nav bar gets out of the way: never, during a route, or whenever the map is up. */
enum class NavBarMode { SHOW, HIDE_NAVIGATING, HIDE }

/** Which edge of the car screen the nav bar runs along. */
enum class NavBarPosition { BOTTOM, LEFT, RIGHT }

/**
 * Settings changed from the car screen itself. Held as flows so the car UI reacts the moment a
 * button is tapped, and persisted through [AppSettings] so they survive the next connection.
 */
object CarSettings {

    private const val KEY_SCALE = "car_scale"
    private const val KEY_DENSITY = "car_density"
    private const val KEY_MAP_SIZE = "car_map_size"
    private const val KEY_OPEN = "car_open_on_connect"
    private const val KEY_NIGHT = "car_night_mode"
    private const val KEY_HIDE_MESSAGE_TEXT = "car_hide_message_text"
    private const val KEY_AUTO_SEND_REPLIES = "car_auto_send_replies"
    private const val KEY_DO_NOT_DISTURB = "car_do_not_disturb"
    private const val KEY_PIPE_AUDIO = "car_pipe_audio"
    private const val KEY_AUDIO_CARS = "car_audio_through_gearslip_cars"
    private const val KEY_CAR_ROUTES = "car_audio_route_per_car"
private const val KEY_SPEAK_DIRECTIONS = "car_speak_directions"
private const val KEY_TURN_GLOW = "car_turn_glow"
private const val KEY_TURN_CHIME = "car_turn_chime"
private const val KEY_DIRECTIONS_OVER_MUSIC = "car_directions_over_music"
private const val KEY_BLUETOOTH_WARNING = "car_bluetooth_warning"
private const val KEY_LOCATION_WARNING = "car_location_warning"
    private const val KEY_AUDIO_CHOICE_ASKED = "car_audio_choice_asked"
    private const val KEY_LAST_NAV = "car_last_nav"
    private const val KEY_LAST_MEDIA = "car_last_media"
    private const val KEY_AUTOPLAY = "car_autoplay"
    private const val KEY_PLAYER_TITLE = "car_player_title"
    private const val KEY_PLAYER_LEFT = "car_player_left"
    private const val KEY_NAV_MIC = "car_nav_mic"
private const val KEY_SEE_THROUGH = "car_see_through"
private const val KEY_APP_COLORS = "car_app_colors"
    private const val KEY_DEFAULT_HIDDEN = "car_default_hidden"
    private const val KEY_THEME = "car_app_theme"
    private const val KEY_UI_THEME = "car_ui_theme"
    private const val KEY_DARK_STYLE = "car_dark_style"
    private const val KEY_PINNED = "car_pinned_apps"
    private const val KEY_APP_ORDER = "car_app_order"
    private const val KEY_HIDDEN_APPS = "car_hidden_apps"
    private const val KEY_EXPERIMENTAL_FEATURES = "car_experimental_features"
    private const val KEY_SYSTEM_SPEECH = "car_system_speech"
    private const val KEY_CAR_SENSORS = "car_sensors_enabled"
    private const val KEY_PASSENGER_UNLOCK = "car_passenger_unlock"
    private const val KEY_LOCKED_PHONE_APPS = "car_locked_phone_apps"
    private const val KEY_ADAPTIVE_VIDEO = "adaptive_video_enabled"
private const val KEY_CLUSTER_VIDEO = "cluster_video_enabled"
    private const val KEY_DEBUG_BADGE = "debug_badge"
    private const val KEY_SEEN_SAFETY_WARNING = "car_seen_safety_warning"
    private const val KEY_UNITS = "car_units"
    private const val KEY_NAV_BAR = "car_nav_bar"
    private const val KEY_NAV_BAR_POSITION = "car_nav_bar_position"
    private const val KEY_NAV_BAR_SIZE = "car_nav_bar_size"
    private const val KEY_SCREEN_SIZE = "car_screen_size"
    private const val KEY_SCREEN_FIT = "car_screen_fit"
    private const val KEY_PREVIEW_SIZE = "preview_size"
    private const val KEY_PREVIEW_CUSTOM = "preview_custom_size"
    private const val KEY_VIDEO_QUALITY = "car_video_quality"
    private const val KEY_VIDEO_BITRATE = "car_video_bitrate"
    private const val KEY_CAR_SYSTEM = "car_system"
    private const val KEY_SHIZUKU_ONLY = "car_shizuku_only"
    private const val KEY_TOUCH_SCALE = "car_touch_scale"
    private const val KEY_SPEECH_SERVER = "speech_server_url"
    private const val KEY_SPEECH_SERVER_MODEL = "speech_server_model"
    private const val KEY_SPEECH_SERVER_KEY = "speech_server_key"
    private const val KEY_VOICE_ASSISTANT = "voice_assistant"
    private const val KEY_AI_SERVER = "ai_server_url"
    private const val KEY_AI_SERVER_MODEL = "ai_server_model"
    private const val KEY_AI_SERVER_KEY = "ai_server_key"
    private const val KEY_SHIZUKU_AUDIO = "car_shizuku_audio"
    private const val KEY_APP_COMMANDS = "car_app_commands"
    private const val KEY_WHATS_NEW = "car_whats_new_after_updates"
    private const val KEY_WHATS_NEW_SEEN = "car_whats_new_seen_code"

    /** How many shortcuts the nav bar makes room for; a driver reaching for one needs it to
     * still be on the bar, not off the edge of a long list. */
    const val MAX_PINNED = 3

    /** Id of the app to open on connect; [HOME] opens the launcher. */
    const val HOME = "home"

    private lateinit var app: Context

    private val scaleFlow = MutableStateFlow(1f)
    private val carDensityFlow = MutableStateFlow(DENSITY_FROM_CAR)
    private val mapSizeFlow = MutableStateFlow(MAP_SIZE_AUTO)
    private val openFlow = MutableStateFlow(HOME)
    private val nightFlow = MutableStateFlow(NightMode.AUTO)
    private val pipeAudioFlow = MutableStateFlow(true)
    private val speakDirectionsFlow = MutableStateFlow(true)
    // Turn cues are extras a driver turns on in the car's settings, so both start off.
    private val turnGlowFlow = MutableStateFlow(false)
    private val turnChimeFlow = MutableStateFlow(false)
    private val directionsOverMusicFlow = MutableStateFlow(false)
    private val bluetoothWarningFlow = MutableStateFlow(true)
    private val locationWarningFlow = MutableStateFlow(true)
    private val lastNavFlow = MutableStateFlow<String?>(null)
    private val lastMediaFlow = MutableStateFlow<String?>(null)
    private val autoplayFlow = MutableStateFlow(false)
    private val playerTitleFlow = MutableStateFlow(false)
    private val playerLeftFlow = MutableStateFlow(false)
    private val navMicFlow = MutableStateFlow(true)
    private val appColorsFlow = MutableStateFlow(true)
    private val seeThroughFlow = MutableStateFlow(true)
    private val themeFlow = MutableStateFlow(AppTheme.PHONE)
    val appTheme: StateFlow<AppTheme> = themeFlow
    private val darkStyleFlow = MutableStateFlow(DarkStyle.BLACK)

    /** How dark the car's dark mode goes; black until the driver picks another. */
    val darkStyle: StateFlow<DarkStyle> = darkStyleFlow
    private val uiThemeFlow = MutableStateFlow(GsThemes.default.id)

    /** Id of the [GsTheme] controls are drawn in; an unknown id falls back to the default. */
    val uiTheme: StateFlow<String> = uiThemeFlow
    private val pinnedFlow = MutableStateFlow<Set<String>>(emptySet())
    private val appOrderFlow = MutableStateFlow<List<String>>(emptyList())
    private val hiddenAppsFlow = MutableStateFlow<Set<String>>(emptySet())
    private val experimentalFeaturesFlow = MutableStateFlow(false)
    private val systemSpeechFlow = MutableStateFlow(false)
    private val carSensorsFlow = MutableStateFlow(false)
    private val passengerUnlockFlow = MutableStateFlow(false)
    private val lockedPhoneAppsFlow = MutableStateFlow(false)
    private val adaptiveVideoFlow = MutableStateFlow(true)
    private val clusterVideoFlow = MutableStateFlow(true)
    private val debugBadgeFlow = MutableStateFlow(true)
    private val seenSafetyWarningFlow = MutableStateFlow(false)
    private val unitsFlow = MutableStateFlow(Units.AUTO)

    val units: StateFlow<Units> = unitsFlow

    private val screenSizeFlow = MutableStateFlow<ScreenSize?>(null)
    private val screenFitFlow = MutableStateFlow(ScreenFit.CROP)
    private val previewSizeFlow = MutableStateFlow(PreviewSize.LAST_CAR)
    private val previewCustomFlow = MutableStateFlow<ScreenSize?>(null)

    /** The car screen's real size, when the head unit gets it wrong; null trusts the head unit. */
    val screenSize: StateFlow<ScreenSize?> = screenSizeFlow
    val screenFit: StateFlow<ScreenFit> = screenFitFlow
    val previewSize: StateFlow<PreviewSize> = previewSizeFlow
    val previewCustom: StateFlow<ScreenSize?> = previewCustomFlow

    /** Takes effect the next time the car connects: the video size is agreed at the start. */
    fun setScreenSize(size: ScreenSize?) {
        screenSizeFlow.value = size
        AppSettings.putString(app, KEY_SCREEN_SIZE, size?.toString().orEmpty())
    }

    fun setScreenFit(fit: ScreenFit) {
        screenFitFlow.value = fit
        AppSettings.putString(app, KEY_SCREEN_FIT, fit.name)
    }

    fun setPreviewSize(size: PreviewSize, custom: ScreenSize? = previewCustomFlow.value) {
        previewSizeFlow.value = size
        previewCustomFlow.value = custom
        AppSettings.putString(app, KEY_PREVIEW_SIZE, size.name)
        AppSettings.putString(app, KEY_PREVIEW_CUSTOM, custom?.toString().orEmpty())
    }

    private val videoQualityFlow = MutableStateFlow(VideoQuality.STANDARD)
    private val touchScaleFlow = MutableStateFlow(TouchScale.AUTO)

    /** Takes effect the next time the car connects: the video size is agreed at the start. */
    val videoQuality: StateFlow<VideoQuality> = videoQualityFlow
    val touchScale: StateFlow<TouchScale> = touchScaleFlow

    private val carSystemFlow = MutableStateFlow(CarSystem.ANDROID_AUTO)

    /** The driver's choice; see [CarSystem]. Use [carPlay] to ask whether CarPlay is in use. */
    val carSystem: StateFlow<CarSystem> = carSystemFlow

    /** CarPlay chosen. */
    val carPlay: Boolean
        get() = carSystemFlow.value == CarSystem.CARPLAY

    fun setCarSystem(system: CarSystem) {
        carSystemFlow.value = system
        AppSettings.putString(app, KEY_CAR_SYSTEM, system.name)
        AppSettings.applyGearslipEnabled(app)
    }

    private val videoBitrateFlow = MutableStateFlow(VideoBitrate.AUTO)

    /** Takes effect the next time the car connects, like [videoQuality]. */
    val videoBitrate: StateFlow<VideoBitrate> = videoBitrateFlow

    fun setVideoBitrate(bitrate: VideoBitrate) {
        videoBitrateFlow.value = bitrate
        AppSettings.putString(app, KEY_VIDEO_BITRATE, bitrate.name)
    }

    fun setVideoQuality(quality: VideoQuality) {
        videoQualityFlow.value = quality
        AppSettings.putString(app, KEY_VIDEO_QUALITY, quality.name)
    }

    fun setTouchScale(scale: TouchScale) {
        touchScaleFlow.value = scale
        AppSettings.putString(app, KEY_TOUCH_SCALE, scale.name)
    }

    /**
     * A speech-to-text server the driver runs themselves (whisper.cpp, faster-whisper, LocalAI and
     * the like all answer OpenAI's transcription call). Set, it replaces the on-device models, so
     * the phone loads none of them. Empty means off.
     */
    data class Server(val url: String, val model: String, val key: String) {
        val on: Boolean get() = url.isNotBlank()
    }

    private val speechServerFlow = MutableStateFlow(Server("", "", ""))
    private val aiServerFlow = MutableStateFlow(Server("", "", ""))
    val speechServer: StateFlow<Server> = speechServerFlow

    /**
     * A chat model the driver runs themselves (Ollama, llama.cpp, LocalAI, or any OpenAI-style
     * server). Asked only when a command isn't one Gearslip knows: it may answer, or turn what
     * was said into a command. Empty means off.
     */
    val aiServer: StateFlow<Server> = aiServerFlow

    fun setSpeechServer(server: Server) {
        speechServerFlow.value = server
        AppSettings.putString(app, KEY_SPEECH_SERVER, server.url.trim())
        AppSettings.putString(app, KEY_SPEECH_SERVER_MODEL, server.model.trim())
        AppSettings.putString(app, KEY_SPEECH_SERVER_KEY, server.key.trim())
    }

    fun setAiServer(server: Server) {
        aiServerFlow.value = server
        AppSettings.putString(app, KEY_AI_SERVER, server.url.trim())
        AppSettings.putString(app, KEY_AI_SERVER_MODEL, server.model.trim())
        AppSettings.putString(app, KEY_AI_SERVER_KEY, server.key.trim())
    }

    private val voiceAssistantFlow = MutableStateFlow<AssistantChoice>(AssistantChoice.None)

    /** Who gets the phrases Gearslip has no command for. */
    val voiceAssistant: StateFlow<AssistantChoice> = voiceAssistantFlow

    fun setVoiceAssistant(choice: AssistantChoice) {
        voiceAssistantFlow.value = choice
        AppSettings.putString(app, KEY_VOICE_ASSISTANT, choice.encode())
    }

    private val appCommandsFlow = MutableStateFlow(false)

    /** Other apps may send the assistant commands (see [AssistantLink]). Off until the driver allows it. */
    val appCommands: StateFlow<Boolean> = appCommandsFlow

    fun setAppCommands(on: Boolean) {
        appCommandsFlow.value = on
        AppSettings.putString(app, KEY_APP_COMMANDS, on.toString())
    }

    private val shizukuAudioFlow = MutableStateFlow(false)

    /**
     * With Shizuku running, music is recorded the way adb would (the phone's whole output), not
     * through Android's playback capture: no consent dialog, and apps that block capture, such as
     * Spotify, still reach the car.
     */
    val shizukuAudio: StateFlow<Boolean> = shizukuAudioFlow

    private val shizukuOnlyFlow = MutableStateFlow(false)

    /**
     * With Shizuku chosen, stay silent rather than fall back to sharing the screen when Shizuku
     * isn't ready or can't record. Without it, the screen-share prompt comes up instead.
     */
    val shizukuOnly: StateFlow<Boolean> = shizukuOnlyFlow

    fun setShizukuOnly(on: Boolean) {
        shizukuOnlyFlow.value = on
        AppSettings.putString(app, KEY_SHIZUKU_ONLY, on.toString())
    }

    fun setShizukuAudio(on: Boolean) {
        shizukuAudioFlow.value = on
        AppSettings.putString(app, KEY_SHIZUKU_AUDIO, on.toString())
    }

    /**
     * How music reaches the car, as the driver sees it: one choice of three, kept as the two
     * switches underneath ([pipeAudio] and [shizukuAudio]) so nothing that reads them changes.
     */
    enum class AudioRoute { BLUETOOTH, GEARSLIP, SHIZUKU }

    fun audioRoute(pipe: Boolean, shizuku: Boolean) = when {
        !pipe -> AudioRoute.BLUETOOTH
        shizuku -> AudioRoute.SHIZUKU
        else -> AudioRoute.GEARSLIP
    }

    fun setAudioRoute(route: AudioRoute) {
        applyRoute(route)
        // Chosen with a car connected: that car keeps this choice for next time.
        val key = currentCar
        if (key != null) {
            val routes = carRoutes() + (key to route.name)
            AppSettings.putString(app, KEY_CAR_ROUTES, routes.entries.joinToString(",") { "${it.key}=${it.value}" })
        } else if (carRoutes().isNotEmpty()) {
            // Chosen with no car: it's for every car. A choice a car saved on an earlier drive
            // would otherwise come back at connect, and Bluetooth picked at home went on sharing
            // the screen in the car.
            AppSettings.putString(app, KEY_CAR_ROUTES, "")
            GearslipLog.i("audio: ${route.name.lowercase()} chosen with no car connected - every car's own choice forgotten")
        }
    }

    private fun applyRoute(route: AudioRoute) {
        setShizukuAudio(route == AudioRoute.SHIZUKU)
        setPipeAudio(route != AudioRoute.BLUETOOTH)
    }

    /** The hashed key of the car connected now, for its remembered sound choice. Null with none, or no address. */
    private var currentCar: String? = null

    /** Each car's own sound choice, by [carKey]. */
    private fun carRoutes(): Map<String, String> =
        AppSettings.getString(app, KEY_CAR_ROUTES, "").split(",").mapNotNull {
            val (k, v) = it.split("=").takeIf { p -> p.size == 2 } ?: return@mapNotNull null
            k to v
        }.toMap()

    private val navBarFlow = MutableStateFlow(NavBarMode.SHOW)
    val navBarMode: StateFlow<NavBarMode> = navBarFlow

    fun setNavBarMode(mode: NavBarMode) {
        navBarFlow.value = mode
        AppSettings.putString(app, KEY_NAV_BAR, mode.name)
    }

    private val navBarPositionFlow = MutableStateFlow(NavBarPosition.BOTTOM)
    val navBarPosition: StateFlow<NavBarPosition> = navBarPositionFlow

    fun setNavBarPosition(position: NavBarPosition) {
        navBarPositionFlow.value = position
        AppSettings.putString(app, KEY_NAV_BAR_POSITION, position.name)
    }

    /** [navBarSize] when the bar follows the Size setting. */
    const val SIZE_AS_SCREEN = 0f
    private val navBarSizeFlow = MutableStateFlow(SIZE_AS_SCREEN)

    /** The nav bar's own size, in the same steps as [scale], for a bar bigger than the rest (#166). */
    val navBarSize: StateFlow<Float> = navBarSizeFlow

    fun setNavBarSize(size: Float) {
        navBarSizeFlow.value = size
        AppSettings.putString(app, KEY_NAV_BAR_SIZE, size.toString())
    }


    private val whatsNewFlow = MutableStateFlow(true)
    private val whatsNewSeenFlow = MutableStateFlow(0)
    private val whatsNewOpenFlow = MutableStateFlow(false)

    /** Whether the car screen shows what's new once after each update. */
    val whatsNewAfterUpdates: StateFlow<Boolean> = whatsNewFlow

    /** Version code whose notes the car screen last showed. */
    val whatsNewSeen: StateFlow<Int> = whatsNewSeenFlow

    /** Opened by hand from Settings, whatever the two above say. Not saved. */
    val whatsNewOpen: StateFlow<Boolean> = whatsNewOpenFlow

    fun setWhatsNewAfterUpdates(on: Boolean) {
        whatsNewFlow.value = on
        AppSettings.putString(app, KEY_WHATS_NEW, on.toString())
    }

    fun openWhatsNew() { whatsNewOpenFlow.value = true }

    /** Closes the notes and marks [versionCode]'s as read. */
    fun closeWhatsNew(versionCode: Int) {
        whatsNewOpenFlow.value = false
        whatsNewSeenFlow.value = versionCode
        AppSettings.putString(app, KEY_WHATS_NEW_SEEN, versionCode.toString())
    }



    /** The units to show things in; [Units.AUTO] follows the phone's region. */
    fun unitSystem(): UnitSystem = when (unitsFlow.value) {
        Units.IMPERIAL -> UnitSystem.US
        Units.UK -> UnitSystem.UK
        Units.METRIC -> UnitSystem.METRIC
        Units.AUTO -> UnitSystem.forLocale(java.util.Locale.getDefault())
    }

    fun setUnits(units: Units) {
        unitsFlow.value = units
        AppSettings.putString(app, KEY_UNITS, units.name)
        Weather.refresh(app, force = true)
    }

    /** Flattened component names of the apps long-pressed onto the nav bar as shortcuts. */
    val pinnedApps: StateFlow<Set<String>> = pinnedFlow

    /** The launcher's order once the driver has moved a tile; empty keeps the grouped default. */
    val appOrder: StateFlow<List<String>> = appOrderFlow

    /** The tiles left out of the car's app drawer, by [Entry.componentId]. */
    val hiddenApps: StateFlow<Set<String>> = hiddenAppsFlow

    /** Flattened component names of the map and media apps used last, brought back on connect. */
    val lastNav: StateFlow<String?> = lastNavFlow
    val lastMedia: StateFlow<String?> = lastMediaFlow

    /** Whether the media app starts playing by itself when the car connects. */
    val autoplay: StateFlow<Boolean> = autoplayFlow

    /**
     * The nav bar's player keeps the song title up, with play/pause and the dock button, instead of
     * settling to the skip buttons once a new song has announced itself.
     */
    val playerTitle: StateFlow<Boolean> = playerTitleFlow

    /** The home screen's player sits left of the map instead of right of it. */
    val playerLeft: StateFlow<Boolean> = playerLeftFlow

    /** The assistant's mic button in the nav bar. Off hides only the button: the car's voice key still works. */
    val navMic: StateFlow<Boolean> = navMicFlow

    /** Nav bar buttons, the Apps page and app screens wear the colour each app's icon is drawn on. */
    val appColors: StateFlow<Boolean> = appColorsFlow

    /** Cards over the map let it show faintly, and the map buttons fade. Off makes them solid. */
    val seeThrough: StateFlow<Boolean> = seeThroughFlow

    /** Lyrics from BetterLyrics and KuGou as well as LRCLIB; off sends song details to LRCLIB only. */

    val scale: StateFlow<Float> = scaleFlow

    /** [carDensity] when it leaves the choice to the car. */
    const val DENSITY_FROM_CAR = 0
    val DENSITIES = listOf(160, 180, 200, 220, 240)
    /** The range a typed-in density may take (issue #82): small enough for more on screen, big enough to read. */
    val CUSTOM_DENSITIES = 60..480

    /** An absolute DPI for the car UI and its apps; the video's resolution doesn't change with it. */
    val carDensity: StateFlow<Int> = carDensityFlow

    /** The density to draw at, for a car or preview that would otherwise use [carDpi]. */
    fun effectiveDensity(carDpi: Int) = carDensityFlow.value.takeIf { it != DENSITY_FROM_CAR } ?: carDpi

    /** [mapAppSize] when Gearslip picks: smaller on a short screen, as drawn elsewhere. */
    const val MAP_SIZE_AUTO = 0
    val MAP_SIZES = listOf(100, 90, 80, 70, 60)
    private const val MAP_MIN_HEIGHT_DP = 320

    /** How big map apps draw their own buttons and text: a percent of the car UI's density, or [MAP_SIZE_AUTO]. */
    val mapAppSize: StateFlow<Int> = mapSizeFlow

    /**
     * The density to lend a map app a [heightPx]-tall surface at, when the car UI draws at [dpi].
     * Automatic shrinks it only until the map is [MAP_MIN_HEIGHT_DP] tall, and no further than
     * the smallest size: a single-DIN SOOEMAKA left Google Maps 226dp, and its own buttons and
     * search bar filled most of it while Gearslip's nav bar looked right.
     */
    fun mapAppDensity(dpi: Int, heightPx: Int): Int {
        val percent = mapSizeFlow.value
        if (percent != MAP_SIZE_AUTO) return dpi * percent / 100
        return (heightPx * 160 / MAP_MIN_HEIGHT_DP).coerceIn(dpi * MAP_SIZES.last() / 100, dpi)
    }
    val openOnConnect: StateFlow<String> = openFlow
    val nightMode: StateFlow<NightMode> = nightFlow

    private val hideMessageTextFlow = MutableStateFlow(false)
    private val doNotDisturbFlow = MutableStateFlow(false)
    private val autoSendRepliesFlow = MutableStateFlow(false)

    /** Passengers can read the car screen: show who wrote, but not what. */
    val hideMessageText: StateFlow<Boolean> = hideMessageTextFlow

    /** No popups; notifications still collect in the list. */
    val doNotDisturb: StateFlow<Boolean> = doNotDisturbFlow

    /** A voice reply sends by itself after it's read back. Off, Gearslip asks first. */
    val autoSendReplies: StateFlow<Boolean> = autoSendRepliesFlow

    fun setAutoSendReplies(on: Boolean) {
        autoSendRepliesFlow.value = on
        AppSettings.putString(app, KEY_AUTO_SEND_REPLIES, on.toString())
    }

    fun setHideMessageText(on: Boolean) {
        hideMessageTextFlow.value = on
        AppSettings.putString(app, KEY_HIDE_MESSAGE_TEXT, on.toString())
    }

    fun setDoNotDisturb(on: Boolean) {
        doNotDisturbFlow.value = on
        AppSettings.putString(app, KEY_DO_NOT_DISTURB, on.toString())
        if (on) CarNotifications.hidePopup()
    }

    /**
     * Whether a media app's sound is captured and sent over the car link. On by default, since
     * sound in the car is the point of the exercise; the platform allows the capture only behind a
     * consent dialog, which [app.seb3thehacker.gearslip.audio.CarAudio] raises once the car has
     * somewhere to play it. Turned off ("Bluetooth" in the settings), the app plays through the
     * phone's normal output instead, and Android never asks.
     */
    val pipeAudio: StateFlow<Boolean> = pipeAudioFlow

    private val thisCarPipesFlow = MutableStateFlow(false)

    /**
     * The car connected now switches Bluetooth music off while Android Auto runs, so its music
     * goes through Gearslip whatever [pipeAudio] says. Learned by [BluetoothAudioCheck] and
     * remembered per car: a Skoda, a VW, an Audi and a Bolt all did this.
     */
    val thisCarPipes: StateFlow<Boolean> = thisCarPipesFlow

    /** Whether music goes through Gearslip in this car: the driver's choice, or what the car needs. */
    val pipesNow: Boolean get() = pipeAudioFlow.value || thisCarPipesFlow.value

    /** A car connected: whether it's one that needs music through Gearslip. Null for none known. */
    fun carConnected(carAddress: String?) {
        thisCarPipesFlow.value = carAddress != null && carKey(carAddress) in audioCars()
        currentCar = carAddress?.let(::carKey)
        // A car with its own sound choice gets it back; any other keeps the current one.
        currentCar?.let { carRoutes()[it] }
            ?.let { saved -> runCatching { AudioRoute.valueOf(saved) }.getOrNull() }
            ?.let { route ->
                if (route != audioRoute(pipeAudioFlow.value, shizukuAudioFlow.value)) {
                    GearslipLog.i("audio: this car's own choice, ${route.name.lowercase()}")
                    applyRoute(route)
                }
            }
    }

    fun carDisconnected() {
        thisCarPipesFlow.value = false
        currentCar = null
    }

    /** This car turned Bluetooth music off: from now on its music goes through Gearslip. */
    fun rememberAudioCar(carAddress: String) {
        AppSettings.putString(app, KEY_AUDIO_CARS, (audioCars() + carKey(carAddress)).distinct().joinToString(","))
        thisCarPipesFlow.value = true
    }

    private fun audioCars(): List<String> =
        AppSettings.getString(app, KEY_AUDIO_CARS, "").split(",").filter { it.isNotEmpty() }

    /** Settings keep a short hash, not the car's address. */
    private fun carKey(address: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(address.uppercase().toByteArray())
            .take(8).joinToString("") { "%02x".format(it) }

    /** Gearslip reads the map app's turns aloud on the car's directions channel; see DirectionsVoice. */
    val speakDirections: StateFlow<Boolean> = speakDirectionsFlow

    /** The edge of the car screen on the turn's side glows as the turn comes up. Experimental: applies only while [experimentalFeaturesEnabled] is on too. */
    val turnGlow: StateFlow<Boolean> = turnGlowFlow

    /** A short chime from the turn's side of the car (or rising for right, falling for left) just before it. Experimental, as [turnGlow]. */
    val turnChime: StateFlow<Boolean> = turnChimeFlow

    /** The turns go out on the music channel instead, for cars the directions channel upsets. */
    val directionsOverMusic: StateFlow<Boolean> = directionsOverMusicFlow

    /** With Bluetooth audio, warn when the phone isn't connected to the car; see BluetoothAudioCheck. */
    val bluetoothWarning: StateFlow<Boolean> = bluetoothWarningFlow

    /** Warn on the car when the phone's location is off; see LocationCheck. */
    val locationWarning: StateFlow<Boolean> = locationWarningFlow

    /**
     * Whether the driver has already been offered Bluetooth after turning down the capture
     * dialog. Offered once only: someone who chose to keep the USB route shouldn't be nagged.
     */
    /** False until the driver picks USB or Bluetooth, in setup or in settings. */
    val pipeAudioChosen: Boolean
        get() = AppSettings.getString(app, KEY_PIPE_AUDIO, "") != ""

    val audioChoiceAsked: Boolean
        get() = AppSettings.getString(app, KEY_AUDIO_CHOICE_ASKED, "false") == "true"

    fun markAudioChoiceAsked() = AppSettings.putString(app, KEY_AUDIO_CHOICE_ASKED, "true")

    /**
     * Off by default: a driver has to opt into experimental features as a whole before any of
     * them - the voice assistant included - show up to turn on individually.
     */
    val experimentalFeaturesEnabled: StateFlow<Boolean> = experimentalFeaturesFlow

    /** Listen with the phone's own speech service instead of Gearslip's on-device model. */
    val systemSpeech: StateFlow<Boolean> = systemSpeechFlow

    /**
     * Vehicle data is experimental and off by default: the launcher's tile for it, and the
     * voice assistant's "vehicle data" command, only show up once this and
     * [experimentalFeaturesEnabled] are both on. See [app.seb3thehacker.gearslip.car.CarSensors]
     * for why the raw sensor feed it shows is worth gating - the field labels are unverified.
     */
    val carSensorsEnabled: StateFlow<Boolean> = carSensorsFlow

    /**
     * Lets a passenger unlock parts of the driving lock for a few minutes: see [DrivingLock].
     * Off by default, and applies only while [experimentalFeaturesEnabled] is on too.
     */
    val passengerUnlock: StateFlow<Boolean> = passengerUnlockFlow

    /** [passengerUnlock] as it applies right now, with the experimental switch taken in. */
    val passengerUnlockActive: Boolean get() = passengerUnlockFlow.value && experimentalFeaturesFlow.value

    /**
     * Phone apps open on the car screen without the phone being unlocked first: see [PhoneAppUnlock].
     * Off by default, and applies only while [experimentalFeaturesEnabled] is on too. Set on the
     * phone only, so nobody at the car's screen can turn it on.
     */
    val lockedPhoneApps: StateFlow<Boolean> = lockedPhoneAppsFlow

    /** [lockedPhoneApps] as it applies right now, with the experimental switch taken in. */
    val lockedPhoneAppsActive: Boolean get() = lockedPhoneAppsFlow.value && experimentalFeaturesFlow.value

    /**
     * Video bitrate that backs off when the car, or the Wi-Fi to it, falls behind. Takes effect
     * only while [experimentalFeaturesEnabled] is on too; untested in a car so far.
     */
    val adaptiveVideoEnabled: StateFlow<Boolean> = adaptiveVideoFlow

    /**
     * Gearslip's turn card on a car's instrument-cluster screen, for a car that offers one as a
     * second video sink. Applies only while [experimentalFeaturesEnabled] is on too, and from the
     * next connection; untested in a car so far.
     */
    val clusterVideoEnabled: StateFlow<Boolean> = clusterVideoFlow

    /** Debug builds only: the car screen's DEBUG BUILD badge, which screenshots for the README leave out. */
    val debugBadge: StateFlow<Boolean> = debugBadgeFlow

    fun setDebugBadge(on: Boolean) {
        debugBadgeFlow.value = on
        AppSettings.putString(app, KEY_DEBUG_BADGE, on.toString())
    }

    /**
     * Whether the car screen's own "drive safely" warning has already been shown and dismissed
     * once, from this same install. Separate from the phone side's own compat/safety dialogs -
     * a driver who only ever plugs in and never opens the phone app should still see this once,
     * on the screen they are actually about to use while driving.
     */
    val hasSeenSafetyWarning: StateFlow<Boolean> = seenSafetyWarningFlow

    fun markSafetyWarningSeen() {
        seenSafetyWarningFlow.value = true
        AppSettings.putString(app, KEY_SEEN_SAFETY_WARNING, "true")
    }

    fun init(context: Context) {
        app = context.applicationContext
        scaleFlow.value = AppSettings.getString(app, KEY_SCALE, "1.0").toFloatOrNull() ?: 1f
        carDensityFlow.value = AppSettings.getString(app, KEY_DENSITY, "").toIntOrNull()?.takeIf { it in DENSITIES || it in CUSTOM_DENSITIES } ?: DENSITY_FROM_CAR
        mapSizeFlow.value = AppSettings.getString(app, KEY_MAP_SIZE, "").toIntOrNull()?.takeIf { it in MAP_SIZES } ?: MAP_SIZE_AUTO
        openFlow.value = AppSettings.getString(app, KEY_OPEN, HOME)
        lastNavFlow.value = AppSettings.getString(app, KEY_LAST_NAV, "").ifEmpty { null }
        lastMediaFlow.value = AppSettings.getString(app, KEY_LAST_MEDIA, "").ifEmpty { null }
        themeFlow.value = runCatching {
            AppTheme.valueOf(AppSettings.getString(app, KEY_THEME, AppTheme.PHONE.name))
        }.getOrDefault(AppTheme.PHONE)
        darkStyleFlow.value = runCatching {
            DarkStyle.valueOf(AppSettings.getString(app, KEY_DARK_STYLE, DarkStyle.BLACK.name))
        }.getOrDefault(DarkStyle.BLACK)
        uiThemeFlow.value = AppSettings.getString(app, KEY_UI_THEME, GsThemes.default.id)
        autoplayFlow.value = AppSettings.getString(app, KEY_AUTOPLAY, "false") == "true"
        playerTitleFlow.value = AppSettings.getString(app, KEY_PLAYER_TITLE, "false") == "true"
        playerLeftFlow.value = AppSettings.getString(app, KEY_PLAYER_LEFT, "false") == "true"
        navMicFlow.value = AppSettings.getString(app, KEY_NAV_MIC, "true") == "true"
        appColorsFlow.value = AppSettings.getString(app, KEY_APP_COLORS, "true") == "true"
        seeThroughFlow.value = AppSettings.getString(app, KEY_SEE_THROUGH, "true") == "true"
        pipeAudioFlow.value = AppSettings.getString(app, KEY_PIPE_AUDIO, "true") == "true"
        // Until the driver sets it, on for USB audio and off for Bluetooth, where the map app's
        // own voice already reaches the car.
        speakDirectionsFlow.value = AppSettings.getString(app, KEY_SPEAK_DIRECTIONS, pipeAudioFlow.value.toString()) == "true"
        directionsOverMusicFlow.value = AppSettings.getString(app, KEY_DIRECTIONS_OVER_MUSIC, "false") == "true"
        turnGlowFlow.value = AppSettings.getString(app, KEY_TURN_GLOW, "false") == "true"
        turnChimeFlow.value = AppSettings.getString(app, KEY_TURN_CHIME, "false") == "true"
        bluetoothWarningFlow.value = AppSettings.getString(app, KEY_BLUETOOTH_WARNING, "true") == "true"
        locationWarningFlow.value = AppSettings.getString(app, KEY_LOCATION_WARNING, "true") == "true"
        autoSendRepliesFlow.value = AppSettings.getString(app, KEY_AUTO_SEND_REPLIES, "false") == "true"
        hideMessageTextFlow.value = AppSettings.getString(app, KEY_HIDE_MESSAGE_TEXT, "false") == "true"
        doNotDisturbFlow.value = AppSettings.getString(app, KEY_DO_NOT_DISTURB, "false") == "true"
        nightFlow.value = runCatching {
            NightMode.valueOf(AppSettings.getString(app, KEY_NIGHT, NightMode.AUTO.name))
        }.getOrDefault(NightMode.AUTO)
        CarEnvironment.attach(app)
        pinnedFlow.value = AppSettings.getString(app, KEY_PINNED, "")
            .split(",").filter { it.isNotEmpty() }.toSet()
        appOrderFlow.value = AppSettings.getString(app, KEY_APP_ORDER, "")
            .split(",").filter { it.isNotEmpty() }
        hiddenAppsFlow.value = AppSettings.getString(app, KEY_HIDDEN_APPS, "")
            .split(",").filter { it.isNotEmpty() }.toSet()
        experimentalFeaturesFlow.value = AppSettings.getString(app, KEY_EXPERIMENTAL_FEATURES, "false") == "true"
        // Unset: on when the phone recognizes speech on the phone itself, so nothing leaves it and
        // Gearslip's own models (about 270 MB in memory) never load. Otherwise Gearslip's models.
        systemSpeechFlow.value = when (AppSettings.getString(app, KEY_SYSTEM_SPEECH, "")) {
            "true" -> true
            "false" -> false
            else -> runCatching { android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(app) }.getOrDefault(false)
        }
        carSensorsFlow.value = AppSettings.getString(app, KEY_CAR_SENSORS, "false") == "true"
        passengerUnlockFlow.value = AppSettings.getString(app, KEY_PASSENGER_UNLOCK, "false") == "true"
        lockedPhoneAppsFlow.value = AppSettings.getString(app, KEY_LOCKED_PHONE_APPS, "false") == "true"
        adaptiveVideoFlow.value = AppSettings.getString(app, KEY_ADAPTIVE_VIDEO, "true") == "true"
        clusterVideoFlow.value = AppSettings.getString(app, KEY_CLUSTER_VIDEO, "true") == "true"
        debugBadgeFlow.value = AppSettings.getString(app, KEY_DEBUG_BADGE, "true") == "true"
        seenSafetyWarningFlow.value = AppSettings.getString(app, KEY_SEEN_SAFETY_WARNING, "false") == "true"
        unitsFlow.value = runCatching {
            Units.valueOf(AppSettings.getString(app, KEY_UNITS, Units.AUTO.name))
        }.getOrDefault(Units.AUTO)
        screenSizeFlow.value = ScreenSize.parse(AppSettings.getString(app, KEY_SCREEN_SIZE, ""))
        screenFitFlow.value = runCatching {
            ScreenFit.valueOf(AppSettings.getString(app, KEY_SCREEN_FIT, ScreenFit.CROP.name))
        }.getOrDefault(ScreenFit.CROP)
        previewSizeFlow.value = runCatching {
            PreviewSize.valueOf(AppSettings.getString(app, KEY_PREVIEW_SIZE, PreviewSize.LAST_CAR.name))
        }.getOrDefault(PreviewSize.LAST_CAR)
        previewCustomFlow.value = ScreenSize.parse(AppSettings.getString(app, KEY_PREVIEW_CUSTOM, ""))
        navBarFlow.value = runCatching {
            NavBarMode.valueOf(AppSettings.getString(app, KEY_NAV_BAR, NavBarMode.SHOW.name))
        }.getOrDefault(NavBarMode.SHOW)
        navBarPositionFlow.value = runCatching {
            NavBarPosition.valueOf(AppSettings.getString(app, KEY_NAV_BAR_POSITION, NavBarPosition.BOTTOM.name))
        }.getOrDefault(NavBarPosition.BOTTOM)
        navBarSizeFlow.value = AppSettings.getString(app, KEY_NAV_BAR_SIZE, "").toFloatOrNull() ?: SIZE_AS_SCREEN
        videoQualityFlow.value = runCatching {
            VideoQuality.valueOf(AppSettings.getString(app, KEY_VIDEO_QUALITY, VideoQuality.STANDARD.name))
        }.getOrDefault(VideoQuality.STANDARD)
        carSystemFlow.value = runCatching {
            CarSystem.valueOf(AppSettings.getString(app, KEY_CAR_SYSTEM, CarSystem.ANDROID_AUTO.name))
        }.getOrDefault(CarSystem.ANDROID_AUTO)
        videoBitrateFlow.value = runCatching {
            VideoBitrate.valueOf(AppSettings.getString(app, KEY_VIDEO_BITRATE, VideoBitrate.AUTO.name))
        }.getOrDefault(VideoBitrate.AUTO)
        shizukuOnlyFlow.value = AppSettings.getString(app, KEY_SHIZUKU_ONLY, "false") == "true"
        touchScaleFlow.value = runCatching {
            TouchScale.valueOf(AppSettings.getString(app, KEY_TOUCH_SCALE, TouchScale.AUTO.name))
        }.getOrDefault(TouchScale.AUTO)
        speechServerFlow.value = Server(
            AppSettings.getString(app, KEY_SPEECH_SERVER, ""),
            AppSettings.getString(app, KEY_SPEECH_SERVER_MODEL, ""),
            AppSettings.getString(app, KEY_SPEECH_SERVER_KEY, ""),
        )
        aiServerFlow.value = Server(
            AppSettings.getString(app, KEY_AI_SERVER, ""),
            AppSettings.getString(app, KEY_AI_SERVER_MODEL, ""),
            AppSettings.getString(app, KEY_AI_SERVER_KEY, ""),
        )
        // A driver who set up an AI server before there was a choice keeps it.
        voiceAssistantFlow.value = AssistantChoice.decode(AppSettings.getString(app, KEY_VOICE_ASSISTANT, ""))
            ?: if (aiServerFlow.value.on) AssistantChoice.Server else AssistantChoice.None
        shizukuAudioFlow.value = AppSettings.getString(app, KEY_SHIZUKU_AUDIO, "false") == "true"
        appCommandsFlow.value = AppSettings.getString(app, KEY_APP_COMMANDS, "false") == "true"
        whatsNewFlow.value = AppSettings.getString(app, KEY_WHATS_NEW, "true") == "true"
        whatsNewSeenFlow.value = AppSettings.getString(app, KEY_WHATS_NEW_SEEN, "0").toIntOrNull() ?: 0
    }

    fun setScale(value: Float) {
        scaleFlow.value = value
        AppSettings.putString(app, KEY_SCALE, value.toString())
    }

    fun setCarDensity(dpi: Int) {
        carDensityFlow.value = dpi
        AppSettings.putString(app, KEY_DENSITY, dpi.toString())
    }

    fun setMapAppSize(percent: Int) {
        mapSizeFlow.value = percent
        AppSettings.putString(app, KEY_MAP_SIZE, percent.toString())
    }

    fun setOpenOnConnect(id: String) {
        openFlow.value = id
        AppSettings.putString(app, KEY_OPEN, id)
    }

    fun setLastNav(component: String) {
        lastNavFlow.value = component
        AppSettings.putString(app, KEY_LAST_NAV, component)
    }

    fun setLastMedia(component: String) {
        lastMediaFlow.value = component
        AppSettings.putString(app, KEY_LAST_MEDIA, component)
    }

    fun setAppTheme(theme: AppTheme) {
        themeFlow.value = theme
        AppSettings.putString(app, KEY_THEME, theme.name)
    }

    fun setDarkStyle(style: DarkStyle) {
        darkStyleFlow.value = style
        AppSettings.putString(app, KEY_DARK_STYLE, style.name)
    }

    fun setUiTheme(id: String) {
        uiThemeFlow.value = id
        AppSettings.putString(app, KEY_UI_THEME, id)
    }

    fun setPlayerTitle(on: Boolean) {
        playerTitleFlow.value = on
        AppSettings.putString(app, KEY_PLAYER_TITLE, on.toString())
    }

    fun setAppColors(on: Boolean) {
        appColorsFlow.value = on
        AppSettings.putString(app, KEY_APP_COLORS, on.toString())
    }

    fun setSeeThrough(on: Boolean) {
        seeThroughFlow.value = on
        AppSettings.putString(app, KEY_SEE_THROUGH, on.toString())
    }

    fun setNavMic(on: Boolean) {
        navMicFlow.value = on
        AppSettings.putString(app, KEY_NAV_MIC, on.toString())
    }

    fun setPlayerLeft(on: Boolean) {
        playerLeftFlow.value = on
        AppSettings.putString(app, KEY_PLAYER_LEFT, on.toString())
    }

    fun setAutoplay(on: Boolean) {
        autoplayFlow.value = on
        AppSettings.putString(app, KEY_AUTOPLAY, on.toString())
    }

    /**
     * Takes effect at once: switching to Bluetooth mid-drive stops the capture, and switching
     * back asks for it again (or waits for the car, if none is connected).
     */
    fun setPipeAudio(on: Boolean) {
        // Saved even when unchanged, so picking the default still counts as a choice.
        AppSettings.putString(app, KEY_PIPE_AUDIO, on.toString())
        // Choosing Bluetooth by hand overrules what Gearslip learned about each car.
        if (!on) {
            AppSettings.putString(app, KEY_AUDIO_CARS, "")
            thisCarPipesFlow.value = false
        }
        if (pipeAudioFlow.value == on) return
        pipeAudioFlow.value = on
        if (AppSettings.getString(app, KEY_SPEAK_DIRECTIONS, "") == "") speakDirectionsFlow.value = on
        if (on) CarAudio.request() else CarAudio.release()
    }

    fun setTurnGlow(on: Boolean) {
        turnGlowFlow.value = on
        AppSettings.putString(app, KEY_TURN_GLOW, on.toString())
    }

    fun setTurnChime(on: Boolean) {
        turnChimeFlow.value = on
        AppSettings.putString(app, KEY_TURN_CHIME, on.toString())
    }

    fun setSpeakDirections(on: Boolean) {
        speakDirectionsFlow.value = on
        AppSettings.putString(app, KEY_SPEAK_DIRECTIONS, on.toString())
    }

    fun setDirectionsOverMusic(on: Boolean) {
        directionsOverMusicFlow.value = on
        AppSettings.putString(app, KEY_DIRECTIONS_OVER_MUSIC, on.toString())
    }

    fun setBluetoothWarning(on: Boolean) {
        bluetoothWarningFlow.value = on
        AppSettings.putString(app, KEY_BLUETOOTH_WARNING, on.toString())
    }

    fun setLocationWarning(on: Boolean) {
        locationWarningFlow.value = on
        AppSettings.putString(app, KEY_LOCATION_WARNING, on.toString())
    }

    fun setExperimentalFeaturesEnabled(on: Boolean) {
        experimentalFeaturesFlow.value = on
        AppSettings.putString(app, KEY_EXPERIMENTAL_FEATURES, on.toString())
    }

    fun setSystemSpeech(on: Boolean) {
        systemSpeechFlow.value = on
        AppSettings.putString(app, KEY_SYSTEM_SPEECH, on.toString())
    }

    fun setAdaptiveVideoEnabled(on: Boolean) {
        adaptiveVideoFlow.value = on
        AppSettings.putString(app, KEY_ADAPTIVE_VIDEO, on.toString())
    }

    fun setClusterVideoEnabled(on: Boolean) {
        clusterVideoFlow.value = on
        AppSettings.putString(app, KEY_CLUSTER_VIDEO, on.toString())
    }

    fun setPassengerUnlock(on: Boolean) {
        passengerUnlockFlow.value = on
        AppSettings.putString(app, KEY_PASSENGER_UNLOCK, on.toString())
    }

    fun setLockedPhoneApps(on: Boolean) {
        lockedPhoneAppsFlow.value = on
        AppSettings.putString(app, KEY_LOCKED_PHONE_APPS, on.toString())
    }

    fun setCarSensorsEnabled(on: Boolean) {
        carSensorsFlow.value = on
        AppSettings.putString(app, KEY_CAR_SENSORS, on.toString())
    }

    fun setNightMode(mode: NightMode) {
        nightFlow.value = mode
        AppSettings.putString(app, KEY_NIGHT, mode.name)
        CarEnvironment.refresh()
    }

    /** Long-pressed onto or off the nav bar. Silently does nothing past [MAX_PINNED] rather than
     * bumping the oldest pin - a driver who filled the bar on purpose shouldn't lose one by accident. */
    fun togglePin(component: String) {
        val current = pinnedFlow.value
        val next = when {
            component in current -> current - component
            current.size >= MAX_PINNED -> return
            else -> current + component
        }
        pinnedFlow.value = next
        AppSettings.putString(app, KEY_PINNED, next.joinToString(","))
    }

    /**
     * Unticks each of [ids] the first time it's seen, and never again: a known-broken app starts
     * off the drawer, but once the driver ticks it back on it stays on.
     */
    fun hideOnFirstSight(ids: List<String>) {
        if (!::app.isInitialized) return
        val seen = AppSettings.getString(app, KEY_DEFAULT_HIDDEN, "").split(",").filter { it.isNotEmpty() }.toSet()
        val fresh = ids.filter { it !in seen }
        if (fresh.isEmpty()) return
        AppSettings.putString(app, KEY_DEFAULT_HIDDEN, (seen + fresh).joinToString(","))
        val next = hiddenAppsFlow.value + fresh
        hiddenAppsFlow.value = next
        AppSettings.putString(app, KEY_HIDDEN_APPS, next.joinToString(","))
    }

    fun setAppHidden(id: String, hide: Boolean) {
        val next = if (hide) hiddenAppsFlow.value + id else hiddenAppsFlow.value - id
        hiddenAppsFlow.value = next
        AppSettings.putString(app, KEY_HIDDEN_APPS, next.joinToString(","))
    }

    fun setAppOrder(ids: List<String>) {
        appOrderFlow.value = ids
        AppSettings.putString(app, KEY_APP_ORDER, ids.joinToString(","))
    }
}
